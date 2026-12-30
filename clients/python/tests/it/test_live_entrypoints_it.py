from __future__ import annotations

from collections.abc import AsyncIterator, Iterator
from typing import Any

import pytest

from mpp import (
    AsyncMppClient,
    AsyncProject,
    EntrypointDefinition,
    EntrypointMethod,
    MppClient,
    MppError,
    NotFoundError,
    ProcedureDefinition,
    Project,
)

pytestmark = pytest.mark.it


@pytest.fixture
async def shop(client: AsyncMppClient) -> AsyncIterator[AsyncProject]:
    project = client.project("live_it")
    await project.create()
    await project.procedures().save(ProcedureDefinition("feed", "return 0;"))
    yield project
    await project.drop()


@pytest.fixture
def sync_shop(sync_client: MppClient) -> Iterator[Project]:
    project = sync_client.project("live_sync_it")
    project.create()
    project.procedures().save(ProcedureDefinition("feed", "return 0;"))
    yield project
    project.drop()


def _project_entry(stats: dict[str, Any], name: str) -> dict[str, Any]:
    entry: dict[str, Any] = next(row for row in stats["projects"] if row["name"] == name)
    return entry


def _node_streams(stats: dict[str, Any]) -> dict[str, Any]:
    section: dict[str, Any] = stats["liveStreams"]
    return section


async def test_a_live_entrypoint_round_trips_and_post_is_refused(shop: AsyncProject) -> None:
    entrypoints = shop.entrypoints()
    await entrypoints.save(EntrypointDefinition("feed", EntrypointMethod.GET, "/feed", "feed", live=True))
    await entrypoints.save(EntrypointDefinition("plain", EntrypointMethod.GET, "/plain", "feed"))
    listed = {row.name: row.live for row in await entrypoints.list()}
    assert listed == {"feed": True, "plain": False}
    with pytest.raises(MppError) as refused:
        await entrypoints.save(EntrypointDefinition("push", EntrypointMethod.POST, "/push", "feed", live=True))
    assert refused.value.raw_code == "400-46"


async def test_closing_live_streams_with_none_open_closes_nothing(client: AsyncMppClient, shop: AsyncProject) -> None:
    await shop.entrypoints().save(EntrypointDefinition("feed", EntrypointMethod.GET, "/feed", "feed", live=True))
    assert await shop.entrypoints().close_live_streams("feed") == 0
    assert await shop.entrypoints().close_live_streams() == 0
    assert await client.admin().script_runs().close_live_streams() == 0
    with pytest.raises(NotFoundError) as unknown:
        await client.project("no_such_live").entrypoints().close_live_streams()
    assert unknown.value.raw_code == "404-4"


async def test_the_stats_show_live_streams_to_the_admin(client: AsyncMppClient, shop: AsyncProject) -> None:
    await shop.entrypoints().save(EntrypointDefinition("feed", EntrypointMethod.GET, "/feed", "feed", live=True))
    live = _project_entry(await shop.stats(), "live_it")["liveStreams"]
    assert live["open"] == 0
    node = _node_streams(await client.project_stats())
    assert (node["open"], node["refused"]) == (0, 0)
    assert node["capacity"] > 0


def test_the_sync_client_saves_lists_and_closes_live_entrypoints(sync_client: MppClient, sync_shop: Project) -> None:
    entrypoints = sync_shop.entrypoints()
    entrypoints.save(EntrypointDefinition("feed", EntrypointMethod.GET, "/feed", "feed", live=True))
    assert [(row.name, row.live) for row in entrypoints.list()] == [("feed", True)]
    with pytest.raises(MppError) as refused:
        entrypoints.save(EntrypointDefinition("push", EntrypointMethod.POST, "/push", "feed", live=True))
    assert refused.value.raw_code == "400-46"
    assert entrypoints.close_live_streams("feed") == 0
    assert sync_client.admin().script_runs().close_live_streams() == 0
    assert _project_entry(sync_shop.stats(), "live_sync_it")["liveStreams"]["open"] == 0
    assert _node_streams(sync_client.project_stats())["open"] == 0
