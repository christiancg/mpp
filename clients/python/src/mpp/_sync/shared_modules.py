from __future__ import annotations

from mpp._async.shared_modules import AsyncSharedModules
from mpp._internal.portal import SyncRuntime
from mpp.shared_types import SharedModuleDefinition, SharedModuleInfo, SharedModuleSaved


class SharedModules:
    def __init__(self, runtime: SyncRuntime, inner: AsyncSharedModules) -> None:
        self._runtime = runtime
        self._inner = inner

    def save(self, definition: SharedModuleDefinition) -> SharedModuleSaved:
        return self._runtime.run(self._inner.save(definition))

    def delete(self, name: str) -> None:
        self._runtime.run(self._inner.delete(name))

    def list(self, project: str | None = None, include_source: bool = False) -> list[SharedModuleInfo]:
        return self._runtime.run(self._inner.list(project, include_source))
