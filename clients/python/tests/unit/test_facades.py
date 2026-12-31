from __future__ import annotations

from dataclasses import dataclass
from typing import Any, cast

import pytest

from mpp import (
    AsyncAdmin,
    AsyncProject,
    ConflictError,
    Document,
    EntrypointDefinition,
    EntrypointMethod,
    MiddlewareCriteria,
    MiddlewareDefinition,
    MiddlewareMatch,
    MiddlewarePhase,
    NotFoundError,
    ProcedureDefinition,
    ScheduleDefinition,
    StaticMountDefinition,
    TriggerDefinition,
    TriggerEvent,
    TriggerRunDecision,
    Update,
    collection_key,
    field,
)
from mpp.internal.values_codec import JsonObject
from tests.support.protocol_fixtures import responses
from tests.support.recording_channel import RecordingChannel, error, ok, recording_context

FRAMES = {fixture.name: fixture.body["frame"] for fixture in responses()}


def _replying(*frames: str) -> RecordingChannel:
    channel = RecordingChannel()
    by_type = {str(FRAMES[name]["type"]): FRAMES[name] for name in frames}
    channel.replies = lambda request: by_type.get(str(request["type"]), ok(request))
    return channel


def _shop(channel: RecordingChannel) -> AsyncProject:
    return AsyncProject(recording_context(channel), "shop")


@dataclass
class Order:
    status: str
    id: str | None = None


class Upper:
    @staticmethod
    def encode(value: str) -> Document:
        return {"name": value.upper()}

    @staticmethod
    def decode(document: Document) -> str:
        return str(document.get("name", "")).lower()


async def test_data_replies_decode_to_results() -> None:
    orders = _shop(_replying("ok.save", "ok.bulk_save", "ok.find_by_id")).collection("orders")
    saved = await orders.save({"_id": "o-1"})
    assert (saved.id, saved.inserted) == ("o-1", True)
    existing: Document = {"_id": "o-1"}
    fresh: Document = {}
    bulk = await orders.bulk_save([existing, fresh])
    assert (bulk.inserted_ids, bulk.updated_ids) == (("o-2",), ("o-1",))
    found = await orders.find_by_id("o-1")
    assert found is not None
    assert found["_id"] == "o-1"


async def test_delete_where_sends_the_filter_and_reads_the_deleted_count() -> None:
    channel = _replying("ok.delete_where")
    orders = _shop(channel).collection("orders")
    assert await orders.delete_where(field("status").eq("archived")) == 3
    assert channel.requests[-1]["condition"] == {"fieldOperatorType": "EQUALS", "field": "status", "value": "archived"}
    silent = _shop(RecordingChannel()).collection("orders")
    assert await silent.delete_where(field("status").eq("archived")) == 0


async def test_update_where_sends_the_filter_and_patch_and_reads_the_updated_count() -> None:
    channel = _replying("ok.save_where")
    orders = _shop(channel).collection("orders")
    assert await orders.update_where(field("status").eq("pending"), {"status": "expired"}) == 3
    assert channel.requests[-1]["condition"] == {"fieldOperatorType": "EQUALS", "field": "status", "value": "pending"}
    assert channel.requests[-1]["document"] == {"status": "expired"}
    silent = _shop(RecordingChannel()).collection("orders")
    assert await silent.update_where(field("status").eq("pending"), {"status": "expired"}) == 0


async def test_update_sends_the_filter_and_changes_and_reads_the_updated_count() -> None:
    channel = _replying("ok.save_where")
    orders = _shop(channel).collection("orders")
    assert await orders.update(field("status").eq("pending"), Update().set("status", "expired")) == 3
    assert channel.requests[-1] == {
        "type": "SAVE",
        "project": "shop",
        "collection": "orders",
        "condition": {"fieldOperatorType": "EQUALS", "field": "status", "value": "pending"},
        "set": [{"field": "status", "value": "expired"}],
    }
    silent = _shop(RecordingChannel()).collection("orders")
    assert await silent.update(field("status").eq("pending"), Update().unset("status")) == 0


