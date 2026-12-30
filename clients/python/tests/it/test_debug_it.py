from __future__ import annotations

import asyncio
import queue
import threading
from collections.abc import AsyncIterator

import pytest

from mpp import (
    AsyncMppClient,
    AsyncProject,
    Breakpoint,
    DebugAction,
    DebugEndedEvent,
    DebugEvent,
    DebugRunKind,
    DebugStoppedEvent,
    MppClient,
    MppError,
    ProcedureDefinition,
)
from tests.it.conftest import settings_for
from tests.support.server_process import ServerProcess

pytestmark = pytest.mark.it

PRICING = "export function total(order) {\n    const sum = order.qty * order.price;\n    return sum;\n}\n"
QUOTE = (
    'import args from "args";\n'
    'import { total } from "procedures/pricing";\n'
    "const order = { qty: args.qty, price: 5 };\n"
    "const result = total(order);\n"
    "return result;\n"
)
CALL_LINE = 4


class Inbox:
    def __init__(self) -> None:
        self.events: asyncio.Queue[DebugEvent] = asyncio.Queue()

    async def on_event(self, event: DebugEvent) -> None:
        await self.events.put(event)

    async def next(self, kind: type[DebugEvent]) -> DebugEvent:
        async with asyncio.timeout(30):
            while not isinstance(event := await self.events.get(), kind):
                pass
        return event


async def _stopped(inbox: Inbox) -> DebugStoppedEvent:
    event = await inbox.next(DebugStoppedEvent)
    assert isinstance(event, DebugStoppedEvent)
    return event


@pytest.fixture
async def shop(client: AsyncMppClient) -> AsyncIterator[AsyncProject]:
    project = client.project("debug_it")
    await project.create()
    await project.procedures().save(ProcedureDefinition("pricing", PRICING))
    await project.procedures().save(ProcedureDefinition("quote", QUOTE))
    yield project
    await project.drop()


async def test_a_breakpoint_pauses_a_call_that_is_inspected_stepped_into_and_continued(
    shop: AsyncProject, server: ServerProcess
) -> None:
    inbox = Inbox()
    session = await shop.debug(kinds=[DebugRunKind.CALL_PROCEDURE], on_event=inbox.on_event)
    assert session.id
    assert session.node_ids
    placed = await session.set_breakpoints("quote", [Breakpoint(CALL_LINE)])
    assert placed.version > 0
    assert [(spot.line, spot.verified) for spot in placed.breakpoints] == [(CALL_LINE, True)]
    async with await AsyncMppClient.connect(settings_for(server)) as caller:
        call = asyncio.create_task(caller.project("debug_it").procedures().call("quote", {"qty": 3}))
        stopped = await _stopped(inbox)
        assert (stopped.reason, stopped.procedure_name, stopped.kind) == ("breakpoint", "quote", "CALL_PROCEDURE")
        assert (stopped.module, stopped.line) == ("procedures/quote", CALL_LINE)
        assert stopped.breakpoint_ids == (placed.breakpoints[0].id,)
        run_id = stopped.run_id

        trace = await session.stack_trace(run_id)
        assert trace.total_frames >= 1
        top = trace.frames[0]
        assert (top.module, top.line) == ("procedures/quote", CALL_LINE)
        scopes = await session.scopes(run_id, top.id)
        assert scopes
        names = {
            variable.name
            for scope in scopes
            if not scope.expensive
            for variable in await session.variables(run_id, scope.variables_reference)
        }
        assert "order" in names
        evaluated = await session.evaluate(run_id, top.id, "order.qty * order.price")
        assert (evaluated.value, evaluated.value_type) == ("15", "number")
        with pytest.raises(MppError) as refused:
            await session.evaluate(run_id, top.id, "missing.field")
        assert refused.value.raw_code == "400-55"

        await session.control(run_id, DebugAction.STEP_INTO)
        stepped = await _stopped(inbox)
        assert (stepped.reason, stepped.module) == ("step", "procedures/pricing")
        library = await session.source(run_id, "procedures/pricing")
        assert library.source == PRICING
        inner = await session.stack_trace(run_id)
        assert inner.frames[0].module == "procedures/pricing"
        assert any(frame.module == "procedures/quote" for frame in inner.frames)

        await session.control(run_id, DebugAction.CONTINUE)
        ended = await inbox.next(DebugEndedEvent)
        assert isinstance(ended, DebugEndedEvent)
        assert ended.outcome == "OK"
        assert (await asyncio.wait_for(call, 30)).value == 15
    await session.detach()
    assert not session.is_active


def test_a_sync_session_pauses_a_call_made_from_another_thread(server: ServerProcess, sync_client: MppClient) -> None:
    project = sync_client.project("debug_sync_it")
    project.create()
    try:
        project.procedures().save(ProcedureDefinition("pricing", PRICING))
        project.procedures().save(ProcedureDefinition("quote", QUOTE))
        events: queue.Queue[DebugEvent] = queue.Queue()
        with project.debug(on_event=events.put) as session:
            session.set_breakpoints("quote", [Breakpoint(CALL_LINE)])
            results: list[object] = []
            with MppClient.connect(settings_for(server)) as caller:
                worker = threading.Thread(
                    target=lambda: results.append(
                        caller.project("debug_sync_it").procedures().call("quote", {"qty": 2}).value
                    )
                )
                worker.start()
                stopped = events.get(timeout=30)
                assert isinstance(stopped, DebugStoppedEvent)
                frame = session.stack_trace(stopped.run_id, levels=1).frames[0]
                assert session.evaluate(stopped.run_id, frame.id, "order.qty").value == "2"
                session.control(stopped.run_id, DebugAction.CONTINUE)
                worker.join(30)
            assert results == [10]
        assert not session.is_active
    finally:
        project.drop()
