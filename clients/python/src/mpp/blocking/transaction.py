from __future__ import annotations

from collections.abc import Sequence
from types import TracebackType
from typing import Any, Generic, Self, TypeVar, overload

from mpp.aio.transaction import AsyncTransaction, AsyncTransactionCollection
from mpp.blocking.query import Query, SyncTarget
from mpp.document import Document, DocumentCodec
from mpp.internal.collection_ops import CollectionOps
from mpp.internal.portal import SyncRuntime
from mpp.internal.transaction_state import TransactionState
from mpp.query.types import Filter
from mpp.query.update import Update
from mpp.results import BulkSaveResult, SaveResult

T = TypeVar("T")
R = TypeVar("R")
M = TypeVar("M")


class TransactionCollection(Generic[T, R]):
    def __init__(self, runtime: SyncRuntime, ops: CollectionOps[T, R]) -> None:
        self._runtime = runtime
        self._ops = ops
        self._inner = AsyncTransactionCollection(ops)

    @property
    def project_name(self) -> str:
        return self._inner.project_name

    @property
    def name(self) -> str:
        return self._inner.name

    def save(self, value: T) -> SaveResult:
        return self._runtime.run(self._inner.save(value))

    def insert(self, value: T) -> SaveResult:
        return self._runtime.run(self._inner.insert(value))

    def save_all(self, values: Sequence[T]) -> BulkSaveResult:
        return self._runtime.run(self._inner.save_all(values))

    def insert_all(self, values: Sequence[T]) -> BulkSaveResult:
        return self._runtime.run(self._inner.insert_all(values))

    def find_by_id(self, document_id: str) -> R | None:
        return self._runtime.run(self._inner.find_by_id(document_id))

    def update_where(self, condition: Filter, patch: Document) -> int:
        return self._runtime.run(self._inner.update_where(condition, patch))

    def update(self, condition: Filter, changes: Update) -> int:
        return self._runtime.run(self._inner.update(condition, changes))

    def update_by_id(self, document_id: str, changes: Update) -> None:
        self._runtime.run(self._inner.update_by_id(document_id, changes))

    def delete(self, document_id: str) -> None:
        self._runtime.run(self._inner.delete(document_id))

    def delete_where(self, condition: Filter) -> int:
        return self._runtime.run(self._inner.delete_where(condition))

    def query(self) -> Query[R]:
        return Query(SyncTarget(self._runtime, self._ops))


class Transaction:
    def __init__(self, runtime: SyncRuntime, state: TransactionState) -> None:
        self._runtime = runtime
        self._state = state
        self._inner = AsyncTransaction(state)

    @property
    def id(self) -> str:
        return self._inner.id

    @property
    def is_open(self) -> bool:
        return self._inner.is_open

    @overload
    def collection(self, project: str, collection: str) -> TransactionCollection[Document, Document]: ...

    @overload
    def collection(self, project: str, collection: str, model: type[M]) -> TransactionCollection[M, M]: ...

    @overload
    def collection(
        self, project: str, collection: str, *, codec: DocumentCodec[T, R]
    ) -> TransactionCollection[T, R]: ...

    def collection(
        self,
        project: str,
        collection: str,
        model: type[Any] | None = None,
        *,
        codec: DocumentCodec[Any, Any] | None = None,
    ) -> TransactionCollection[Any, Any]:
        return TransactionCollection(self._runtime, self._state.collection_ops(project, collection, model, codec))

    def commit(self) -> None:
        self._runtime.run(self._inner.commit())

    def rollback(self) -> None:
        self._runtime.run(self._inner.rollback())

    def close(self) -> None:
        self._runtime.run(self._inner.close())

    def __enter__(self) -> Self:
        return self

    def __exit__(
        self,
        exc_type: type[BaseException] | None,
        exc: BaseException | None,
        traceback: TracebackType | None,
    ) -> None:
        self.close()