async def test_update_by_id_sends_the_id_and_raises_on_a_missing_document() -> None:
    channel = RecordingChannel()
    orders = _shop(channel).collection("orders")
    await orders.update_by_id("o-1", Update().unset("status"))
    assert channel.requests == [
        {"type": "SAVE", "project": "shop", "collection": "orders", "_id": "o-1", "unset": ["status"]}
    ]
    channel.replies = lambda request: error(request, "NOT_FOUND", "404-2")
    with pytest.raises(NotFoundError) as missing:
        await orders.update_by_id("o-1", Update().unset("status"))
    assert missing.value.raw_code == "404-2"


async def test_update_refuses_bad_arguments_before_sending() -> None:
    channel = RecordingChannel()
    orders = _shop(channel).collection("orders")
    with pytest.raises(ValueError, match="at least one change"):
        await orders.update(field("status").eq("pending"), Update())
    with pytest.raises(ValueError, match="at least one change"):
        await orders.update_by_id("o-1", Update())
    with pytest.raises(ValueError, match="invalid _id"):
        await orders.update_by_id("not an id", Update().unset("status"))
    with pytest.raises(TypeError, match="must be an Update"):
        await orders.update_by_id("o-1", cast(Any, {"status": "expired"}))
    assert channel.requests == []


async def test_insert_sends_fail_on_update_and_reads_the_save_reply() -> None:
    channel = _replying("ok.save")
    orders = _shop(channel).collection("orders")
    inserted = await orders.insert({"_id": "o-1", "status": "new"})
    assert (inserted.id, inserted.inserted) == ("o-1", True)
    assert channel.requests[-1]["failOnUpdate"] is True
    assert channel.requests[-1]["document"] == {"_id": "o-1", "status": "new"}
    refused = _replying("errors.409_18")
    with pytest.raises(ConflictError) as caught:
        await _shop(refused).collection("orders").insert({"_id": "o-1"})
    assert caught.value.raw_code == "409-18"


async def test_bulk_insert_sends_fail_on_update_and_bulk_save_does_not() -> None:
    channel = _replying("ok.bulk_save")
    orders = _shop(channel).collection("orders")
    inserted = await orders.bulk_insert([{"_id": "o-2"}])
    assert inserted.inserted_ids == ("o-2",)
    assert channel.requests[-1]["failOnUpdate"] is True
    assert channel.requests[-1]["documents"] == [{"_id": "o-2"}]
    await orders.bulk_save([{"_id": "o-2"}])
    assert "failOnUpdate" not in channel.requests[-1]
    refused = _replying("errors.409_18_bulk")
    with pytest.raises(ConflictError, match="o-1, o-2"):
        await _shop(refused).collection("orders").bulk_insert([{"_id": "o-1"}, {"_id": "o-2"}])


async def test_a_missing_document_is_none_only_for_404_2() -> None:
    channel = RecordingChannel()
    channel.replies = lambda request: error(request, "NOT_FOUND", "404-2")
    orders = _shop(channel).collection("orders")
    assert await orders.find_by_id("o-1") is None
    channel.replies = lambda request: error(request, "NOT_FOUND", "404-11")
    with pytest.raises(NotFoundError):
        await orders.find_by_id("o-1")


async def test_names_and_ids_are_checked_before_sending() -> None:
    channel = RecordingChannel()
    with pytest.raises(ValueError, match="project name"):
        _shop(channel).__class__(recording_context(channel), "x")
    with pytest.raises(ValueError, match="collection name"):
        _shop(channel).collection("a b")
    orders = _shop(channel).collection("orders")
    with pytest.raises(ValueError, match="_id"):
        await orders.find_by_id("bad id")
    with pytest.raises(ValueError, match="_id"):
        await orders.save({"_id": "x" * 65})
    assert channel.requests == []


