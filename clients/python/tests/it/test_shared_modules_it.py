from __future__ import annotations

from collections.abc import AsyncIterator

import pytest

from mpp import (
    AsyncMppClient,
    AsyncProject,
    Credentials,
    DataPermission,
    ForbiddenError,
    MppClient,
    Permissions,
    ProcedureDefinition,
    SharedModuleDefinition,
)
from tests.it.conftest import settings_for
from tests.support.server_process import ServerProcess

pytestmark = pytest.mark.it

SOURCE = "export const one = 1;"
READER_PASSWORD = "Reader-Secret-1234"


@pytest.fixture
async def shop(client: AsyncMppClient) -> AsyncIterator[AsyncProject]:
    project = client.project("shared_it")
    other = client.project("shared_other")
    await project.create()
    await other.create()
    yield project
    await client.shared_modules().delete("numbers")
    await other.drop()
    await project.drop()


async def test_shared_modules_are_saved_listed_imported_refused_and_deleted(
    server: ServerProcess, client: AsyncMppClient, shop: AsyncProject
) -> None:
    modules = client.shared_modules()
    saved = await modules.save(
        SharedModuleDefinition("numbers", SOURCE, description="constants", projects=["shared_it"], if_version=0)
    )
    assert saved.version == 1
    (listed,) = await modules.list()
    assert (listed.name, listed.description, listed.all_projects, listed.projects) == (
        "numbers",
        "constants",
        False,
        ("shared_it",),
    )
    assert (listed.version, listed.enabled, listed.source, listed.updated_by) == (1, True, None, "admin")
    assert listed.source_hash
    assert listed.created_at > 0
    assert listed.updated_at >= listed.created_at
    assert [module.source for module in await modules.list(include_source=True)] == [SOURCE]
    assert [module.name for module in await modules.list("shared_it")] == ["numbers"]
    assert await modules.list("shared_other") == []

    await shop.procedures().save(
        ProcedureDefinition("uses_numbers", 'import { one } from "shared/numbers";\nreturn one;')
    )
    assert (await shop.procedures().call("uses_numbers")).value == 1

    users = client.admin().users()
    await users.create("reader", READER_PASSWORD, Permissions(project_permissions={"shared_it": DataPermission.READ}))
    try:
        reader_settings = settings_for(server, credentials=Credentials("reader", READER_PASSWORD))
        async with await AsyncMppClient.connect(reader_settings) as reader:
            (seen,) = await reader.shared_modules().list()
            assert (seen.name, seen.projects, seen.source_hash) == ("numbers", ("shared_it",), None)
            with pytest.raises(ForbiddenError) as hidden:
                await reader.shared_modules().list(include_source=True)
            assert hidden.value.raw_code == "403-6"
            with pytest.raises(ForbiddenError) as refused:
                await reader.shared_modules().save(SharedModuleDefinition("mine", SOURCE, all_projects=True))
            assert refused.value.raw_code == "403-1"
    finally:
        await users.delete("reader")

    await modules.delete("numbers")
    assert await modules.list() == []


def test_the_sync_api_handles_shared_modules(sync_client: MppClient) -> None:
    modules = sync_client.shared_modules()
    try:
        assert modules.save(SharedModuleDefinition("everywhere", SOURCE, all_projects=True)).version == 1
        assert [(module.name, module.all_projects) for module in modules.list()] == [("everywhere", True)]
    finally:
        modules.delete("everywhere")
    assert modules.list() == []
