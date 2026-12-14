from __future__ import annotations

import builtins
from collections.abc import Sequence

from mpp.aio.resources import AsyncResources
from mpp.internal.portal import SyncRuntime
from mpp.resource_types import ResourceDefinition, ResourceInfo, ResourceSaved


class Resources:
    def __init__(self, runtime: SyncRuntime, inner: AsyncResources) -> None:
        self._runtime = runtime
        self._inner = inner

    def save(self, definition: ResourceDefinition) -> ResourceSaved:
        return self._runtime.run(self._inner.save(definition))

    def delete(self, name: str) -> None:
        self._runtime.run(self._inner.delete(name))

    def list(self, names: Sequence[str] | None = None, include_values: bool = False) -> builtins.list[ResourceInfo]:
        return self._runtime.run(self._inner.list(names, include_values))
