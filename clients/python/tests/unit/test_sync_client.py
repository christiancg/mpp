from __future__ import annotations

import threading
from collections.abc import Iterator
from typing import Any

import pytest

from mpp import (
    ClientSettings,
    ConnectionLostError,
    ListenUpdate,
    MppClient,
    MppError,
    ServerAddress,
    Update,
    field,
)
from mpp.internal.portal import Portal
from mpp.internal.values_codec import JsonObject
from tests.support.clients import connect_blocking
from tests.support.fake_server import FakeServer, Session
from tests.support.recording_channel import ok
from tests.support.server_process import free_port
from tests.unit.test_listens import ListenServer, push


class Answers(ListenServer):
    def __call__(self, request: JsonObject, session: Session) -> None:
        kind = request.get("type")
        if kind == "START_TRANSACTION":
            session.send(ok(request, transactionId="tx-1"))
        elif kind == "FIND_BY_ID":
            session.send(ok(request, document={"_id": request["_id"], "at": "#time(10:00)"}))
        else:
            super().__call__(request, session)


@pytest.fixture
def server() -> Iterator[tuple[Portal, FakeServer]]:
    portal = Portal("fake-server")
    fake = portal.run(FakeServer.start(Answers()))
    yield portal, fake
    portal.run(fake.close())
    portal.stop(2)


@pytest.fixture
def client(server: tuple[Portal, FakeServer]) -> Iterator[MppClient]:
    connected = connect_blocking(server[1].settings())
    yield connected
    connected.close()


def test_connect_failure_stops_the_runtime() -> None:
    settings = ClientSettings(hosts=(ServerAddress("127.0.0.1", free_port()),), connect_timeout=2)
    before = threading.active_count()
    with pytest.raises(ConnectionLostError):
        MppClient.connect(settings)
    assert threading.active_count() <= before + 1


def test_sync_calls_return_plain_values(client: MppClient) -> None:
    orders = client.project("shop").collection("orders")
    assert orders.name == "orders"
    assert orders.project_name == "shop"
    found = orders.find_by_id("o-1")
    assert found is not None
    assert found["_id"] == "o-1"
    assert orders.query().filter(field("a").eq(1)).to_list() == []
    assert orders.query().raw({"type": "LIMIT", "limit": 1}).to_list() == []
    assert orders.insert({"_id": "o-2"}).id is None
    assert orders.update_where(field("a").eq(1), {"b": 2}) == 0
    assert orders.update(field("a").eq(1), Update().set("b", 2)) == 0
    orders.update_by_id("o-1", Update().increment("b", 1))
    assert orders.delete_where(field("a").eq(1)) == 0
    assert client.settings.pool_size == 8


def test_a_with_block_transaction_commits_and_a_failing_one_rolls_back(
    client: MppClient, server: tuple[Portal, FakeServer]
) -> None:
    fake = server[1]
    with client.transaction() as transaction:
        assert transaction.id == "tx-1"
        transaction.collection("shop", "orders").save({"_id": "o-1"})
        assert not transaction.collection("shop", "orders").insert({"_id": "o-2"}).inserted
        assert transaction.collection("shop", "orders").update_where(field("status").eq("new"), {"status": "void"}) == 0
        orders = transaction.collection("shop", "orders")
        assert orders.update(field("status").eq("new"), Update().unset("status")) == 0
        orders.update_by_id("o-1", Update().increment("total", 1))
        assert transaction.collection("shop", "orders").delete_where(field("status").eq("void")) == 0
    assert fake.requests_of_type("COMMIT_TRANSACTION")
    with pytest.raises(RuntimeError), client.transaction():
        raise RuntimeError("body")
    assert fake.requests_of_type("ROLLBACK_TRANSACTION")
    with client.begin_transaction() as left_open:
        assert left_open.is_open
    assert len(fake.requests_of_type("ROLLBACK_TRANSACTION")) == 2


def test_a_sync_listen_handler_runs_on_its_own_thread_and_may_call_the_client(
    client: MppClient, server: tuple[Portal, FakeServer]
) -> None:
    portal, fake = server
    orders = client.project("shop").collection("orders")
    seen: list[tuple[bool, str, Any]] = []
    arrived = threading.Event()

    def on_update(update: ListenUpdate[Any]) -> None:
        found = orders.find_by_id("from-handler")
        seen.append((update.initial, threading.current_thread().name, found))
        if len(seen) == 2:
            arrived.set()

    with orders.listen(on_update, orders.query().filter(field("a").eq(1))) as subscription:
        assert subscription.listen_id == "L1"
        assert subscription.is_active
        listen_session = fake.sessions[-1]
        portal.run(_send(listen_session, push("L1", [{"_id": "x"}])))
        assert arrived.wait(5)
    assert [entry[0] for entry in seen] == [True, False]
    assert all(entry[1].startswith("mpp-listen") for entry in seen)
    assert seen[0][2] is not None
    assert seen[0][2]["_id"] == "from-handler"


async def _send(session: Session, frame: JsonObject) -> None:
    session.send(frame)


def test_close_is_idempotent_and_later_calls_are_refused(server: tuple[Portal, FakeServer]) -> None:
    client = connect_blocking(server[1].settings())
    project = client.project("shop")
    client.close()
    client.close()
    with pytest.raises(MppError, match="closed"):
        project.list_collections()


def test_the_client_is_a_context_manager(server: tuple[Portal, FakeServer]) -> None:
    with connect_blocking(server[1].settings()) as client:
        assert client.list_projects() == ()
    with pytest.raises(MppError):
        client.server_info()