async def test_typed_collections_encode_and_decode_through_their_codec() -> None:
    channel = RecordingChannel()
    channel.replies = lambda request: ok(request, results=[{"_id": "o-1", "status": "new"}], document={"name": "ANA"})
    shop = _shop(channel)
    orders = shop.collection("orders", Order)
    await orders.save(Order("new"))
    assert channel.last()["document"] == {"status": "new"}
    assert await orders.query().to_list() == [Order("new", "o-1")]
    names = shop.collection("names", codec=Upper())
    await names.save("ana")
    assert channel.last()["document"] == {"name": "ANA"}
    assert await names.find_by_id("n-1") == "ana"
    with pytest.raises(TypeError, match="not both"):
        shop.collection("x-y", Order, codec=Upper())  # type: ignore[call-overload]


async def test_ddl_and_project_replies() -> None:
    shop = _shop(_replying("ok.list_collections", "ok.get_project_stats", "ok.run_script", "ok.list_triggers"))
    assert shop.name == "shop"
    assert await shop.list_collections() == ("orders",)
    assert await shop.stats() == {"memory": {"userCacheBytes": 1}}
    result = await shop.run_script("return 1;")
    assert (result.value, result.logs, result.logs_truncated) == ({"n": 1}, ("x",), False)
    assert [(trigger.name, trigger.collection) for trigger in await shop.list_triggers()] == [("audit", "orders")]
    empty = _shop(RecordingChannel())
    assert await empty.stats() == {}


async def test_index_and_schema_replies() -> None:
    orders = _shop(_replying("ok.reindex_primary_key", "ok.save_schema", "ok.get_schema")).collection("orders")
    reindexed = await orders.indexes().reindex_primary_key()
    assert (reindexed.rebuilt_fields, reindexed.primary_key_entry_count, reindexed.unversioned_entry_count) == (
        (),
        2,
        0,
    )
    assert await orders.schema().save({"type": "object"}) == ("w",)
    assert await orders.schema().get() == {"type": "object"}
    channel = RecordingChannel()
    channel.replies = lambda request: error(request, "NOT_FOUND", "404-12")
    assert await _shop(channel).collection("orders").schema().get() is None


async def test_text_indexes_are_named_by_their_field() -> None:
    channel = RecordingChannel()
    indexes = _shop(channel).collection("orders").indexes()
    await indexes.create_text("title")
    await indexes.drop_text("title")
    assert [
        (request["type"], request.get("field"), request.get("fields"), request["text"]) for request in channel.requests
    ] == [
        ("CREATE_INDEX", "title", None, True),
        ("DROP_INDEX", "title", None, True),
    ]


async def test_scripting_replies() -> None:
    shop = _shop(
        _replying(
            "ok.save_procedure",
            "ok.list_procedures",
            "ok.call_procedure",
            "ok.save_schedule",
            "ok.list_schedules",
            "ok.save_entrypoint",
            "ok.list_entrypoints",
        )
    )
    assert await shop.procedures().save(ProcedureDefinition("recalc", "return 1;")) == 4
    procedures = await shop.procedures().list()
    assert (procedures[0].name, procedures[0].version, procedures[0].enabled) == ("recalc", 4, True)
    assert (await shop.procedures().call("recalc")).value == 42
    assert await shop.schedules().save(ScheduleDefinition("nightly", "rollup", interval_ms=1000)) == 3
    schedules = await shop.schedules().list()
    assert (schedules[0].name, schedules[0].cron, schedules[0].enabled) == ("nightly", None, True)
    saved = await shop.entrypoints().save(EntrypointDefinition("getOrder", EntrypointMethod.GET, "/o", "getOrder"))
    assert (saved.version, saved.procedure_version) == (1, 3)
    entrypoints = await shop.entrypoints().list()
    assert (entrypoints[0].name, entrypoints[0].method, entrypoints[0].path, entrypoints[0].url) == (
        "getOrder",
        "GET",
        "/orders/{id}",
        "/shop/orders/{id}",
    )
    assert (entrypoints[0].enabled, entrypoints[0].timeout_ms, entrypoints[0].version) == (True, 0, 0)
    assert (entrypoints[0].procedure_name, entrypoints[0].definer, entrypoints[0].disabled_reason) == ("", None, None)
    assert entrypoints[0].description is None
    await shop.entrypoints().delete("getOrder")


