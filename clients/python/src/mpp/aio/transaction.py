from __future__ import annotations

from collections.abc import Sequence
from types import TracebackType
from typing import Any, Generic, Self, TypeVar, overload

from mpp.aio.query import AsyncQuery
from mpp.document import Document, DocumentCodec
from mpp.internal.collection_ops import CollectionOps
from mpp.internal.transaction_state import TransactionState
from mpp.query.types import Filter
from mpp.query.update import Update
from mpp.results import BulkSaveResult, SaveResult

T = TypeVar("T")
R = TypeVar("R")
M = TypeVar("M")


class AsyncTransactionCollection(Generic[T, R]):
    def __init__(self, ops: CollectionOps[T, R]) -> None:
        self._ops = ops

    @property
    def project_name(self) -> str:
        return self._ops.project

    @property
    def name(self) -> str:
        return self._ops.collection

    async def save(self, value: T) -> SaveResult:
        return await self._ops.save(value)

    async def insert(self, value: T) -> SaveResult:
        return await self._ops.insert(value)

    async def save_all(self, values: Sequence[T]) -> BulkSaveResult:
        return await self._ops.save_all(values)

    async def insert_all(self, values: Sequence[T]) -> BulkSaveResult:
        return await self._ops.insert_all(values)

    async def find_by_id(self, document_id: str) -> R | None:
        return await self._ops.find_by_id(document_id, dirty_read=False)

    async def update_where(self, condition: Filter, patch: Document) -> int:
        return await self._ops.update_where(condition, patch)

    async def update(self, condition: Filter, changes: Update) -> int:
        return await self._ops.update(condition, changes)

    async def update_by_id(self, document_id: str, changes: Update) -> None:
        await self._ops.update_by_id(document_id, changes)

    async def delete(self, document_id: str) -> None:
        await self._ops.delete(document_id)

    async def delete_where(self, condition: Filter) -> int:
        return await self._ops.delete_where(condition)

    def query(self) -> AsyncQuery[R]:
        return AsyncQuery(self._ops)


class AsyncTransaction:
    def __init__(self, state: TransactionState) -> None:
        self._state = state

    @property
    def id(self) -> str:
        return self._state.transaction_id

    @property
    def is_open(self) -> bool:
        return not self._state.finished

    @overload
    def collection(self, project: str, collection: str) -> AsyncTransactionCollection[Document, Document]: ...

    @overload
    def collection(self, project: str, collection: str, model: type[M]) -> AsyncTransactionCollection[M, M]: ...

    @overload
    def collection(
        self, project: str, collection: str, *, codec: DocumentCodec[T, R]
    ) -> AsyncTransactionCollection[T, R]: ...

    def collection(
        self,
        project: str,
        collection: str,
        model: type[Any] | None = None,
        *,
        codec: DocumentCodec[Any, Any] | None = None,
    ) -> AsyncTransactionCollection[Any, Any]:
        return AsyncTransactionCollection(self._state.collection_ops(project, collection, model, codec))

    async def commit(self) -> None:
        await self._state.end("COMMIT_TRANSACTION")

    async def rollback(self) -> None:
        await self._state.end("ROLLBACK_TRANSACTION")

    async def close(self) -> None:
        if self.is_open:
            await self.rollback()

    async def __aenter__(self) -> Self:
        return self

    async def __aexit__(
        self,
        exc_type: type[BaseException] | None,
        exc: BaseException | None,
        traceback: TracebackType | None,
    ) -> None:
        await self.close()
