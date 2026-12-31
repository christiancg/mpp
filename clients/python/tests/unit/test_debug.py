from __future__ import annotations

import asyncio
import copy
from collections.abc import AsyncIterator
from typing import Any

import pytest

from mpp import (
    AsyncMppClient,
    AsyncProject,
    Breakpoint,
    ConnectionLostError,
    DebugAction,
    DebugContinuedEvent,
    DebugEndedEvent,
    DebugEvent,
    DebugOutputEvent,
    DebugReleasedEvent,
    DebugRunKind,
    DebugSessionEndedError,
    DebugStoppedEvent,
    ForbiddenError,
    MppError,
    UnavailableError,
    VariablesFilter,
)
from mpp.internal.client_core import ClientCore
from mpp.internal.values_codec import JsonObject
from tests.support.clients import open_core
from tests.support.fake_server import FakeServer, Session
from tests.support.protocol_fixtures import responses
from tests.support.recording_channel import RecordingChannel, error, ok, recording_context

FRAMES: dict[str, JsonObject] = {fixture.name: fixture.body["frame"] for fixture in responses()}
SESSION_ID = "9b2f6c1e-7d3a-4c55-8e21-0f4b8a6d2c11"
RUN_ID = "3c9e2a41-58b7-4f0d-9a62-1e7d4b8c0f35"
REPLIES = {
    "DEBUG_ATTACH": "ok.debug_attach",
    "DEBUG_CONFIGURE": "ok.debug_configure",
    "DEBUG_SET_BREAKPOINTS": "ok.debug_set_breakpoints",
    "DEBUG_CONTROL": "ok.debug_control",
    "DEBUG_STACK_TRACE": "ok.debug_stack_trace",
    "DEBUG_SCOPES": "ok.debug_scopes",
    "DEBUG_VARIABLES": "ok.debug_variables",
    "DEBUG_EVALUATE": "ok.debug_evaluate",
    "DEBUG_SOURCE": "ok.debug_source",
    "DEBUG_DETACH": "ok.debug_detach",
}


def frame(name: str) -> JsonObject:
    return copy.deepcopy(FRAMES[name])


class DebugServer:
    def __init__(self) -> None:
        self.refusal: str | None = None
        self.events_before_reply: list[JsonObject] = []

    def __call__(self, request: JsonObject, session: Session) -> None:
        kind = str(request.get("type"))
        if kind == "DEBUG_ATTACH" and self.refusal is not None:
            session.send(error(request, "FORBIDDEN", self.refusal))
            return
        reply = "ok.debug_set_script_breakpoints" if "script" in request else REPLIES.get(kind)
        if reply is None:
            session.send(ok(request))
            return
        for event in self.events_before_reply:
            session.send(event)
        session.send(frame(reply))


class Events:
    def __init__(self) -> None:
        self.events: list[DebugEvent] = []
        self.ended: list[MppError] = []
        self.changed = asyncio.Event()

    async def on_event(self, event: DebugEvent) -> None:
        self.events.append(event)
        self.changed.set()

    def on_ended(self, reason: MppError) -> None:
        self.ended.append(reason)
        self.changed.set()

    async def wait_for(self, condition: Any) -> None:
        async with asyncio.timeout(5):
            while not condition():
                self.changed.clear()
                await self.changed.wait()


@pytest.fixture
async def core(fake: FakeServer) -> AsyncIterator[ClientCore]:
    fake.responder = DebugServer()
    opened = await open_core(fake.settings())
    yield opened
    await opened.close()


@pytest.fixture
def client(core: ClientCore) -> AsyncMppClient:
    return AsyncMppClient(core)


def _shop(client: AsyncMppClient) -> AsyncProject:
    return client.project("shop")


def _open_sessions(core: ClientCore) -> int:
    return core.debuggers.open_sessions


