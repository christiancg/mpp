from __future__ import annotations

from collections.abc import Callable, Mapping, Sequence
from typing import Any, TypeVar, overload

from mpp.aio.collection import AsyncCollection
from mpp.aio.debug import AsyncDebugSession
from mpp.aio.entrypoints import AsyncEntrypoints
from mpp.aio.files import AsyncProjectFiles
from mpp.aio.middlewares import AsyncMiddlewares
from mpp.aio.mounts import AsyncStaticMounts
from mpp.aio.procedures import AsyncProcedures
from mpp.aio.resources import AsyncResources
from mpp.aio.schedules import AsyncSchedules
from mpp.debug_types import DebugEvent, DebugRunKind
from mpp.document import Document, DocumentCodec
from mpp.errors import MppError
from mpp.internal.client_context import ClientContext, debuggers_of
from mpp.internal.codecs import codec_for
from mpp.internal.collection_ops import CollectionOps
from mpp.internal.descriptors import effective_quotas, script_result, trigger
from mpp.internal.handler_adapter import async_debug_callbacks
from mpp.internal.names import project_name
from mpp.internal.response_decoder import document, documents, strings
from mpp.quota_types import EffectiveQuota, ProjectQuota
from mpp.results import ScriptResult
from mpp.scripting_types import TriggerInfo

T = TypeVar("T")
R = TypeVar("R")
M = TypeVar("M")


class AsyncProject:
    def __init__(self, context: ClientContext, name: str) -> None:
        self._context = context
        self._name = project_name(name)

    @property
    def name(self) -> str:
        return self._name

    async def create(self, quotas: Mapping[ProjectQuota, int] | None = None) -> None:
        await self._context.channel.send("CREATE_PROJECT", self._context.encoder.create_project(self._name, quotas))

    async def drop(self) -> None:
        await self._context.channel.send("DROP_PROJECT", self._context.encoder.drop_project(self._name))

    async def list_collections(self) -> tuple[str, ...]:
        reply = await self._context.channel.send("LIST_COLLECTIONS", self._context.encoder.list_collections(self._name))
        return strings(reply.get("collections"))

    @overload
    def collection(self, name: str) -> AsyncCollection[Document, Document]: ...

    @overload
    def collection(self, name: str, model: type[M]) -> AsyncCollection[M, M]: ...

    @overload
    def collection(self, name: str, *, codec: DocumentCodec[T, R]) -> AsyncCollection[T, R]: ...

    def collection(
        self,
        name: str,
        model: type[Any] | None = None,
        *,
        codec: DocumentCodec[Any, Any] | None = None,
    ) -> AsyncCollection[Any, Any]:
        return AsyncCollection(CollectionOps(self._context, self._name, name, codec_for(model, codec)))

    async def stats(self) -> Document:
        reply = await self._context.channel.send("GET_PROJECT_STATS", self._context.encoder.project_stats(self._name))
        return document(reply, "stats") or {}

    async def set_owners(self, owners: Sequence[str]) -> None:
        await self._context.channel.send(
            "SET_PROJECT_OWNERS", self._context.encoder.set_project_owners(self._name, owners)
        )

    async def set_quotas(self, quotas: Mapping[ProjectQuota, int | None]) -> dict[ProjectQuota, EffectiveQuota]:
        reply = await self._context.channel.send(
            "SET_PROJECT_QUOTAS", self._context.encoder.set_project_quotas(self._name, quotas)
        )
        return effective_quotas(reply)

    async def run_script(self, script: str, args: Mapping[str, object] | None = None) -> ScriptResult:
        return script_result(
            await self._context.channel.send("RUN_SCRIPT", self._context.scripts.run_script(self._name, script, args))
        )

    def procedures(self) -> AsyncProcedures:
        return AsyncProcedures(self._context, self._name)

    def schedules(self) -> AsyncSchedules:
        return AsyncSchedules(self._context, self._name)

    def entrypoints(self) -> AsyncEntrypoints:
        return AsyncEntrypoints(self._context, self._name)

    def middlewares(self) -> AsyncMiddlewares:
        return AsyncMiddlewares(self._context, self._name)

    def files(self) -> AsyncProjectFiles:
        return AsyncProjectFiles(self._context, self._name)

    def mounts(self) -> AsyncStaticMounts:
        return AsyncStaticMounts(self._context, self._name)

    def resources(self) -> AsyncResources:
        return AsyncResources(self._context, self._name)

    async def list_triggers(self) -> list[TriggerInfo]:
        reply = await self._context.channel.send("LIST_TRIGGERS", self._context.scripts.list_triggers(self._name, None))
        return [trigger(row) for row in documents(reply, "triggers")]

    async def debug(
        self,
        *,
        kinds: Sequence[DebugRunKind] | None = None,
        pause_on_throw: bool | None = None,
        on_event: Callable[[DebugEvent], object] | None = None,
        on_ended: Callable[[MppError], object] | None = None,
    ) -> AsyncDebugSession:
        callbacks = async_debug_callbacks(on_event, on_ended)
        return await debuggers_of(self._context).attach(self._name, kinds, pause_on_throw, callbacks)
