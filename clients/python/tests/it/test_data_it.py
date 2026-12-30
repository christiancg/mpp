from __future__ import annotations

import asyncio
import dataclasses
from dataclasses import dataclass
from enum import Enum

import pytest

from mpp import AsyncMppClient, ConflictError, Document, MidOps, MppClient, MppError, NotFoundError, Update, and_, field

pytestmark = pytest.mark.it


class Status(Enum):
    NEW = "new"
    PAID = "paid"


@dataclass
class Line:
    sku: str
    qty: int


@dataclass
class Invoice:
    status: Status
    total: float
    lines: list[Line] = dataclasses.field(default_factory=list)
    id: str | None = None


async def test_save_find_and_delete(client: AsyncMppClient) -> None:
    shop = client.project("data_it")
    await shop.create()
    orders = shop.collection("orders")
    await orders.create()
    saved = await orders.save({"_id": "o-1", "status": "active", "total": 120, "tags": ["a", None, True]})
    assert (saved.id, saved.inserted) == ("o-1", True)
    replaced = await orders.save({"_id": "o-1", "status": "closed", "total": 120})
    assert not replaced.inserted
    generated = await orders.save({"status": "new"})
    assert generated.id
    found = await orders.find_by_id("o-1")
    assert found is not None
    assert found["status"] == "closed"
    assert await orders.find_by_id("missing") is None
    await orders.delete("o-1")
    assert await orders.find_by_id("o-1") is None
    await orders.bulk_save(
        [
            {"_id": "dw-1", "status": "archived", "total": 10},
            {"_id": "dw-2", "status": "archived", "total": 500},
            {"_id": "dw-3", "status": "active", "total": 10},
        ]
    )
    assert await orders.delete_where(and_(field("status").eq("archived"), field("total").lt(100))) == 1
    assert await orders.find_by_id("dw-1") is None
    assert await orders.find_by_id("dw-2") is not None
    assert await orders.find_by_id("dw-3") is not None
    assert await orders.delete_where(field("status").eq("never")) == 0


async def test_update_where_merges_the_patch_into_every_match(client: AsyncMppClient) -> None:
    shop = client.project("data_update")
    await shop.create()
    orders = shop.collection("orders")
    await orders.create()
    await orders.bulk_save(
        [
            {"_id": "uw-1", "status": "pending", "total": 10, "note": "keep"},
            {"_id": "uw-2", "status": "pending", "total": 500},
            {"_id": "uw-3", "status": "active", "total": 10},
        ]
    )
    pending_and_small = and_(field("status").eq("pending"), field("total").lt(100))
    assert await orders.update_where(pending_and_small, {"status": "expired", "expiredBy": "sweeper"}) == 1
    assert await orders.find_by_id("uw-1") == {
        "_id": "uw-1",
        "status": "expired",
        "total": 10,
        "note": "keep",
        "expiredBy": "sweeper",
    }
    assert await orders.find_by_id("uw-2") == {"_id": "uw-2", "status": "pending", "total": 500}
    assert await orders.find_by_id("uw-3") == {"_id": "uw-3", "status": "active", "total": 10}
    assert await orders.update_where(field("status").eq("never"), {"status": "x"}) == 0
    with pytest.raises(MppError) as refused:
        await orders.update_where(field("status").eq("active"), {"_id": "uw-9", "status": "x"})
    assert refused.value.raw_code == "400-1"
    assert await orders.find_by_id("uw-9") is None


