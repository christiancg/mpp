from __future__ import annotations

from collections.abc import Sequence
from types import TracebackType
from typing import Self

from mpp._async.debug import AsyncDebugSession
from mpp._internal.portal import SyncRuntime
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


class DebugSession:
    def __init__(self, runtime: SyncRuntime, inner: AsyncDebugSession) -> None:
        self._runtime = runtime
        self._inner = inner

    @property
    def id(self) -> str:
        return self._inner.id

    @property
    def nodes(self) -> tuple[str, ...]:
        return self._inner.nodes

    @property
    def is_active(self) -> bool:
        return self._inner.is_active

    def configure(
        self, *, kinds: Sequence[DebugRunKind] | None = None, pause_on_throw: bool | None = None
    ) -> tuple[str, ...]:
        return self._runtime.run(self._inner.configure(kinds=kinds, pause_on_throw=pause_on_throw))

    def set_breakpoints(self, procedure_name: str, breakpoints: Sequence[Breakpoint]) -> BreakpointsSet:
        return self._runtime.run(self._inner.set_breakpoints(procedure_name, breakpoints))

    def set_script_breakpoints(self, script: str, breakpoints: Sequence[Breakpoint]) -> ScriptBreakpointsSet:
        return self._runtime.run(self._inner.set_script_breakpoints(script, breakpoints))

    def control(self, run_id: str, action: DebugAction) -> None:
        self._runtime.run(self._inner.control(run_id, action))

    def pause(self, run_id: str | None = None) -> None:
        self._runtime.run(self._inner.pause(run_id))

    def stack_trace(self, run_id: str, *, start_frame: int = 0, levels: int = 0) -> StackTrace:
        return self._runtime.run(self._inner.stack_trace(run_id, start_frame=start_frame, levels=levels))

    def scopes(self, run_id: str, frame_id: int) -> tuple[DebugScope, ...]:
        return self._runtime.run(self._inner.scopes(run_id, frame_id))

    def variables(
        self,
        run_id: str,
        variables_reference: int,
        *,
        filter: VariablesFilter | None = None,  # noqa: A002
        start: int | None = None,
        count: int | None = None,
    ) -> tuple[DebugVariable, ...]:
        return self._runtime.run(
            self._inner.variables(run_id, variables_reference, filter=filter, start=start, count=count)
        )

    def evaluate(self, run_id: str, frame_id: int, expression: str) -> DebugEvaluation:
        return self._runtime.run(self._inner.evaluate(run_id, frame_id, expression))

    def source(self, run_id: str, module: str) -> DebugSource:
        return self._runtime.run(self._inner.source(run_id, module))

    def detach(self) -> None:
        self._runtime.run(self._inner.detach())

    def __enter__(self) -> Self:
        return self

    def __exit__(
        self,
        exc_type: type[BaseException] | None,
        exc: BaseException | None,
        traceback: TracebackType | None,
    ) -> None:
        self.detach()
