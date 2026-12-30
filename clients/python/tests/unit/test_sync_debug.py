from __future__ import annotations

import threading
from collections.abc import Iterator

import pytest

from mpp import (
    Breakpoint,
    DebugAction,
    DebugEvaluation,
    DebugEvent,
    DebugRunKind,
    DebugSession,
    DebugStoppedEvent,
    MppClient,
    MppError,
    VariablesFilter,
)
from mpp.internal.portal import Portal
from mpp.internal.values_codec import JsonObject
from tests.support.clients import connect_blocking
from tests.support.fake_server import FakeServer, Session
from tests.unit.test_debug import RUN_ID, SESSION_ID, DebugServer, frame


@pytest.fixture
def server() -> Iterator[tuple[Portal, FakeServer]]:
    portal = Portal("fake-debug-server")
    fake = portal.run(FakeServer.start(DebugServer()))
    yield portal, fake
    portal.run(fake.close())
    portal.stop(2)


@pytest.fixture
def client(server: tuple[Portal, FakeServer]) -> Iterator[MppClient]:
    connected = connect_blocking(server[1].settings())
    yield connected
    connected.close()


async def _send(session: Session, sent: JsonObject) -> None:
    session.send(sent)


def test_a_sync_session_calls_back_on_its_own_thread_which_may_use_the_session(
    client: MppClient, server: tuple[Portal, FakeServer]
) -> None:
    portal, fake = server
    evaluated: list[tuple[str, DebugEvaluation]] = []
    ended: list[MppError] = []
    arrived = threading.Event()
    holder: list[DebugSession] = []

    def on_event(event: DebugEvent) -> None:
        assert isinstance(event, DebugStoppedEvent)
        active = holder[0]
        evaluated.append((threading.current_thread().name, active.evaluate(event.run_id, 0, "order.total * 2")))
        arrived.set()

    with client.project("shop").debug(
        kinds=[DebugRunKind.ENTRYPOINT], on_event=on_event, on_ended=ended.append
    ) as session:
        holder.append(session)
        assert session.id == SESSION_ID
        assert session.node_ids
        assert session.is_active
        portal.run(_send(fake.sessions[-1], frame("frames.debug_stopped")))
        assert arrived.wait(5)
        assert session.configure(pause_on_throw=True) == ("local",)
        assert session.set_breakpoints("getOrder", [Breakpoint(12)]).version == 3
        assert session.set_script_breakpoints("return 1;", [Breakpoint(1)]).source_hash
        session.control(RUN_ID, DebugAction.CONTINUE)
        session.pause(RUN_ID)
        assert session.stack_trace(RUN_ID, levels=1).total_frames == 2
        assert session.scopes(RUN_ID, 0)[0].name == "Local"
        assert session.variables(RUN_ID, 3, filter_=VariablesFilter.INDEXED)[1].indexed_variables == 2
        assert session.source(RUN_ID, "procedures/pricing").source_hash
    assert evaluated[0][0].startswith("mpp-listen")
    assert evaluated[0][1].value == "42"
    assert not session.is_active
    assert ended == []
    session.detach()
    assert len(fake.requests_of_type("DEBUG_DETACH")) == 1
