from __future__ import annotations

from collections.abc import Iterator

import pytest

from mpp import (
    AsyncProject,
    EffectiveQuota,
    ErrorCode,
    ForbiddenError,
    MppError,
    Project,
    ProjectQuota,
    UnavailableError,
)
from mpp.error_codes import RETRYABLE_CODES
from mpp.internal.portal import SyncRuntime
from mpp.internal.request_channel import is_retryable
from tests.support.protocol_fixtures import responses
from tests.support.recording_channel import RecordingChannel, error, ok, recording_context

FRAMES = {fixture.name: fixture.body["frame"] for fixture in responses()}
WIRE_NAMES = (
    "collections",
    "procedures",
    "schedules",
    "entrypoints",
    "middlewares",
    "staticMounts",
    "resources",
    "concurrentScripts",
    "liveStreams",
    "dataBytes",
    "fileBytes",
    "fileEntries",
    "services",
    "serviceMemoryBytes",
    "serviceInstructionsPerSecond",
)


@pytest.fixture
def runtime() -> Iterator[SyncRuntime]:
    started = SyncRuntime()
    yield started
    started.stop(5.0)


def _replying(name: str) -> RecordingChannel:
    channel = RecordingChannel()
    channel.replies = lambda request: FRAMES[name]
    return channel


def test_every_quota_has_its_wire_name() -> None:
    assert tuple(str(quota) for quota in ProjectQuota) == WIRE_NAMES


async def test_a_project_is_created_without_quotas_unless_some_are_given() -> None:
    channel = RecordingChannel()
    shop = AsyncProject(recording_context(channel), "shop")
    await shop.create()
    assert channel.last() == {"type": "CREATE_PROJECT", "projectName": "shop"}
    await shop.create({})
    assert channel.last() == {"type": "CREATE_PROJECT", "projectName": "shop"}
    await shop.create({ProjectQuota.STATIC_MOUNTS: 0})
    assert channel.last()["quotas"] == {"staticMounts": 0}


async def test_set_quotas_returns_the_effective_quotas() -> None:
    channel = _replying("ok.set_project_quotas")
    shop = AsyncProject(recording_context(channel), "shop")
    effective = await shop.set_quotas({ProjectQuota.SERVICES: 8, ProjectQuota.DATA_BYTES: None})
    assert channel.last()["quotas"] == {"services": 8, "dataBytes": None}
    assert effective == {
        ProjectQuota.SERVICES: EffectiveQuota(limit=8, unlimited=False, overridden=True),
        ProjectQuota.DATA_BYTES: EffectiveQuota(limit=0, unlimited=True, overridden=False),
    }


async def test_unknown_or_malformed_quotas_in_a_reply_are_left_out() -> None:
    channel = RecordingChannel()
    channel.replies = lambda request: ok(
        request, quotas={"futureQuota": {"limit": 1}, "services": 3, "fileEntries": {"limit": 5}}
    )
    effective = await AsyncProject(recording_context(channel), "shop").set_quotas({ProjectQuota.FILE_ENTRIES: 5})
    assert effective == {ProjectQuota.FILE_ENTRIES: EffectiveQuota(limit=5, unlimited=False, overridden=False)}
    channel.replies = ok
    assert await AsyncProject(recording_context(channel), "shop").set_quotas({ProjectQuota.FILE_ENTRIES: 5}) == {}


async def test_set_quotas_names_at_least_one_quota() -> None:
    channel = RecordingChannel()
    with pytest.raises(ValueError, match="at least one quota"):
        await AsyncProject(recording_context(channel), "shop").set_quotas({})
    assert channel.requests == []


async def test_a_quota_above_the_default_is_forbidden_to_a_non_admin() -> None:
    channel = RecordingChannel()
    channel.replies = lambda request: error(request, "FORBIDDEN", "403-8")
    with pytest.raises(ForbiddenError) as refused:
        await AsyncProject(recording_context(channel), "shop").set_quotas({ProjectQuota.SERVICES: 100})
    assert refused.value.raw_code == ErrorCode.QUOTA_ABOVE_DEFAULT


async def test_a_write_past_the_data_quota_raises_413_4() -> None:
    channel = RecordingChannel()
    channel.replies = lambda request: error(request, "ERROR", "413-4")
    with pytest.raises(MppError) as refused:
        await AsyncProject(recording_context(channel), "shop").collection("orders").save({"_id": "o-1"})
    assert refused.value.raw_code == ErrorCode.PROJECT_DATA_QUOTA_EXCEEDED


def test_services_at_quota_are_never_retried() -> None:
    assert ErrorCode.PROJECT_SERVICES_AT_QUOTA not in RETRYABLE_CODES
    assert not is_retryable("CALL_PROCEDURE", UnavailableError("full", code="503-25"))


def test_the_sync_project_creates_with_quotas_and_sets_them(runtime: SyncRuntime) -> None:
    channel = RecordingChannel()
    shop = Project(runtime, recording_context(channel), "shop")
    shop.create({ProjectQuota.CONCURRENT_SCRIPTS: 2})
    assert channel.last() == {"type": "CREATE_PROJECT", "projectName": "shop", "quotas": {"concurrentScripts": 2}}
    channel.replies = lambda request: FRAMES["ok.set_project_quotas"]
    effective = shop.set_quotas({ProjectQuota.SERVICES: 8})
    assert effective[ProjectQuota.SERVICES].limit == 8
    assert channel.last() == {"type": "SET_PROJECT_QUOTAS", "projectName": "shop", "quotas": {"services": 8}}
