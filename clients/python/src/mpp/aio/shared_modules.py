from __future__ import annotations

import builtins

from mpp.internal import shared_module_requests as wire
from mpp.internal.client_context import ClientContext
from mpp.internal.descriptors import shared_module
from mpp.internal.response_decoder import documents, number_of
from mpp.shared_module_types import SharedModuleDefinition, SharedModuleInfo, SharedModuleSaved


class AsyncSharedModules:
    def __init__(self, context: ClientContext) -> None:
        self._context = context

    async def save(self, definition: SharedModuleDefinition) -> SharedModuleSaved:
        reply = await self._context.channel.send("SAVE_SHARED_MODULE", wire.save_shared_module(definition))
        return SharedModuleSaved(number_of(reply.get("version")) or 0)

    async def delete(self, name: str) -> None:
        await self._context.channel.send("DELETE_SHARED_MODULE", wire.delete_shared_module(name))

    async def list(self, project: str | None = None, include_source: bool = False) -> builtins.list[SharedModuleInfo]:
        reply = await self._context.channel.send(
            "LIST_SHARED_MODULES", wire.list_shared_modules(project, include_source)
        )
        return [shared_module(row) for row in documents(reply, "sharedModules")]
