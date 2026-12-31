from __future__ import annotations

from collections.abc import Sequence
from types import TracebackType
from typing import Protocol, Self

from mpp.debug_types import (
    Breakpoint,
    BreakpointsSet,
    DebugAction,
    DebugEvaluation,
    DebugRunKind,
    DebugScope,
    DebugSource,
    DebugVariable,
    ScriptBreakpointsSet,
    StackTrace,
    VariablesFilter,
)
from mpp.internal import debug_descriptors, debug_requests
from mpp.internal.response_decoder import strings
from mpp.internal.values_codec import JsonObject


class DebugChannel(Protocol):
    @property
    def is_open(self) -> bool: ...

    async def send(self, operation: str, request: JsonObject) -> JsonObject: ...

    async def close(self) -> None: ...


class AsyncDebugSession:
    def __init__(self, session_id: str, node_ids: tuple[str, ...], channel: DebugChannel) -> None:
        self._id = session_id
        self._node_ids = node_ids
        self._channel = channel
        self._detached = False

    @property
    def id(self) -> str:
        return self._id

    @property
    def node_ids(self) -> tuple[str, ...]:
        return self._node_ids

    @property
    def is_active(self) -> bool:
        return not self._detached and self._channel.is_open

    async def configure(
        self, *, kinds: Sequence[DebugRunKind] | None = None, pause_on_throw: bool | None = None
    ) -> tuple[str, ...]:
        reply = await self._channel.send("DEBUG_CONFIGURE", debug_requests.configure(self._id, kinds, pause_on_throw))
        self._node_ids = strings(reply.get("nodeIds"))
        return self._node_ids

    async def set_breakpoints(self, procedure_name: str, breakpoints: Sequence[Breakpoint]) -> BreakpointsSet:
        reply = await self._channel.send(
            "DEBUG_SET_BREAKPOINTS", debug_requests.set_breakpoints(self._id, procedure_name, breakpoints)
        )
        return debug_descriptors.breakpoints_set(reply)

    async def set_script_breakpoints(self, script: str, breakpoints: Sequence[Breakpoint]) -> ScriptBreakpointsSet:
        reply = await self._channel.send(
            "DEBUG_SET_BREAKPOINTS", debug_requests.set_script_breakpoints(self._id, script, breakpoints)
        )
        return debug_descriptors.script_breakpoints_set(reply)

    async def control(self, run_id: str, action: DebugAction) -> None:
        await self._channel.send("DEBUG_CONTROL", debug_requests.control(self._id, run_id, action))

    async def pause(self, run_id: str | None = None) -> None:
        await self._channel.send("DEBUG_CONTROL", debug_requests.control(self._id, run_id, DebugAction.PAUSE))

    async def stack_trace(self, run_id: str, *, start_frame: int = 0, levels: int = 0) -> StackTrace:
        reply = await self._channel.send(
            "DEBUG_STACK_TRACE", debug_requests.stack_trace(self._id, run_id, start_frame, levels)
        )
        return debug_descriptors.stack_trace(reply)

    async def scopes(self, run_id: str, frame_id: int) -> tuple[DebugScope, ...]:
        reply = await self._channel.send("DEBUG_SCOPES", debug_requests.scopes(self._id, run_id, frame_id))
        return debug_descriptors.scopes(reply)

    async def variables(
        self,
        run_id: str,
        variables_reference: int,
        *,
        filter_: VariablesFilter | None = None,
        start: int | None = None,
        count: int | None = None,
    ) -> tuple[DebugVariable, ...]:
        reply = await self._channel.send(
            "DEBUG_VARIABLES",
            debug_requests.variables(self._id, run_id, variables_reference, filter_, start, count),
        )
        return debug_descriptors.variables(reply)

    async def evaluate(self, run_id: str, frame_id: int, expression: str) -> DebugEvaluation:
        reply = await self._channel.send(
            "DEBUG_EVALUATE", debug_requests.evaluate(self._id, run_id, frame_id, expression)
        )
        return debug_descriptors.evaluation(reply)

    async def source(self, run_id: str, module: str) -> DebugSource:
        reply = await self._channel.send("DEBUG_SOURCE", debug_requests.source(self._id, run_id, module))
        return debug_descriptors.source(reply)

    async def detach(self) -> None:
        if self._detached:
            return
        self._detached = True
        try:
            if self._channel.is_open:
                await self._channel.send("DEBUG_DETACH", debug_requests.detach(self._id))
        finally:
            await self._channel.close()

    async def __aenter__(self) -> Self:
        return self

    async def __aexit__(
        self,
        exc_type: type[BaseException] | None,
        exc: BaseException | None,
        traceback: TracebackType | None,
    ) -> None:
        await self.detach()