async def test_attach_opens_its_own_connection_and_delivers_events_in_order(
    client: AsyncMppClient, core: ClientCore, fake: FakeServer
) -> None:
    events = Events()
    session = await _shop(client).debug(
        kinds=[DebugRunKind.CALL_PROCEDURE], pause_on_throw=True, on_event=events.on_event, on_ended=events.on_ended
    )
    assert session.id == SESSION_ID
    assert session.node_ids == ("n1", "n2")
    assert session.is_active
    assert _open_sessions(core) == 1
    attach = fake.requests_of_type("DEBUG_ATTACH")[0]
    assert attach == {"type": "DEBUG_ATTACH", "project": "shop", "kinds": ["CALL_PROCEDURE"], "pauseOnThrow": True}
    debug_session = fake.sessions[-1]
    assert attach in debug_session.requests
    for name in ("stopped", "stopped_exception", "continued", "output", "ended", "released"):
        debug_session.send(frame(f"frames.debug_{name}"))
    await events.wait_for(lambda: len(events.events) == 6)
    assert [type(event) for event in events.events] == [
        DebugStoppedEvent,
        DebugStoppedEvent,
        DebugContinuedEvent,
        DebugOutputEvent,
        DebugEndedEvent,
        DebugReleasedEvent,
    ]
    stopped = events.events[0]
    assert isinstance(stopped, DebugStoppedEvent)
    assert (stopped.run_id, stopped.kind, stopped.reason, stopped.breakpoint_ids) == (
        RUN_ID,
        "ENTRYPOINT",
        "breakpoint",
        (1,),
    )
    assert (stopped.module, stopped.line, stopped.column, stopped.holds_locks) == ("procedures/getOrder", 12, 5, False)
    assert stopped.node_id == "n1"
    assert stopped.error_name is None
    thrown = events.events[1]
    assert isinstance(thrown, DebugStoppedEvent)
    assert thrown.error_name == "TypeError"
    assert thrown.holds_locks
    assert events.events[3] == DebugOutputEvent(SESSION_ID, RUN_ID, "logpoint", "total is 42")
    assert events.events[4] == DebugEndedEvent(SESSION_ID, RUN_ID, "OK")
    assert events.events[5] == DebugReleasedEvent(SESSION_ID, RUN_ID, "pauseLimit")
    await session.detach()
    await session.detach()
    assert len(fake.requests_of_type("DEBUG_DETACH")) == 1
    assert fake.requests_of_type("CLOSE_CONNECTION")
    assert not session.is_active
    assert _open_sessions(core) == 0
    assert events.ended == []


async def test_every_request_of_a_session_decodes_its_reply(client: AsyncMppClient, fake: FakeServer) -> None:
    async with await _shop(client).debug() as session:
        assert await session.configure(kinds=[DebugRunKind.TRIGGER]) == ("local",)
        assert session.node_ids == ("local",)
        placed = await session.set_breakpoints("getOrder", [Breakpoint(12), Breakpoint(99, condition="x > 1")])
        assert (placed.procedure_name, placed.version, placed.node_ids) == ("getOrder", 3, ("local",))
        assert placed.source_hash is not None
        assert [(spot.id, spot.line, spot.verified) for spot in placed.breakpoints] == [(1, 12, True), (2, 99, False)]
        assert placed.breakpoints[1].message == "No statement at or after line 99"
        scripted = await session.set_script_breakpoints("return 1;", [Breakpoint(2), Breakpoint(3, condition="t > 10")])
        assert scripted.source_hash.startswith("c41d0f2b")
        assert scripted.node_ids == ("local",)
        assert [(spot.id, spot.line, spot.verified) for spot in scripted.breakpoints] == [(3, 2, True), (4, 3, True)]
        await session.control(RUN_ID, DebugAction.STEP_OVER)
        await session.pause()
        trace = await session.stack_trace(RUN_ID, start_frame=0, levels=20)
        assert trace.total_frames == 2
        assert [(entry.id, entry.name, entry.module, entry.line) for entry in trace.frames] == [
            (0, "total", "procedures/pricing", 4),
            (1, "main", "procedures/getOrder", 12),
        ]
        assert trace.frames[1].source_hash is None
        scopes = await session.scopes(RUN_ID, 0)
        assert [(scope.name, scope.variables_reference, scope.expensive) for scope in scopes] == [
            ("Local", 1, False),
            ("Module", 2, False),
        ]
        found = await session.variables(RUN_ID, 1, filter_=VariablesFilter.NAMED, start=0, count=10)
        assert [(row.name, row.value, row.type, row.indexed_variables) for row in found] == [
            ("order", "Object", "object", 0),
            ("lines", "Array(2)", "Array", 2),
        ]
        evaluated = await session.evaluate(RUN_ID, 0, "order.total * 2")
        assert (evaluated.value, evaluated.value_type, evaluated.variables_reference) == ("42", "number", 0)
        source = await session.source(RUN_ID, "procedures/pricing")
        assert source.module == "procedures/pricing"
        assert source.source.startswith("export function total")
    sent = {str(request["type"]): request for request in fake.sessions[-1].requests}
    assert sent["DEBUG_CONTROL"] == {"type": "DEBUG_CONTROL", "sessionId": SESSION_ID, "action": "PAUSE"}
    assert sent["DEBUG_VARIABLES"]["filter"] == "named"
    assert "DEBUG_DETACH" in sent


