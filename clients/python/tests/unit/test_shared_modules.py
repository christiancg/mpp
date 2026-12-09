from __future__ import annotations

import pytest

from mpp import (
    AsyncMppClient,
    AsyncSharedModules,
    ForbiddenError,
    MppClient,
    SharedModuleDefinition,
    SharedModuleInfo,
)
from mpp._internal.connection_factory import open_streams
from mpp._internal.portal import Portal
from mpp._internal.values_codec import JsonObject
from tests.conftest import no_backoff
from tests.support.fake_server import FakeServer, Session
from tests.support.protocol_fixtures import responses
from tests.support.recording_channel import RecordingChannel, error, ok, recording_context

FRAMES = {fixture.name: fixture.body["frame"] for fixture in responses()}
FULL_ROW = {
    "name": "postgres",
    "description": "driver",
    "allProjects": False,
    "projects": ["shop", "billing"],
    "sourceHash": "9f2",
    "source": "export const one = 1;",
    "version": 3,
    "enabled": False,
    "createdAt": 10,
    "updatedAt": 20,
    "updatedBy": "admin",
}


def _modules(channel: RecordingChannel) -> AsyncSharedModules:
    return AsyncSharedModules(recording_context(channel))


@pytest.mark.parametrize(
    ("all_projects", "projects"),
    [(False, ()), (True, ("shop",)), (False, [])],
    ids=["neither", "both", "empty_projects"],
)
def test_a_definition_takes_exactly_one_audience(all_projects: bool, projects: tuple[str, ...]) -> None:
    with pytest.raises(ValueError, match="exactly one of all_projects"):
        SharedModuleDefinition("postgres", "export const one = 1;", all_projects=all_projects, projects=projects)


def test_a_definition_with_one_audience_is_valid() -> None:
    assert SharedModuleDefinition("text", "export const one = 1;", all_projects=True).projects == ()
    assert SharedModuleDefinition("pg", "export const one = 1;", projects=["shop"]).all_projects is False


async def test_shared_module_replies_decode_from_the_fixtures() -> None:
    channel = RecordingChannel()
    by_type = {str(FRAMES[name]["type"]): FRAMES[name] for name in ("ok.save_shared_module", "ok.list_shared_modules")}
    channel.replies = lambda request: by_type.get(str(request["type"]), ok(request))
    modules = _modules(channel)
    saved = await modules.save(SharedModuleDefinition("postgres", "export const one = 1;", projects=["shop"]))
    assert saved.version == 1
    listed = (await modules.list())[0]
    assert (listed.name, listed.version, listed.enabled, listed.all_projects) == ("postgres", 1, True, False)
    assert listed.projects == ("shop",)
    assert (listed.description, listed.source_hash, listed.source, listed.updated_by) == (None, None, None, None)
    assert (listed.created_at, listed.updated_at) == (0, 0)
    await modules.delete("postgres")
    assert channel.last() == {"type": "DELETE_SHARED_MODULE", "name": "postgres"}


async def test_shared_module_replies_carry_every_field() -> None:
    channel = RecordingChannel()
    channel.replies = lambda request: ok(request, sharedModules=[FULL_ROW, {"name": "bare"}])
    modules = _modules(channel)
    assert (await modules.save(SharedModuleDefinition("pg", "export const one = 1;", all_projects=True))).version == 0
    assert channel.last() == {
        "type": "SAVE_SHARED_MODULE",
        "name": "pg",
        "script": "export const one = 1;",
        "allProjects": True,
    }
    listed, bare = await modules.list("shop", include_source=True)
    assert listed == SharedModuleInfo(
        name="postgres",
        description="driver",
        all_projects=False,
        projects=("shop", "billing"),
        version=3,
        enabled=False,
        source_hash="9f2",
        source="export const one = 1;",
        created_at=10,
        updated_at=20,
        updated_by="admin",
        raw=FULL_ROW,
    )
    assert (bare.description, bare.all_projects, bare.projects, bare.version, bare.enabled) == (
        None,
        False,
        (),
        0,
        True,
    )
    assert (bare.source_hash, bare.source, bare.created_at, bare.updated_at, bare.updated_by) == (
        None,
        None,
        0,
        0,
        None,
    )


async def test_a_list_without_source_sends_no_flag() -> None:
    channel = RecordingChannel()
    await _modules(channel).list("shop")
    assert channel.last() == {"type": "LIST_SHARED_MODULES", "projectName": "shop"}


async def test_a_refused_save_raises_the_forbidden_error() -> None:
    channel = RecordingChannel()
    channel.replies = lambda request: error(request, "ERROR", "403-1")
    with pytest.raises(ForbiddenError) as refused:
        await _modules(channel).save(SharedModuleDefinition("pg", "export const one = 1;", all_projects=True))
    assert refused.value.raw_code == "403-1"


def _listing(request: JsonObject, session: Session) -> None:
    session.send(ok(request, sharedModules=[{"name": "pg"}] if request.get("type") == "LIST_SHARED_MODULES" else None))


async def test_the_async_client_reaches_shared_modules(fake: FakeServer) -> None:
    fake.responder = _listing
    async with await AsyncMppClient._connect(fake.settings(), no_backoff, open_streams) as client:
        assert [module.name for module in await client.shared_modules().list()] == ["pg"]
    assert fake.requests_of_type("LIST_SHARED_MODULES") == [{"type": "LIST_SHARED_MODULES"}]


def test_the_sync_client_reaches_shared_modules() -> None:
    portal = Portal("fake-server")
    fake = portal.run(FakeServer.start(_listing))
    try:
        with MppClient._connect(fake.settings(), no_backoff, open_streams) as client:
            modules = client.shared_modules()
            assert modules.save(SharedModuleDefinition("pg", "export const one = 1;", projects=["shop"])).version == 0
            assert [module.name for module in modules.list("shop", include_source=True)] == ["pg"]
            modules.delete("pg")
        assert fake.requests_of_type("LIST_SHARED_MODULES") == [
            {"type": "LIST_SHARED_MODULES", "projectName": "shop", "includeSource": True}
        ]
        assert fake.requests_of_type("DELETE_SHARED_MODULE") == [{"type": "DELETE_SHARED_MODULE", "name": "pg"}]
    finally:
        portal.run(fake.close())
        portal.stop(2)
