from __future__ import annotations

from collections.abc import Callable, Mapping, Sequence
from typing import Any, TypeVar, overload

from mpp.aio.project import AsyncProject
from mpp.blocking.collection import Collection
from mpp.blocking.debug import DebugSession
from mpp.blocking.files import ProjectFiles
from mpp.blocking.resources import Resources
from mpp.blocking.scripting import Entrypoints, Middlewares, Procedures, Schedules
from mpp.blocking.static_mounts import StaticMounts
from mpp.debug_types import DebugEvent, DebugRunKind
from mpp.document import Document, DocumentCodec
from mpp.errors import MppError
from mpp.internal.client_context import ClientContext, debuggers_of
from mpp.internal.codecs import codec_for
from mpp.internal.collection_ops import CollectionOps
from mpp.internal.handler_adapter import threaded_debug_callbacks
from mpp.internal.portal import SyncRuntime
from mpp.quota_types import ProjectQuota, QuotaLimit
from mpp.results import ScriptResult
from mpp.scripting_types import TriggerInfo

T = TypeVar("T")
R = TypeVar("R")
M = TypeVar("M")


class Project:
    def __init__(self, runtime: SyncRuntime, context: ClientContext, name: str) -> None:
        self._runtime = runtime
        self._context = context
        self._inner = AsyncProject(context, name)

    @property
    def name(self) -> str:
        return self._inner.name

    def create(self, quotas: Mapping[ProjectQuota, int] | None = None) -> None:
        self._runtime.run(self._inner.create(quotas))

    def drop(self) -> None:
        self._runtime.run(self._inner.drop())

    def list_collections(self) -> tuple[str, ...]:
        return self._runtime.run(self._inner.list_collections())

    @overload
    def collection(self, name: str) -> Collection[Document, Document]: ...

    @overload
    def collection(self, name: str, model: type[M]) -> Collection[M, M]: ...

    @overload
    def collection(self, name: str, *, codec: DocumentCodec[T, R]) -> Collection[T, R]: ...

    def collection(
        self,
        name: str,
        model: type[Any] | None = None,
        *,
        codec: DocumentCodec[Any, Any] | None = None,
    ) -> Collection[Any, Any]:
        return Collection(self._runtime, CollectionOps(self._context, self._inner.name, name, codec_for(model, codec)))

    def stats(self) -> Document:
        return self._runtime.run(self._inner.stats())

    def set_owners(self, owners: Sequence[str]) -> None:
        self._runtime.run(self._inner.set_owners(owners))

    def set_quotas(self, quotas: Mapping[ProjectQuota, int | None]) -> dict[ProjectQuota, QuotaLimit]:
        return self._runtime.run(self._inner.set_quotas(quotas))

    def run_script(self, script: str, args: Mapping[str, object] | None = None) -> ScriptResult:
        return self._runtime.run(self._inner.run_script(script, args))

    def procedures(self) -> Procedures:
        return Procedures(self._runtime, self._inner.procedures())

    def schedules(self) -> Schedules:
        return Schedules(self._runtime, self._inner.schedules())

    def entrypoints(self) -> Entrypoints:
        return Entrypoints(self._runtime, self._inner.entrypoints())

    def middlewares(self) -> Middlewares:
        return Middlewares(self._runtime, self._inner.middlewares())

    def files(self) -> ProjectFiles:
        return ProjectFiles(self._runtime, self._context, self._inner.name)

    def static_mounts(self) -> StaticMounts:
        return StaticMounts(self._runtime, self._inner.static_mounts())

    def resources(self) -> Resources:
        return Resources(self._runtime, self._inner.resources())

    def list_triggers(self) -> list[TriggerInfo]:
        return self._runtime.run(self._inner.list_triggers())

    def debug(
        self,
        *,
        kinds: Sequence[DebugRunKind] | None = None,
        pause_on_throw: bool | None = None,
        on_event: Callable[[DebugEvent], object] | None = None,
        on_ended: Callable[[MppError], object] | None = None,
    ) -> DebugSession:
        callbacks = threaded_debug_callbacks(on_event, on_ended, self._runtime.listen_executor)
        attached = debuggers_of(self._context).attach(self._inner.name, kinds, pause_on_throw, callbacks)
        return DebugSession(self._runtime, self._runtime.run(attached))
