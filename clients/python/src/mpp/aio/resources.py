from __future__ import annotations

import builtins
from collections.abc import Sequence

from mpp.internal import resource_requests as wire
from mpp.internal.client_context import ClientContext
from mpp.internal.descriptors import resource
from mpp.internal.response_decoder import documents, number_of
from mpp.resource_types import ResourceDefinition, ResourceInfo, ResourceSaved


class AsyncResources:
    def __init__(self, context: ClientContext, project: str) -> None:
        self._context = context
        self._project = project

    async def save(self, definition: ResourceDefinition) -> ResourceSaved:
        reply = await self._context.channel.send(
            "SAVE_RESOURCE", wire.save_resource(self._project, definition, self._context.encoder)
        )
        return ResourceSaved(number_of(reply.get("version")) or 0)

    async def delete(self, name: str) -> None:
        await self._context.channel.send("DELETE_RESOURCE", wire.delete_resource(self._project, name))

    async def list(
        self, names: Sequence[str] | None = None, include_values: bool = False
    ) -> builtins.list[ResourceInfo]:
        reply = await self._context.channel.send(
            "LIST_RESOURCES", wire.list_resources(self._project, names, include_values)
        )
        return [resource(row) for row in documents(reply, "resources")]