async def test_update_changes_single_fields_of_every_match(client: AsyncMppClient) -> None:
    shop = client.project("data_fields")
    await shop.create()
    orders = shop.collection("orders")
    await orders.create()
    await orders.bulk_save(
        [
            {"_id": "up-1", "status": "pending", "stock": 2, "price": 10, "reservedBy": "ana"},
            {"_id": "up-2", "status": "pending", "stock": 0, "price": 20},
        ]
    )
    sell = (
        Update()
        .set("status", "sold")
        .set("note", None)
        .set("stock", MidOps.subtract("stock", 1))
        .copy("oldPrice", "price")
        .increment("meta.views", 1)
        .unset("reservedBy")
    )
    assert await orders.update(and_(field("status").eq("pending"), field("stock").gt(0)), sell) == 1
    sold = {
        "_id": "up-1",
        "status": "sold",
        "stock": 1,
        "price": 10,
        "note": None,
        "oldPrice": 10,
        "meta": {"views": 1},
    }
    assert await orders.find_by_id("up-1") == sold
    assert await orders.find_by_id("up-2") == {"_id": "up-2", "status": "pending", "stock": 0, "price": 20}
    assert await orders.update(field("status").eq("never"), sell) == 0
    await orders.update_by_id("up-1", Update().increment("meta.views", 2).unset("note", "missing"))
    changed = await orders.find_by_id("up-1")
    assert changed is not None
    assert changed["meta"] == {"views": 3}
    assert "note" not in changed


async def test_update_refusals_change_nothing(client: AsyncMppClient) -> None:
    shop = client.project("data_fields_refused")
    await shop.create()
    orders = shop.collection("orders")
    await orders.create()
    counted: Document = {"_id": "ur-1", "kind": "a", "views": 1}
    worded: Document = {"_id": "ur-2", "kind": "a", "views": "many"}
    await orders.bulk_save([counted, worded])
    with pytest.raises(NotFoundError) as missing:
        await orders.update_by_id("ur-9", Update().set("views", 1))
    assert missing.value.raw_code == "404-2"
    assert await orders.find_by_id("ur-9") is None
    with pytest.raises(MppError) as by_id:
        await orders.update_by_id("ur-2", Update().set("kind", "b").increment("views", 1))
    assert by_id.value.raw_code == "400-60"
    with pytest.raises(MppError) as by_filter:
        await orders.update(field("kind").eq("a"), Update().increment("views", 1))
    assert by_filter.value.raw_code == "400-60"
    assert await orders.find_by_id("ur-1") == counted
    assert await orders.find_by_id("ur-2") == worded


async def test_concurrent_increments_all_count(client: AsyncMppClient) -> None:
    shop = client.project("data_counter")
    await shop.create()
    counters = shop.collection("counters")
    await counters.create()
    await counters.save({"_id": "c-1"})
    await asyncio.gather(*(counters.update_by_id("c-1", Update().increment("hits", 1)) for _ in range(40)))
    assert await counters.find_by_id("c-1") == {"_id": "c-1", "hits": 40}


def test_the_sync_client_updates_single_fields(sync_client: MppClient) -> None:
    shop = sync_client.project("data_fields_sync")
    shop.create()
    orders = shop.collection("orders")
    orders.create()
    orders.save({"_id": "us-1", "status": "new", "views": 1})
    assert orders.update(field("status").eq("new"), Update().increment("views", 1).copy("before", "views")) == 1
    orders.update_by_id("us-1", Update().set("status", "done").unset("before"))
    assert orders.find_by_id("us-1") == {"_id": "us-1", "status": "done", "views": 2}
    assert orders.update(field("status").eq("never"), Update().unset("views")) == 0
    with pytest.raises(NotFoundError):
        orders.update_by_id("us-9", Update().unset("views"))
    with pytest.raises(MppError) as refused:
        orders.update_by_id("us-1", Update().increment("status", 1))
    assert refused.value.raw_code == "400-60"
    assert orders.find_by_id("us-1") == {"_id": "us-1", "status": "done", "views": 2}


