from __future__ import annotations

from datetime import datetime

import pytest

from mpp import (
    AsyncProject,
    ErrorCode,
    MappingError,
    NotFoundError,
    ResourceDefinition,
    ResourceInfo,
    ResourceKind,
    ServiceInstanceInfo,
    ServiceOptions,
    UnavailableError,
)
from mpp.error_codes import RETRYABLE_CODES
from mpp.internal.portal import Portal
from mpp.internal.request_channel import is_retryable
from mpp.internal.values_codec import JsonObject
from tests.support.clients import connect_async, connect_blocking
from tests.support.fake_server import FakeServer, Responder, Session
from tests.support.protocol_fixtures import responses
from tests.support.recording_channel import RecordingChannel, error, ok, recording_context

FRAMES = {fixture.name: fixture.body["frame"] for fixture in responses()}
SOURCE = "export async function query(sql) { return sql; }"
SERVICE_ROW = {
    "name": "pgPool",
    "kind": "service",
    "description": "Postgres pool",
    "enabled": False,
    "version": 4,
    "createdAt": 10,
    "updatedAt": 20,
    "updatedBy": "alice",
    "disabledReason": "definer lost RUN",
    "options": {"idleTimeoutMs": 300000, "callTimeoutMs": 5000, "maxPendingCalls": 256},
    "exports": ["query", "close"],
    "definer": "alice",
    "source": SOURCE,
    "instance": {"state": "failed", "startedAt": 15, "pendingCalls": 2, "lastError": "boom"},
}
CONFIG_ROW = {"name": "flags", "kind": "config", "value": {"beta": True, "since": "#datetime(2024-01-01T10:00)"}}


def _shop(channel: RecordingChannel) -> AsyncProject:
    return AsyncProject(recording_context(channel), "shop")


@pytest.mark.parametrize(
    ("kind", "value", "source", "options"),
    [
        (ResourceKind.SERVICE, None, None, None),
        (ResourceKind.SERVICE, "x", SOURCE, None),
        (ResourceKind.CONFIG, None, None, None),
        (ResourceKind.CONFIG, 1, SOURCE, None),
        (ResourceKind.SECRET, "x", None, ServiceOptions(call_timeout_ms=1)),
    ],
    ids=["service_without_source", "service_with_value", "config_without_value", "config_source", "secret_options"],
)
def test_a_definition_takes_only_the_fields_of_its_kind(
    kind: ResourceKind, value: object, source: str | None, options: ServiceOptions | None
) -> None:
    with pytest.raises(ValueError, match="resource takes"):
        ResourceDefinition("res", kind, value=value, source=source, options=options)


def test_a_definition_with_the_fields_of_its_kind_is_valid() -> None:
    assert ResourceDefinition("key", ResourceKind.SECRET).value is None
    assert ResourceDefinition("flags", ResourceKind.CONFIG, value=False).value is False
    assert ResourceDefinition("pg", ResourceKind.SERVICE, source=SOURCE).options is None


async def test_resource_replies_decode_from_the_fixtures() -> None:
    channel = RecordingChannel()
    by_type = {str(FRAMES[name]["type"]): FRAMES[name] for name in ("ok.save_resource", "ok.list_resources")}
    channel.replies = lambda request: by_type.get(str(request["type"]), ok(request))
    resources = _shop(channel).resources()
    saved = await resources.save(ResourceDefinition("stripeKey", ResourceKind.SECRET, value="sk_live_123"))
    assert saved.version == 1
    secret, service = await resources.list()
    assert (secret.name, secret.kind, secret.has_value, secret.value, secret.description) == (
        "stripeKey",
        ResourceKind.SECRET,
        True,
        None,
        None,
    )
    assert (secret.options, secret.instance, secret.exports, secret.definer) == (None, None, (), None)
    assert (secret.version, secret.enabled, secret.updated_by, secret.disabled_reason) == (1, True, "alice", None)
    assert (secret.created_at, secret.updated_at) == (1765000000000, 1765000000000)
    assert (service.kind, service.options, service.exports, service.definer, service.source) == (
        ResourceKind.SERVICE,
        ServiceOptions(call_timeout_ms=5000),
        ("query",),
        "alice",
        None,
    )
    assert service.instance == ServiceInstanceInfo("stopped", None, 0, None)
    await resources.delete("pgPool")
    assert channel.last() == {"type": "DELETE_RESOURCE", "projectName": "shop", "name": "pgPool"}