async def test_an_event_that_arrives_with_the_attach_reply_is_delivered(
    client: AsyncMppClient, fake: FakeServer
) -> None:
    server = DebugServer()
    server.events_before_reply = [frame("frames.debug_continued")]
    fake.responder = server
    events = Events()
    session = await _shop(client).debug(on_event=events.on_event)
    await events.wait_for(lambda: events.events)
    assert isinstance(events.events[0], DebugContinuedEvent)
    await session.detach()


async def test_the_server_ending_the_session_reaches_on_ended(client: AsyncMppClient, fake: FakeServer) -> None:
    events = Events()
    session = await _shop(client).debug(on_event=events.on_event, on_ended=events.on_ended)
    fake.sessions[-1].send(frame("frames.debug_session_ended"))
    await events.wait_for(lambda: events.ended)
    assert isinstance(events.ended[0], DebugSessionEndedError)
    assert events.ended[0].raw_code == "410-2"
    assert not session.is_active
    with pytest.raises(DebugSessionEndedError):
        await session.evaluate(RUN_ID, 0, "1")
    await session.detach()
    assert fake.requests_of_type("DEBUG_DETACH") == []
    assert len(events.ended) == 1


async def test_a_lost_connection_reaches_on_ended(client: AsyncMppClient, core: ClientCore, fake: FakeServer) -> None:
    events = Events()
    session = await _shop(client).debug(on_ended=events.on_ended)
    fake.sessions[-1].close()
    await events.wait_for(lambda: events.ended)
    assert isinstance(events.ended[0], ConnectionLostError)
    assert not session.is_active
    assert _open_sessions(core) == 0


async def test_unknown_events_are_skipped_and_failing_callbacks_do_not_stop_delivery(
    client: AsyncMppClient, fake: FakeServer
) -> None:
    seen: list[DebugEvent] = []
    done = asyncio.Event()

    def on_event(event: DebugEvent) -> None:
        seen.append(event)
        if len(seen) == 2:
            done.set()
        raise RuntimeError("ignored")

    session = await _shop(client).debug(on_event=on_event)
    unknown = frame("frames.debug_continued")
    unknown["event"] = "teleported"
    fake.sessions[-1].send(unknown)
    fake.sessions[-1].send(frame("frames.debug_continued"))
    fake.sessions[-1].send(frame("frames.debug_ended"))
    async with asyncio.timeout(5):
        await done.wait()
    assert [type(event) for event in seen] == [DebugContinuedEvent, DebugEndedEvent]
    await session.detach()


@pytest.mark.parametrize(("code", "raised"), [("403-7", ForbiddenError), ("503-23", UnavailableError)])
async def test_a_refused_attach_raises_and_closes_its_connection(
    client: AsyncMppClient, core: ClientCore, fake: FakeServer, code: str, raised: type[MppError]
) -> None:
    server = DebugServer()
    server.refusal = code
    fake.responder = server
    with pytest.raises(raised) as caught:
        await _shop(client).debug()
    assert caught.value.raw_code == code
    assert _open_sessions(core) == 0
    assert fake.requests_of_type("CLOSE_CONNECTION")


async def test_closing_the_client_closes_debug_sessions(client: AsyncMppClient) -> None:
    events = Events()
    session = await _shop(client).debug(on_ended=events.on_ended)
    await client.close()
    assert not session.is_active
    assert events.ended == []


async def test_debugging_needs_a_client_context() -> None:
    project = AsyncProject(recording_context(RecordingChannel()), "shop")
    with pytest.raises(MppError, match="not available"):
        await project.debug()
