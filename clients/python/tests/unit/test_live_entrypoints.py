from __future__ import annotations

from collections.abc import Iterator

import pytest

from mpp import Admin, AsyncAdmin, AsyncProject, EntrypointDefinition, EntrypointMethod, NotFoundError
from mpp.internal.portal import SyncRuntime
from tests.support.protocol_fixtures import responses
from tests.support.recording_channel import RecordingChannel, error, ok, recording_context

FRAMES = {fixture.name: fixture.body["frame"] for fixture in responses()}


@pytest.fixture
def runtime() -> Iterator[SyncRuntime]:
    started = SyncRuntime()
    yield started
    started.stop(5.0)


def _replying(*frames: str) -> RecordingChannel:
    channel = RecordingChannel()
    by_type = {str(FRAMES[name]["type"]): FRAMES[name] for name in frames}
    channel.replies = lambda request: by_type.get(str(request["type"]), ok(request))
    return channel


async def test_a_live_entrypoint_is_saved_and_listed_as_live() -> None:
    channel = _replying("ok.list_entrypoints")
    entrypoints = AsyncProject(recording_context(channel), "shop").entrypoints()
    await entrypoints.save(EntrypointDefinition("orderLive", EntrypointMethod.GET, "/o/live", "orderLive", live=True))
    assert channel.last()["live"] is True
    await entrypoints.save(EntrypointDefinition("getOrder", EntrypointMethod.GET, "/o", "getOrder"))
    assert "live" not in channel.last()
    listed = await entrypoints.list()
    assert [(row.name, row.live) for row in listed] == [("getOrder", False), ("orderLive", True)]


async def test_an_entrypoint_row_without_live_is_not_live() -> None:
    channel = RecordingChannel()
    channel.replies = lambda request: ok(request, entrypoints=[{"name": "ping", "method": "GET", "path": "/p"}])
    listed = await AsyncProject(recording_context(channel), "shop").entrypoints().list()
    assert listed[0].live is False


async def test_closing_live_streams_returns_the_count_closed() -> None:
    channel = _replying("ok.close_live_streams")
    entrypoints = AsyncProject(recording_context(channel), "shop").entrypoints()
    assert await entrypoints.close_live_streams("orderLive") == 12
    assert channel.last() == {"type": "CLOSE_LIVE_STREAMS", "projectName": "shop", "entrypointName": "orderLive"}
    assert await entrypoints.close_live_streams() == 12
    assert channel.last() == {"type": "CLOSE_LIVE_STREAMS", "projectName": "shop"}


async def test_closing_live_streams_without_a_count_is_zero() -> None:
    channel = RecordingChannel()
    assert await AsyncProject(recording_context(channel), "shop").entrypoints().close_live_streams() == 0


async def test_closing_the_live_streams_of_an_unknown_project_raises() -> None:
    channel = RecordingChannel()
    channel.replies = lambda request: error(request, "NOT_FOUND", "404-4")
    with pytest.raises(NotFoundError):
        await AsyncProject(recording_context(channel), "ghost").entrypoints().close_live_streams()


async def test_an_admin_closes_every_live_stream_on_the_server() -> None:
    channel = _replying("ok.close_live_streams")
    assert await AsyncAdmin(recording_context(channel)).scripts().close_live_streams() == 12
    assert channel.last() == {"type": "CLOSE_LIVE_STREAMS"}


def test_the_sync_admin_closes_every_live_stream_on_the_server(runtime: SyncRuntime) -> None:
    channel = _replying("ok.close_live_streams")
    admin = Admin(runtime, AsyncAdmin(recording_context(channel)))
    assert admin.scripts().close_live_streams() == 12
    assert channel.last() == {"type": "CLOSE_LIVE_STREAMS"}
