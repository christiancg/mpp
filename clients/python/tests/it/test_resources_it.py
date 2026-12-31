from __future__ import annotations

from collections.abc import AsyncIterator

import pytest

from mpp import (
    AsyncMppClient,
    AsyncProject,
    ConflictError,
    Credentials,
    DataPermission,
    ForbiddenError,
    MppClient,
    MppError,
    NotFoundError,
    Permissions,
    ProcedureDefinition,
    ResourceDefinition,
    ResourceKind,
    ServiceOptions,
)
from tests.it.conftest import settings_for
from tests.support.server_process import ServerProcess

pytestmark = pytest.mark.it

SERVICE = "let calls = 0;\nexport async function double(n) { calls++; return { value: n * 2, calls }; }"
READS = (
    'import args from "args";\n'
    'import resources from "resources";\n'
    'const answer = await resources.get("math").double(args.n);\n'
    'return { beta: resources.get("flags").beta, keyLength: resources.get("apiKey").length, answer };'
)
READER_PASSWORD = "Reader-Secret-1234"


@pytest.fixture
async def shop(client: AsyncMppClient) -> AsyncIterator[AsyncProject]:
    project = client.project("resources_it")
    await project.create()
    yield project
    await project.drop()


async def _save_all(shop: AsyncProject) -> None:
    resources = shop.resources()
    flags = await resources.save(
        ResourceDefinition("flags", ResourceKind.CONFIG, value={"beta": True}, description="flags", if_version=0)
    )
    assert flags.version == 1
    assert (await resources.save(ResourceDefinition("apiKey", ResourceKind.SECRET, value="sk_live_123"))).version == 1
    math = await resources.save(
        ResourceDefinition("math", ResourceKind.SERVICE, source=SERVICE, options=ServiceOptions(call_timeout_ms=5000))
    )
    assert math.version == 1


async def test_resources_are_saved_listed_read_by_scripts_refused_and_deleted(
    server: ServerProcess, client: AsyncMppClient, shop: AsyncProject
) -> None:
    await _save_all(shop)
    resources = shop.resources()
    listed = {resource.name: resource for resource in await resources.list(include_values=True)}
    assert sorted(listed) == ["apiKey", "flags", "math"]
    flags, key, math = listed["flags"], listed["apiKey"], listed["math"]
    assert (flags.kind, flags.value, flags.description, flags.enabled, flags.version) == (
        ResourceKind.CONFIG,
        {"beta": True},
        "flags",
        True,
        1,
    )
    assert (key.kind, key.has_value, key.value, key.updated_by) == (ResourceKind.SECRET, True, None, "admin")
    assert key.created_at > 0
    assert key.updated_at >= key.created_at
    assert (math.kind, math.source, math.exports, math.definer) == (ResourceKind.SERVICE, SERVICE, ("double",), "admin")
    assert math.options is not None
    assert math.options.call_timeout_ms == 5000
    assert math.instance is not None
    assert math.instance.state == "STOPPED"
    assert [resource.name for resource in await resources.list(["flags"])] == ["flags"]
    assert (await resources.list(["flags"]))[0].value is None

    procedures = shop.procedures()
    await procedures.save(ProcedureDefinition("reads", READS))
    first = (await procedures.call("reads", {"n": 21})).value
    assert first == {"beta": True, "keyLength": 11, "answer": {"value": 42, "calls": 1}}
    second = (await procedures.call("reads", {"n": 2})).value
    assert second == {"beta": True, "keyLength": 11, "answer": {"value": 4, "calls": 2}}
    (running,) = await resources.list(["math"])
    assert running.instance is not None
    assert running.instance.state == "RUNNING"

    assert (await resources.save(ResourceDefinition("apiKey", ResourceKind.SECRET, description="rotated"))).version == 2
    reads = (await procedures.call("reads", {"n": 1})).value
    assert isinstance(reads, dict)
    assert reads["keyLength"] == 11

    with pytest.raises(MppError) as changed:
        await resources.save(ResourceDefinition("apiKey", ResourceKind.CONFIG, value=1))
    assert changed.value.raw_code == "400-58"
    with pytest.raises(ConflictError) as stale:
        await resources.save(ResourceDefinition("flags", ResourceKind.CONFIG, value=False, if_version=7))
    assert stale.value.raw_code == "409-8"
    with pytest.raises(NotFoundError) as missing:
        await resources.delete("ghost")
    assert missing.value.raw_code == "404-16"

    await _reader_may_list_but_not_read_values(server, client)

    for name in ("apiKey", "flags", "math"):
        await resources.delete(name)
    assert await resources.list() == []


async def _reader_may_list_but_not_read_values(server: ServerProcess, client: AsyncMppClient) -> None:
    users = client.admin().users()
    await users.create(
        "reader", READER_PASSWORD, Permissions(project_permissions={"resources_it": DataPermission.READ})
    )
    try:
        reader_settings = settings_for(server, credentials=Credentials("reader", READER_PASSWORD))
        async with await AsyncMppClient.connect(reader_settings) as reader:
            resources = reader.project("resources_it").resources()
            assert sorted(resource.name for resource in await resources.list()) == ["apiKey", "flags", "math"]
            with pytest.raises(ForbiddenError) as hidden:
                await resources.list(include_values=True)
            assert hidden.value.raw_code == "403-6"
    finally:
        await users.delete("reader")


def test_the_sync_api_handles_resources(sync_client: MppClient) -> None:
    project = sync_client.project("resources_sync")
    project.create()
    try:
        resources = project.resources()
        assert resources.save(ResourceDefinition("limits", ResourceKind.CONFIG, value=[1, 2])).version == 1
        assert [(resource.name, resource.value) for resource in resources.list(include_values=True)] == [
            ("limits", [1, 2])
        ]
        resources.delete("limits")
        assert resources.list() == []
    finally:
        project.drop()