async def test_entrypoint_replies_carry_every_field() -> None:
    row = {
        "name": "ping",
        "method": "POST",
        "path": "/ping",
        "url": "/shop/ping",
        "procedureName": "noop",
        "timeoutMs": 5000,
        "enabled": False,
        "version": 2,
        "definer": "alice",
        "description": "health",
        "disabledReason": "procedure missing",
    }
    channel = RecordingChannel()
    channel.replies = lambda request: ok(request, entrypoints=[row])
    entrypoints = _shop(channel).entrypoints()
    saved = await entrypoints.save(EntrypointDefinition("ping", EntrypointMethod.POST, "/ping", "noop"))
    assert (saved.version, saved.procedure_version) == (0, 0)
    listed = (await entrypoints.list())[0]
    assert (listed.procedure_name, listed.timeout_ms, listed.enabled, listed.version) == ("noop", 5000, False, 2)
    assert (listed.definer, listed.description, listed.disabled_reason) == ("alice", "health", "procedure missing")
    assert listed.raw == row


async def test_middleware_replies() -> None:
    middlewares = _shop(_replying("ok.save_middleware", "ok.list_middlewares")).middlewares()
    saved = await middlewares.save(MiddlewareDefinition("auth", MiddlewarePhase.INGRESS, "checkToken"))
    assert (saved.version, saved.procedure_version) == (1, 2)
    listed = (await middlewares.list())[0]
    assert (listed.name, listed.phase, listed.order, listed.procedure_name) == ("auth", "INGRESS", 10, "checkToken")
    assert (listed.match, listed.enabled, listed.timeout_ms, listed.version) == (None, True, 0, 0)
    assert (listed.definer, listed.description, listed.disabled_reason) == (None, None, None)
    await middlewares.delete("auth")


async def test_middleware_replies_carry_every_field() -> None:
    row = {
        "name": "cors",
        "phase": "EGRESS",
        "order": 3,
        "match": {
            "methods": ["GET", "BREW"],
            "pathPrefix": "/orders",
            "entrypoints": ["listOrders"],
            "exclude": [{"methods": ["POST"]}, {"pathPrefix": "/orders/public"}, "bad"],
        },
        "procedureName": "cors",
        "timeoutMs": 2000,
        "enabled": False,
        "version": 4,
        "definer": "alice",
        "description": "headers",
        "disabledReason": "definer lost RUN",
    }
    channel = RecordingChannel()
    channel.replies = lambda request: ok(request, middlewares=[row, {"name": "bare", "match": {"exclude": "x"}}])
    middlewares = _shop(channel).middlewares()
    saved = await middlewares.save(
        MiddlewareDefinition("cors", MiddlewarePhase.EGRESS, "cors", match=MiddlewareMatch())
    )
    assert (saved.version, saved.procedure_version) == (0, 0)
    assert channel.last()["match"] == {}
    listed, bare = await middlewares.list()
    assert listed.match == MiddlewareMatch(
        (EntrypointMethod.GET,),
        "/orders",
        ("listOrders",),
        (MiddlewareCriteria(methods=(EntrypointMethod.POST,)), MiddlewareCriteria(path_prefix="/orders/public")),
    )
    assert (listed.phase, listed.order, listed.timeout_ms, listed.enabled, listed.version) == (
        "EGRESS",
        3,
        2000,
        False,
        4,
    )
    assert (listed.definer, listed.description, listed.disabled_reason) == ("alice", "headers", "definer lost RUN")
    assert listed.raw == row
    assert bare.match == MiddlewareMatch()


