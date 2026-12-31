from __future__ import annotations

import builtins

from mpp.admin_types import (
    Permissions,
    ScriptRun,
    TransactionDecision,
    TransactionInfo,
    TriggerRun,
    TriggerRunDecision,
    TriggerRunStatus,
    UserInfo,
)
from mpp.aio.admin import (
    AsyncAdmin,
    AsyncDistributedTransactions,
    AsyncScriptRuns,
    AsyncTriggerRuns,
    AsyncUsers,
)
from mpp.internal.portal import SyncRuntime
from mpp.query.types import Filter


class Users:
    def __init__(self, runtime: SyncRuntime, inner: AsyncUsers) -> None:
        self._runtime = runtime
        self._inner = inner

    def create(self, username: str, password: str, permissions: Permissions | None = None) -> None:
        self._runtime.run(self._inner.create(username, password, permissions))

    def delete(self, username: str) -> None:
        self._runtime.run(self._inner.delete(username))

    def change_permissions(self, username: str, permissions: Permissions) -> None:
        self._runtime.run(self._inner.change_permissions(username, permissions))

    def set_password(self, username: str, new_password: str) -> None:
        self._runtime.run(self._inner.set_password(username, new_password))

    def list(self, filter_: Filter | None = None) -> builtins.list[UserInfo]:
        return self._runtime.run(self._inner.list(filter_))


class DistributedTransactions:
    def __init__(self, runtime: SyncRuntime, inner: AsyncDistributedTransactions) -> None:
        self._runtime = runtime
        self._inner = inner

    def list(self) -> builtins.list[TransactionInfo]:
        return self._runtime.run(self._inner.list())

    def resolve(self, transaction_id: str, decision: TransactionDecision) -> None:
        self._runtime.run(self._inner.resolve(transaction_id, decision))


class ScriptRuns:
    def __init__(self, runtime: SyncRuntime, inner: AsyncScriptRuns) -> None:
        self._runtime = runtime
        self._inner = inner

    def list(self) -> builtins.list[ScriptRun]:
        return self._runtime.run(self._inner.list())

    def cancel(self, run_id: str) -> bool:
        return self._runtime.run(self._inner.cancel(run_id))

    def close_live_streams(self) -> int:
        return self._runtime.run(self._inner.close_live_streams())


class TriggerRuns:
    def __init__(self, runtime: SyncRuntime, inner: AsyncTriggerRuns) -> None:
        self._runtime = runtime
        self._inner = inner

    def list(self, status: TriggerRunStatus | None = None) -> builtins.list[TriggerRun]:
        return self._runtime.run(self._inner.list(status))

    def resolve(self, trigger_run_id: str, decision: TriggerRunDecision) -> bool:
        return self._runtime.run(self._inner.resolve(trigger_run_id, decision))


class Admin:
    def __init__(self, runtime: SyncRuntime, inner: AsyncAdmin) -> None:
        self._runtime = runtime
        self._inner = inner

    def users(self) -> Users:
        return Users(self._runtime, self._inner.users())

    def transactions(self) -> DistributedTransactions:
        return DistributedTransactions(self._runtime, self._inner.transactions())

    def script_runs(self) -> ScriptRuns:
        return ScriptRuns(self._runtime, self._inner.script_runs())

    def trigger_runs(self) -> TriggerRuns:
        return TriggerRuns(self._runtime, self._inner.trigger_runs())
