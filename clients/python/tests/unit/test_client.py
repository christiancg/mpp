from __future__ import annotations

import asyncio
from collections.abc import AsyncIterator

import pytest

from mpp import (
    AsyncMppClient,
    AsyncTransaction,
    ClientSettings,
    ConnectionLostError,
    Credentials,
    MppError,
    ServerAddress,
    UnknownOutcomeError,
    Update,
    field,
)
from mpp.internal.client_core import ClientCore
from mpp.internal.values_codec import JsonObject
from tests.support.clients import connect_async, open_core
from tests.support.fake_server import FakeServer, Responder, Session
from tests.support.recording_channel import error, ok
from tests.support.server_process import free_port


def transactional(commit_code: str | None = None) -> Responder:
    def answer(request: JsonObject, session: Session) -> None:
        kind = request.get("type")
        if kind == "START_TRANSACTION":
            session.send(ok(request, transactionId="tx-1"))
        elif kind == "COMMIT_TRANSACTION" and commit_code is not None:
            session.send(error(request, "ERROR", commit_code))
        elif kind == "SERVER_INFO":
            session.send(ok(request, server={"state": "READY", "version": "1.0"}))
        elif kind in {"LIST_PROJECTS", "GET_PROJECT_STATS"}:
            session.send(ok(request, projects=["shop"], stats={"memory": {}}))
        else:
            session.send(ok(request))

    return answer


@pytest.fixture
async def core(fake: FakeServer) -> AsyncIterator[ClientCore]:
    fake.responder = transactional()
    opened = await open_core(fake.settings(credentials=Credentials("alice", "pw")))
    yield opened
    await opened.close()


@pytest.fixture
def client(core: ClientCore) -> AsyncMppClient:
    return AsyncMppClient(core)


async def test_connect_fails_cleanly_when_no_server_answers() -> None:
    settings = ClientSettings(hosts=(ServerAddress("127.0.0.1", free_port()),), connect_timeout=2)
    with pytest.raises(ConnectionLostError):
        await AsyncMppClient.connect(settings)


async def test_client_level_reads(client: AsyncMppClient, fake: FakeServer) -> None:
    assert await client.list_projects() == ("shop",)
    info = await client.server_info()
    assert (info.state, info.version) == ("READY", "1.0")
    assert await client.project_stats() == {"memory": {}}
    assert client.settings.credentials == Credentials("alice", "pw")
    await client.change_password("pw", "new")
    assert fake.requests_of_type("SET_PASSWORD")[0] == {
        "type": "SET_PASSWORD",
        "username": "alice",
        "currentPassword": "pw",
        "newPassword": "new",
    }


async def test_change_password_needs_credentials(fake: FakeServer) -> None:
    async with await connect_async(fake.settings()) as anonymous:
        with pytest.raises(MppError, match="no credentials"):
            await anonymous.change_password("a", "b")


async def test_a_transaction_body_commits_on_a_clean_exit(client: AsyncMppClient, fake: FakeServer) -> None:
    async with client.transaction() as transaction:
        assert transaction.id == "tx-1"
        await transaction.collection("shop", "orders").save({"_id": "o-1"})
        await transaction.collection("shop", "orders").insert({"_id": "o-2"})
        await transaction.collection("shop", "orders").update_where(field("status").eq("new"), {"status": "void"})
        await transaction.collection("shop", "orders").update(field("status").eq("new"), Update().unset("status"))
        await transaction.collection("shop", "orders").update_by_id("o-1", Update().increment("total", 1))
        await transaction.collection("shop", "orders").delete_where(field("status").eq("void"))
    assert not transaction.is_open
    kinds = [request["type"] for request in fake.requests if request["type"] != "AUTHENTICATE"]
    assert kinds == ["START_TRANSACTION", *["SAVE"] * 5, "DELETE", "COMMIT_TRANSACTION"]
    assert [request.get("failOnUpdate") for request in fake.requests_of_type("SAVE")] == [None, True, None, None, None]
    sessions = {id(session) for session in fake.sessions if any(r["type"] == "SAVE" for r in session.requests)}
    assert len(sessions) == 1


async def test_a_failing_body_rolls_back_and_reraises(client: AsyncMppClient, fake: FakeServer) -> None:
    with pytest.raises(RuntimeError, match="body failed"):
        async with client.transaction():
            raise RuntimeError("body failed")
    assert fake.requests_of_type("ROLLBACK_TRANSACTION")
    assert not fake.requests_of_type("COMMIT_TRANSACTION")


async def test_a_body_that_ends_the_transaction_itself_is_not_committed_again(
    client: AsyncMppClient, fake: FakeServer
) -> None:
    async with client.transaction() as transaction:
        await transaction.rollback()
    assert not fake.requests_of_type("COMMIT_TRANSACTION")
    with pytest.raises(MppError, match="already committed or rolled back"):
        await transaction.commit()
    with pytest.raises(MppError, match="already committed"):
        transaction.collection("shop", "orders")


async def test_a_rollback_failure_does_not_hide_the_body_error(client: AsyncMppClient, fake: FakeServer) -> None:
    def refuse_rollback(request: JsonObject, session: Session) -> None:
        if request.get("type") == "ROLLBACK_TRANSACTION":
            session.send(error(request, "ERROR", "409-4"))
        else:
            transactional()(request, session)

    fake.responder = refuse_rollback
    with pytest.raises(RuntimeError, match="original"):
        async with client.transaction():
            raise RuntimeError("original")


async def test_an_unknown_commit_outcome_discards_the_connection(core: ClientCore, fake: FakeServer) -> None:
    fake.responder = transactional("500-34")
    state = await core.begin_transaction()
    pinned = state.lease.connection
    with pytest.raises(UnknownOutcomeError):
        await AsyncTransaction(state).commit()
    assert not pinned.is_open


async def test_a_transaction_used_as_a_context_rolls_back_when_left_open(
    client: AsyncMppClient, fake: FakeServer
) -> None:
    async with await client.begin_transaction() as transaction:
        query = transaction.collection("shop", "orders").query()
        assert await query.to_list() == []
    assert fake.requests_of_type("ROLLBACK_TRANSACTION")


async def test_a_lost_connection_during_start_discards_it(fake: FakeServer) -> None:
    def hang_up_on_start(request: JsonObject, session: Session) -> None:
        if request.get("type") == "START_TRANSACTION":
            session.close()
        else:
            session.send(ok(request))

    fake.responder = hang_up_on_start
    core = await open_core(fake.settings())
    async with AsyncMppClient(core) as client:
        with pytest.raises(ConnectionLostError):
            await client.begin_transaction()
        assert core.pool.connections_in_use == 0


async def test_closing_while_requests_run_fails_them(fake: FakeServer) -> None:
    fake.responder = lambda request, session: None
    client = await connect_async(fake.settings(shutdown_timeout=0.1))
    pending = asyncio.create_task(client.project("shop").collection("orders").find_by_id("o-1"))
    await fake.await_request("FIND_BY_ID")
    await client.close()
    pending.cancel()
    with pytest.raises((ConnectionLostError, asyncio.CancelledError)):
        await pending