async def test_resource_replies_carry_every_field() -> None:
    channel = RecordingChannel()
    channel.replies = lambda request: ok(request, resources=[SERVICE_ROW, CONFIG_ROW, {"name": "bare"}])
    resources = _shop(channel).resources()
    service, config, bare = await resources.list(["pgPool", "flags", "bare"], include_values=True)
    assert channel.last() == {
        "type": "LIST_RESOURCES",
        "projectName": "shop",
        "names": ["pgPool", "flags", "bare"],
        "includeValues": True,
    }
    assert service == ResourceInfo(
        name="pgPool",
        kind="service",
        description="Postgres pool",
        enabled=False,
        version=4,
        created_at=10,
        updated_at=20,
        updated_by="alice",
        disabled_reason="definer lost RUN",
        value=None,
        has_value=False,
        source=SOURCE,
        options=ServiceOptions(300000, 5000, 256),
        exports=("query", "close"),
        definer="alice",
        instance=ServiceInstanceInfo("failed", 15, 2, "boom"),
        raw=SERVICE_ROW,
    )
    assert config.value == {"beta": True, "since": datetime(2024, 1, 1, 10, 0)}
    assert (bare.kind, bare.enabled, bare.version, bare.has_value, bare.value) == ("", True, 0, False, None)
    assert (bare.options, bare.instance, bare.exports, bare.source) == (None, None, (), None)


async def test_a_save_sends_only_the_fields_it_was_given() -> None:
    channel = RecordingChannel()
    resources = _shop(channel).resources()
    assert (await resources.save(ResourceDefinition("key", ResourceKind.SECRET, description="rotated"))).version == 0
    assert channel.last() == {
        "type": "SAVE_RESOURCE",
        "projectName": "shop",
        "name": "key",
        "kind": "secret",
        "description": "rotated",
    }
    await resources.save(ResourceDefinition("pg", ResourceKind.SERVICE, source=SOURCE, options=ServiceOptions()))
    assert channel.last() == {
        "type": "SAVE_RESOURCE",
        "projectName": "shop",
        "name": "pg",
        "kind": "service",
        "source": SOURCE,
        "options": {},
    }


async def test_a_config_value_is_encoded_with_the_custom_types() -> None:
    channel = RecordingChannel()
    resources = _shop(channel).resources()
    await resources.save(ResourceDefinition("since", ResourceKind.CONFIG, value=[datetime(2024, 1, 1, 10, 0), 2]))
    assert channel.last()["value"] == ["#datetime(2024-01-01T10:00)", 2]
    with pytest.raises(MappingError, match="field 'value'"):
        await resources.save(ResourceDefinition("bad", ResourceKind.CONFIG, value={1, 2}))


async def test_a_list_without_values_sends_no_flag() -> None:
    channel = RecordingChannel()
    assert await _shop(channel).resources().list() == []
    assert channel.last() == {"type": "LIST_RESOURCES", "projectName": "shop"}


async def test_deleting_a_missing_resource_raises_not_found() -> None:
    channel = RecordingChannel()
    channel.replies = lambda request: error(request, "NOT_FOUND", "404-16")
    with pytest.raises(NotFoundError) as missing:
        await _shop(channel).resources().delete("ghost")
    assert missing.value.raw_code == ErrorCode.RESOURCE_NOT_FOUND


def test_a_full_node_of_services_is_never_retried_since_the_run_may_have_written() -> None:
    assert ErrorCode.TOO_MANY_SERVICES not in RETRYABLE_CODES
    assert not is_retryable("CALL_PROCEDURE", UnavailableError("full", code="503-24"))


def _busy_once(seen: list[str]) -> Responder:
    def answer(request: JsonObject, session: Session) -> None:
        kind = str(request.get("type"))
        seen.append(kind)
        if kind == "CALL_PROCEDURE" and seen.count(kind) == 1:
            session.send(error(request, "ERROR", "503-24"))
        elif kind == "LIST_RESOURCES":
            session.send(ok(request, resources=[{"name": "pg", "kind": "service"}]))
        else:
            session.send(ok(request, result=1))

    return answer


async def test_the_async_client_reaches_resources_and_surfaces_a_full_node(fake: FakeServer) -> None:
    seen: list[str] = []
    fake.responder = _busy_once(seen)
    async with await connect_async(fake.settings()) as client:
        shop = client.project("shop")
        assert [resource.name for resource in await shop.resources().list()] == ["pg"]
        with pytest.raises(UnavailableError):
            await shop.procedures().call("uses_pg")
        assert (await shop.procedures().call("uses_pg")).value == 1
    assert seen.count("CALL_PROCEDURE") == 2
    assert fake.requests_of_type("LIST_RESOURCES") == [{"type": "LIST_RESOURCES", "projectName": "shop"}]


def test_the_sync_client_reaches_resources() -> None:
    portal = Portal("fake-server")
    seen: list[str] = []
    fake = portal.run(FakeServer.start(_busy_once(seen)))
    try:
        with connect_blocking(fake.settings()) as client:
            resources = client.project("shop").resources()
            saved = resources.save(ResourceDefinition("flags", ResourceKind.CONFIG, value={"beta": True}))
            assert saved.version == 0
            assert [resource.kind for resource in resources.list(["pg"], include_values=True)] == ["service"]
            resources.delete("flags")
        assert fake.requests_of_type("LIST_RESOURCES") == [
            {"type": "LIST_RESOURCES", "projectName": "shop", "names": ["pg"], "includeValues": True}
        ]
        assert fake.requests_of_type("DELETE_RESOURCE") == [
            {"type": "DELETE_RESOURCE", "projectName": "shop", "name": "flags"}
        ]
    finally:
        portal.run(fake.close())
        portal.stop(2)
