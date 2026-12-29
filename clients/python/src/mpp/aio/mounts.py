from __future__ import annotations

import builtins

from mpp.files_types import StaticMountDefinition, StaticMountInfo, StaticMountSaved
from mpp.internal import file_requests as wire
from mpp.internal.client_context import ClientContext
from mpp.internal.descriptors import static_mount
from mpp.internal.response_decoder import documents, number_of


class AsyncStaticMounts:
    def __init__(self, context: ClientContext, project: str) -> None:
        self._context = context
        self._project = project

    async def save(self, definition: StaticMountDefinition) -> StaticMountSaved:
        reply = await self._context.channel.send("SAVE_STATIC_MOUNT", wire.save_static_mount(self._project, definition))
        return StaticMountSaved(number_of(reply.get("version")) or 0)

    async def delete(self, name: str) -> None:
        await self._context.channel.send("DELETE_STATIC_MOUNT", wire.delete_static_mount(self._project, name))

    async def list(self) -> builtins.list[StaticMountInfo]:
        reply = await self._context.channel.send("LIST_STATIC_MOUNTS", wire.list_static_mounts(self._project))
        return [static_mount(row) for row in documents(reply, "staticMounts")]