async def test_static_mount_replies() -> None:
    static_mounts = _shop(_replying("ok.save_static_mount", "ok.list_static_mounts")).static_mounts()
    saved = await static_mounts.save(StaticMountDefinition("site", "/", "/public"))
    assert saved.version == 1
    listed = (await static_mounts.list())[0]
    assert (listed.name, listed.path_prefix, listed.directory, listed.url) == ("site", "/", "/public", "/shop")
    assert (listed.index_file, listed.fallback_file, listed.cache_control) == ("index.html", None, "no-cache")
    assert (listed.serve_hidden, listed.enabled, listed.version, listed.definer) == (False, True, 1, "admin")
    assert (listed.created_at, listed.updated_at) == (1795553577765, 1795553577765)
    assert (listed.description, listed.updated_by, listed.disabled_reason) == (None, None, None)
    await static_mounts.delete("site")


async def test_static_mount_replies_carry_every_field() -> None:
    row = {
        "name": "docs",
        "pathPrefix": "/docs",
        "directory": "/site/docs",
        "indexFile": None,
        "fallbackFile": "404.html",
        "cacheControl": "max-age=60",
        "serveHidden": True,
        "enabled": False,
        "definer": "alice",
        "description": "manual",
        "version": 4,
        "createdAt": 10,
        "updatedAt": 20,
        "updatedBy": "bob",
        "disabledReason": "definer lost READ",
        "url": "/shop/docs",
    }
    channel = RecordingChannel()
    channel.replies = lambda request: ok(request, staticMounts=[row, {"name": "bare"}])
    static_mounts = _shop(channel).static_mounts()
    assert (await static_mounts.save(StaticMountDefinition("docs", "/docs", "/site/docs"))).version == 0
    assert channel.last() == {
        "type": "SAVE_STATIC_MOUNT",
        "project": "shop",
        "name": "docs",
        "pathPrefix": "/docs",
        "directory": "/site/docs",
    }
    listed, bare = await static_mounts.list()
    assert (listed.index_file, listed.fallback_file, listed.cache_control, listed.serve_hidden) == (
        None,
        "404.html",
        "max-age=60",
        True,
    )
    assert (listed.enabled, listed.version, listed.created_at, listed.updated_at) == (False, 4, 10, 20)
    assert (listed.definer, listed.description, listed.updated_by) == ("alice", "manual", "bob")
    assert (listed.disabled_reason, listed.url, listed.raw) == ("definer lost READ", "/shop/docs", row)
    assert (bare.path_prefix, bare.directory, bare.url, bare.cache_control) == ("", "", "", "")
    assert (bare.serve_hidden, bare.enabled, bare.version, bare.definer) == (False, True, 0, None)


async def test_trigger_replies() -> None:
    triggers = (
        _shop(_replying("ok.save_trigger", "ok.list_triggers", "ok.test_trigger")).collection("orders").triggers()
    )
    saved = await triggers.save(TriggerDefinition("audit", "recalc", (TriggerEvent.CREATED,)))
    assert (saved.version, saved.definer) == (2, "alice")
    listed = await triggers.list()
    assert (listed[0].timing, listed[0].mode, listed[0].events) == ("AFTER", "DOCUMENT", ())
    tested = await triggers.test("audit", TriggerEvent.CREATED, {"_id": "o-1"})
    assert (tested.decision, tested.document, tested.reason, tested.stack) == ("REPLACE", {"_id": "o-1"}, None, ())


