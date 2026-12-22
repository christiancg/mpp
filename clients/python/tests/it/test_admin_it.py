from __future__ import annotations

from typing import Any

import pytest

from mpp import (
    AsyncMppClient,
    AuthenticationError,
    Credentials,
    DataPermission,
    EffectiveQuota,
    ErrorCode,
    ForbiddenError,
    MppClient,
    Permissions,
    ProjectQuota,
    field,
)
from tests.it.conftest import settings_for
from tests.support.server_process import ServerProcess

pytestmark = pytest.mark.it
BOB_PASSWORD = "Bob-Secret-1234"


async def _as_bob(server: ServerProcess, password: str = BOB_PASSWORD) -> AsyncMppClient:
    return await AsyncMppClient.connect(settings_for(server, credentials=Credentials("bob", password)))


async def test_users_permissions_owners_and_passwords(server: ServerProcess, client: AsyncMppClient) -> None:
    await client.project("admin_it").create()
    await client.project("admin_it").collection("orders").create()
    users = client.admin().users()
    await users.create("bob", BOB_PASSWORD, Permissions(projects={"admin_it": DataPermission.READ}))
    async with await _as_bob(server) as bob:
        orders = bob.project("admin_it").collection("orders")
        assert await orders.query().to_list() == []
        with pytest.raises(ForbiddenError) as refused:
            await orders.save({"_id": "x"})
        assert str(refused.value.raw_code).startswith("403")
        with pytest.raises(ForbiddenError):
            await bob.admin().users().list()
        await bob.change_password(BOB_PASSWORD, "Bob-Secret-5678")
    with pytest.raises(AuthenticationError):
        await _as_bob(server)
    await users.change_permissions("bob", Permissions(projects={"admin_it": DataPermission.READ_WRITE}))
    await users.set_password("bob", BOB_PASSWORD)
    async with await _as_bob(server) as writer:
        await writer.project("admin_it").collection("orders").save({"_id": "y"})
    await client.project("admin_it").set_owners(["bob"])
    listed = await users.list(field("_id").eq("bob"))
    assert len(listed) == 1
    assert listed[0].owned_projects == ("admin_it",)
    assert len(await users.list()) >= 2
    await users.delete("bob")
    assert await users.list(field("_id").eq("bob")) == []


async def test_server_info_stats_and_transactions(client: AsyncMppClient) -> None:
    info = await client.server_info()
    assert info.state == "READY"
    assert info.version
    assert "node" in info.raw
    await client.project("stats_it").create()
    assert await client.project_stats()
    assert isinstance(await client.project("stats_it").stats(), dict)
    assert await client.admin().transactions().list() == []


def _quotas_of(stats: dict[str, Any], project: str) -> dict[str, Any]:
    entry: dict[str, Any] = next(row for row in stats["projects"] if row["name"] == project)
    quotas: dict[str, Any] = entry["quotas"]
    return quotas


async def test_project_quotas_round_trip(server: ServerProcess, client: AsyncMppClient) -> None:
    shop = client.project("quota_it")
    await shop.create({ProjectQuota.SERVICES: 4, ProjectQuota.COLLECTIONS: 3})
    await shop.collection("orders").create()
    created = _quotas_of(await shop.stats(), "quota_it")
    assert (created["services"]["limit"], created["services"]["overridden"]) == (4, True)
    assert (created["collections"]["limit"], created["collections"]["used"]) == (3, 1)
    effective = await shop.set_quotas({ProjectQuota.SERVICES: 8, ProjectQuota.COLLECTIONS: None})
    assert len(effective) == len(ProjectQuota)
    assert effective[ProjectQuota.SERVICES] == EffectiveQuota(limit=8, unlimited=False, overridden=True)
    assert not effective[ProjectQuota.COLLECTIONS].overridden
    await client.admin().users().create("bob", BOB_PASSWORD, Permissions())
    await shop.set_owners(["bob"])
    async with await _as_bob(server) as bob:
        lowered = await bob.project("quota_it").set_quotas({ProjectQuota.SERVICES: 2})
        assert lowered[ProjectQuota.SERVICES].limit == 2
        with pytest.raises(ForbiddenError) as refused:
            await bob.project("quota_it").set_quotas({ProjectQuota.SERVICES: 100000})
        assert refused.value.raw_code == ErrorCode.QUOTA_ABOVE_DEFAULT
    await client.admin().users().delete("bob")


def test_project_quotas_through_the_sync_client(sync_client: MppClient) -> None:
    shop = sync_client.project("quota_sync_it")
    shop.create({ProjectQuota.STATIC_MOUNTS: 1})
    assert _quotas_of(shop.stats(), "quota_sync_it")["staticMounts"]["limit"] == 1
    effective = shop.set_quotas({ProjectQuota.STATIC_MOUNTS: None})
    assert not effective[ProjectQuota.STATIC_MOUNTS].overridden
