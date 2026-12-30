from __future__ import annotations

import builtins

from mpp.aio.static_mounts import AsyncStaticMounts
from mpp.file_types import StaticMountDefinition, StaticMountInfo, StaticMountSaved
from mpp.internal.portal import SyncRuntime


class StaticMounts:
    def __init__(self, runtime: SyncRuntime, inner: AsyncStaticMounts) -> None:
        self._runtime = runtime
        self._inner = inner

    def save(self, definition: StaticMountDefinition) -> StaticMountSaved:
        return self._runtime.run(self._inner.save(definition))

    def delete(self, name: str) -> None:
        self._runtime.run(self._inner.delete(name))

    def list(self) -> builtins.list[StaticMountInfo]:
        return self._runtime.run(self._inner.list())