async def test_definitions_are_validated() -> None:
    shop = _shop(RecordingChannel())
    with pytest.raises(ValueError, match="at least one event"):
        await shop.collection("orders").triggers().save(TriggerDefinition("a", "b", ()))
    with pytest.raises(ValueError, match="exactly one of cron and interval_ms"):
        await shop.schedules().save(ScheduleDefinition("a", "b"))
    with pytest.raises(ValueError, match="exactly one"):
        await shop.schedules().save(ScheduleDefinition("a", "b", cron="* * * * *", interval_ms=5))


async def test_entrypoint_definitions_are_validated() -> None:
    channel = RecordingChannel()
    entrypoints = _shop(channel).entrypoints()
    inline = ProcedureDefinition("a", "return 1;")
    with pytest.raises(ValueError, match="exactly one of procedure_name and procedure"):
        await entrypoints.save(EntrypointDefinition("a", EntrypointMethod.GET, "/a"))
    with pytest.raises(ValueError, match="exactly one of procedure_name and procedure"):
        await entrypoints.save(EntrypointDefinition("a", EntrypointMethod.GET, "/a", "b", inline))
    await entrypoints.save(
        EntrypointDefinition("a", EntrypointMethod.GET, "/a", procedure=ProcedureDefinition("a", "", if_version=0))
    )
    assert channel.requests[-1]["procedure"] == {"name": "a", "source": "", "ifVersion": 0}
    assert "ifVersion" not in channel.requests[-1]


async def test_middleware_definitions_are_validated() -> None:
    channel = RecordingChannel()
    middlewares = _shop(channel).middlewares()
    with pytest.raises(ValueError, match="a middleware takes exactly one of procedure_name and procedure"):
        await middlewares.save(MiddlewareDefinition("a", MiddlewarePhase.INGRESS))
    with pytest.raises(ValueError, match="a middleware takes exactly one of procedure_name and procedure"):
        await middlewares.save(
            MiddlewareDefinition("a", MiddlewarePhase.INGRESS, "b", ProcedureDefinition("a", "return 1;"))
        )
    await middlewares.save(
        MiddlewareDefinition("a", MiddlewarePhase.EGRESS, procedure=ProcedureDefinition("a", "", if_version=1))
    )
    assert channel.requests[-1]["procedure"] == {"name": "a", "source": "", "ifVersion": 1}


async def test_admin_replies() -> None:
    channel = _replying(
        "ok.list_users", "ok.list_transactions", "ok.list_script_runs", "ok.cancel_script_run", "ok.list_trigger_runs"
    )
    by_type: dict[str, JsonObject] = {"RESOLVE_TRIGGER_RUN": FRAMES["ok.resolve_trigger_run"]}
    replies = channel.replies
    channel.replies = lambda request: by_type.get(str(request["type"])) or replies(request)
    admin = AsyncAdmin(recording_context(channel))
    users = await admin.users().list()
    assert (users[0].username, users[0].admin, users[0].project_permissions) == ("alice", True, {})
    transactions = await admin.transactions().list()
    assert transactions[0].transaction_id == "550e8400-e29b-41d4-a716-446655440000"
    assert (transactions[0].age_ms, transactions[0].coordinator_reachable) == (42000, False)
    scripts = await admin.script_runs().list()
    assert scripts[0].kind == "RUN_SCRIPT"
    assert await admin.script_runs().cancel("r")
    runs = await admin.trigger_runs().list()
    assert (runs[0].trigger_run_id, runs[0].status, runs[0].attempts) == ("8f0e", "DEAD_LETTERED", 0)
    assert await admin.trigger_runs().resolve("8f0e", TriggerRunDecision.REPLAY)


@pytest.mark.parametrize("code", ["404-5", "404-3"])
async def test_an_empty_user_list_is_empty_for_404_5_and_404_3(code: str) -> None:
    channel = RecordingChannel()
    channel.replies = lambda request: error(request, "NOT_FOUND", code)
    assert await AsyncAdmin(recording_context(channel)).users().list() == []


def test_collection_key_joins_project_and_collection() -> None:
    assert collection_key("shop", "orders") == "shop|orders"
