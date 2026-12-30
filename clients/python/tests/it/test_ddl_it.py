from __future__ import annotations

import pytest

from mpp import AsyncMppClient, ConflictError, Document, MppClient, NotFoundError, Value
from mpp.query import Filter, TextMatch, field

pytestmark = pytest.mark.it


async def test_projects_and_collections_are_created_listed_and_dropped(client: AsyncMppClient) -> None:
    shop = client.project("ddl_it")
    await shop.create()
    with pytest.raises(ConflictError):
        await shop.create()
    assert "ddl_it" in await client.list_projects()
    orders = shop.collection("orders")
    await orders.create()
    assert await shop.list_collections() == ("orders",)
    await orders.drop()
    assert await shop.list_collections() == ()
    await shop.drop()
    assert "ddl_it" not in await client.list_projects()


async def test_a_save_into_a_missing_collection_is_refused(client: AsyncMppClient) -> None:
    shop = client.project("ddl_missing")
    await shop.create()
    with pytest.raises(NotFoundError) as refused:
        await shop.collection("nothing").save({"a": 1})
    assert refused.value.raw_code == "404-11"


async def test_a_unique_compound_index_refuses_a_duplicate(client: AsyncMppClient) -> None:
    shop = client.project("unique_it")
    await shop.create()
    users = shop.collection("users")
    await users.create()
    await users.indexes().create_compound("tenantId", "role")
    await users.indexes().create_unique("tenantId", "email")
    await users.save({"_id": "u1", "tenantId": "t1", "email": "ana@x", "role": "r"})
    await users.save({"_id": "u2", "tenantId": "t2", "email": "ana@x", "role": "r"})
    with pytest.raises(ConflictError) as refused:
        await users.save({"_id": "u3", "tenantId": "t1", "email": "ANA@x"})
    assert refused.value.raw_code == "409-26"
    with pytest.raises(ConflictError):
        await users.indexes().create_unique("role")
    await users.indexes().drop("tenantId,email")
    await users.save({"_id": "u3", "tenantId": "t1", "email": "ANA@x"})


def _named(entries: Value, name: str) -> Document:
    assert isinstance(entries, list)
    named = [entry for entry in entries if isinstance(entry, dict) and entry.get("name") == name]
    assert len(named) == 1
    return named[0]


def _text_index_stats(stats: Document) -> tuple[Value, Value]:
    collection = _named(_named(stats["projects"], "text_index_it")["collections"], "posts")
    return collection["indexes"], collection["textIndexes"]


async def test_a_text_index_answers_text_filters_is_listed_apart_rebuilt_and_dropped(client: AsyncMppClient) -> None:
    shop = client.project("text_index_it")
    await shop.create()
    posts = shop.collection("posts")
    await posts.create()
    await posts.bulk_save(
        [
            {"_id": "p1", "title": "Red running shoes"},
            {"_id": "p2", "title": "Blue shoes for running"},
            {"_id": "p3", "title": "A red scarf"},
        ]
    )
    await posts.indexes().create_text("title")

    async def matching(condition: Filter) -> list[str]:
        return sorted(str(row["_id"]) for row in await posts.query().filter(condition).to_list())

    assert await matching(field("title").text("RED shoes")) == ["p1"]
    assert await matching(field("title").text("red blue", TextMatch.ANY)) == ["p1", "p2", "p3"]
    assert await matching(field("title").text("shoes for", TextMatch.PHRASE)) == ["p2"]
    assert await matching(field("title").text("run", prefix=True)) == ["p1", "p2"]
    assert _text_index_stats(await shop.stats()) == ([], ["title"])
    assert (await posts.indexes().reindex("title")).rebuilt_fields == ("title",)
    await posts.indexes().drop_text("title")
    assert _text_index_stats(await shop.stats()) == ([], [])
    assert await matching(field("title").text("RED shoes")) == ["p1"]


def test_the_sync_client_text_index_round_trip(sync_client: MppClient) -> None:
    shop = sync_client.project("text_index_sync")
    shop.create()
    posts = shop.collection("posts")
    posts.create()
    posts.save({"_id": "p1", "title": "Red running shoes"})
    posts.indexes().create_text("title")
    assert [row["_id"] for row in posts.query().filter(field("title").text("shoes")).to_list()] == ["p1"]
    assert posts.indexes().reindex("title").rebuilt_fields == ("title",)
    posts.indexes().drop_text("title")
    shop.drop()


def test_the_sync_client_runs_the_same_ddl(sync_client: MppClient) -> None:
    shop = sync_client.project("ddl_sync")
    shop.create()
    shop.collection("orders").create()
    assert shop.list_collections() == ("orders",)
    shop.drop()
    assert "ddl_sync" not in sync_client.list_projects()
