from __future__ import annotations

import builtins
from collections.abc import Mapping

from mpp.aio.entrypoints import AsyncEntrypoints
from mpp.aio.middlewares import AsyncMiddlewares
from mpp.aio.procedures import AsyncProcedures
from mpp.aio.schedules import AsyncSchedules
from mpp.internal.portal import SyncRuntime
from mpp.results import ScriptResult
from mpp.scripting_types import (
    EntrypointDefinition,
    EntrypointInfo,
    EntrypointSaved,
    MiddlewareDefinition,
    MiddlewareInfo,
    MiddlewareSaved,
    ProcedureDefinition,
    ProcedureInfo,
    ScheduleDefinition,
    ScheduleInfo,
)


class Procedures:
    def __init__(self, runtime: SyncRuntime, inner: AsyncProcedures) -> None:
        self._runtime = runtime
        self._inner = inner

    def save(self, definition: ProcedureDefinition) -> int:
        return self._runtime.run(self._inner.save(definition))

    def delete(self, name: str) -> None:
        self._runtime.run(self._inner.delete(name))

    def list(self, include_source: bool | None = None) -> builtins.list[ProcedureInfo]:
        return self._runtime.run(self._inner.list(include_source))

    def call(self, name: str, args: Mapping[str, object] | None = None) -> ScriptResult:
        return self._runtime.run(self._inner.call(name, args))


class Schedules:
    def __init__(self, runtime: SyncRuntime, inner: AsyncSchedules) -> None:
        self._runtime = runtime
        self._inner = inner

    def save(self, definition: ScheduleDefinition) -> int:
        return self._runtime.run(self._inner.save(definition))

    def delete(self, name: str) -> None:
        self._runtime.run(self._inner.delete(name))

    def list(self, include_args: bool | None = None) -> builtins.list[ScheduleInfo]:
        return self._runtime.run(self._inner.list(include_args))


class Entrypoints:
    def __init__(self, runtime: SyncRuntime, inner: AsyncEntrypoints) -> None:
        self._runtime = runtime
        self._inner = inner

    def save(self, definition: EntrypointDefinition) -> EntrypointSaved:
        return self._runtime.run(self._inner.save(definition))

    def delete(self, name: str) -> None:
        self._runtime.run(self._inner.delete(name))

    def list(self) -> builtins.list[EntrypointInfo]:
        return self._runtime.run(self._inner.list())

    def close_live_streams(self, entrypoint_name: str | None = None) -> int:
        return self._runtime.run(self._inner.close_live_streams(entrypoint_name))


class Middlewares:
    def __init__(self, runtime: SyncRuntime, inner: AsyncMiddlewares) -> None:
        self._runtime = runtime
        self._inner = inner

    def save(self, definition: MiddlewareDefinition) -> MiddlewareSaved:
        return self._runtime.run(self._inner.save(definition))

    def delete(self, name: str) -> None:
        self._runtime.run(self._inner.delete(name))

    def list(self) -> builtins.list[MiddlewareInfo]:
        return self._runtime.run(self._inner.list())
