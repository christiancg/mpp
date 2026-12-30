from __future__ import annotations

from collections.abc import AsyncIterator

import pytest

from mpp import AsyncMppClient, AsyncProject, ConflictError, MppClient, MppError, StaticMountDefinition

pytestmark = pytest.mark.it

SERVER_CONFIG = {"filesPath": "files"}


@pytest.fixture
async def site(client: AsyncMppClient) -> AsyncIterator[AsyncProject]:
    project = client.project("mounts_it")
    await project.create()
    yield project
    await project.drop()


async def test_static_mounts_are_saved_listed_refused_and_deleted(site: AsyncProject) -> None:
    await site.files().write("/public/index.html", "<h1>hi</h1>")
    mounts = site.static_mounts()
    saved = await mounts.save(StaticMountDefinition("site", "/", "/public", fallback_file="index.html"))
    assert saved.version == 1
    downloads = await mounts.save(
        StaticMountDefinition("downloads", "/downloads", "/files", index_file="", cache_control="max-age=60")
    )
    assert downloads.version == 1
    listed = {mount.name: mount for mount in await mounts.list()}
    assert sorted(listed) == ["downloads", "site"]
    root = listed["site"]
    assert (root.path_prefix, root.directory, root.url, root.version) == ("/", "/public", "/mounts_it", 1)
    assert (root.index_file, root.fallback_file, root.cache_control) == ("index.html", "index.html", "no-cache")
    assert (root.serve_hidden, root.enabled, root.definer) == (False, True, "admin")
    assert root.created_at > 0
    assert root.updated_at >= root.created_at
    files = listed["downloads"]
    assert (files.url, files.index_file, files.cache_control) == ("/mounts_it/downloads", None, "max-age=60")
    with pytest.raises(ConflictError) as taken:
        await mounts.save(StaticMountDefinition("other", "/downloads", "/public"))
    assert taken.value.raw_code == "409-24"
    with pytest.raises(ConflictError) as stale:
        await mounts.save(StaticMountDefinition("site", "/", "/public", if_version=7))
    assert stale.value.raw_code == "409-8"
    with pytest.raises(MppError) as invalid:
        await mounts.save(StaticMountDefinition("bad", "docs", "/public"))
    assert invalid.value.raw_code == "400-53"
    replaced = await mounts.save(StaticMountDefinition("site", "/", "/public", if_version=1, enabled=False))
    assert replaced.version == 2
    await mounts.delete("downloads")
    await mounts.delete("site")
    assert await mounts.list() == []
    assert await site.files().read_text("/public/index.html") == "<h1>hi</h1>"


def test_the_sync_api_handles_static_mounts(sync_client: MppClient) -> None:
    project = sync_client.project("mounts_sync")
    project.create()
    try:
        mounts = project.static_mounts()
        assert mounts.save(StaticMountDefinition("docs", "/docs", "/site/docs")).version == 1
        assert [(mount.name, mount.url) for mount in mounts.list()] == [("docs", "/mounts_sync/docs")]
        mounts.delete("docs")
        assert mounts.list() == []
    finally:
        project.drop()