async def test_insert_refuses_an_id_that_is_already_stored(client: AsyncMppClient) -> None:
    shop = client.project("data_insert")
    await shop.create()
    orders = shop.collection("orders")
    await orders.create()
    inserted = await orders.insert({"_id": "in-1", "status": "new"})
    assert (inserted.id, inserted.inserted) == ("in-1", True)
    with pytest.raises(ConflictError) as refused:
        await orders.insert({"_id": "in-1", "status": "replaced"})
    assert refused.value.raw_code == "409-18"
    assert await orders.find_by_id("in-1") == {"_id": "in-1", "status": "new"}
    generated = await orders.insert({"status": "generated"})
    assert generated.inserted
    assert generated.id
    async with client.transaction() as tx:
        inside = tx.collection("data_insert", "orders")
        with pytest.raises(ConflictError) as refused_inside:
            await inside.insert({"_id": "in-1", "status": "replaced"})
        assert refused_inside.value.raw_code == "409-18"
        await inside.insert({"_id": "in-2", "status": "new"})
    assert await orders.find_by_id("in-1") == {"_id": "in-1", "status": "new"}
    assert await orders.find_by_id("in-2") == {"_id": "in-2", "status": "new"}


async def test_bulk_insert_refuses_the_whole_batch_for_one_stored_id(client: AsyncMppClient) -> None:
    shop = client.project("data_bulk_insert")
    await shop.create()
    orders = shop.collection("orders")
    await orders.create()
    inserted = await orders.bulk_insert([{"_id": "ia-1", "n": 1}, {"_id": "ia-2", "n": 2}])
    assert (inserted.inserted_ids, inserted.updated_ids) == (("ia-1", "ia-2"), ())
    fresh: Document = {"_id": "ia-3"}
    taken: Document = {"_id": "ia-2", "n": 9}
    with pytest.raises(ConflictError, match="ia-2") as refused:
        await orders.bulk_insert([fresh, taken])
    assert refused.value.raw_code == "409-18"
    assert await orders.find_by_id("ia-3") is None
    assert await orders.find_by_id("ia-2") == {"_id": "ia-2", "n": 2}
    async with client.transaction() as tx:
        inside = tx.collection("data_bulk_insert", "orders")
        await inside.bulk_insert([{"_id": "ia-4"}])
        with pytest.raises(ConflictError):
            await inside.bulk_insert([{"_id": "ia-5"}, {"_id": "ia-4"}])
    assert await orders.find_by_id("ia-4") is not None
    assert await orders.find_by_id("ia-5") is None


async def test_bulk_save_reports_inserted_and_updated_ids(client: AsyncMppClient) -> None:
    shop = client.project("data_bulk")
    await shop.create()
    orders = shop.collection("orders")
    await orders.create()
    await orders.save({"_id": "b-1", "n": 0})
    updated: Document = {"_id": "b-1", "n": 1}
    inserted: Document = {"_id": "b-2", "n": 2}
    unnamed: Document = {"n": 3}
    result = await orders.bulk_save([updated, inserted, unnamed])
    assert result.updated_ids == ("b-1",)
    assert result.inserted_ids[0] == "b-2"
    assert len(result.inserted_ids) == 2
    with pytest.raises(MppError) as duplicate:
        await orders.bulk_save([{"_id": "d"}, {"_id": "d"}])
    assert duplicate.value.raw_code == "400-3"
    with pytest.raises(ConflictError):
        await client.project("data_bulk").create()


def test_a_dataclass_collection_round_trips_through_the_sync_client(sync_client: MppClient) -> None:
    shop = sync_client.project("data_typed")
    shop.create()
    shop.collection("invoices").create()
    invoices = shop.collection("invoices", Invoice)
    saved = invoices.save(Invoice(Status.NEW, 12.5, [Line("a", 2)]))
    assert saved.id is not None
    stored = invoices.find_by_id(saved.id)
    assert stored == Invoice(Status.NEW, 12.5, [Line("a", 2)], saved.id)
    invoices.save(Invoice(Status.PAID, 3, [], "inv-2"))
    paid = invoices.query().filter(field("status").eq(Status.PAID)).to_list()
    assert paid == [Invoice(Status.PAID, 3.0, [], "inv-2")]
