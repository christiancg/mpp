from __future__ import annotations

from mpp._async.mounts import AsyncStaticMounts
from mpp._internal.portal import SyncRuntime
from mpp.files_types import StaticMountDefinition, StaticMountInfo, StaticMountSaved


class StaticMounts:
    def __init__(self, runtime: SyncRuntime, inner: AsyncStaticMounts) -> None:
        self._runtime = runtime
        self._inner = inner

    def save(self, definition: StaticMountDefinition) -> StaticMountSaved:
        return self._runtime.run(self._inner.save(definition))

    def delete(self, name: str) -> None:
        self._runtime.run(self._inner.delete(name))

    def list(self) -> list[StaticMountInfo]:
        return self._runtime.run(self._inner.list())
