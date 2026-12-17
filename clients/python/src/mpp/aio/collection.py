from __future__ import annotations

from collections.abc import Sequence
from typing import Generic, TypeVar

from mpp.aio.indexes import AsyncIndexes
from mpp.aio.query import AsyncQuery
from mpp.aio.schema import AsyncSchema
from mpp.aio.subscription import AsyncSubscription
from mpp.aio.triggers import AsyncTriggers
from mpp.document import Document
from mpp.internal.collection_ops import CollectionOps
from mpp.internal.handler_adapter import async_callbacks
from mpp.listen import Handler
from mpp.query.types import Filter
from mpp.query.update import Update
from mpp.results import BulkSaveResult, SaveResult

T = TypeVar("T")
R = TypeVar("R")


class AsyncCollection(Generic[T, R]):
    def __init__(self, ops: CollectionOps[T, R]) -> None:
        self._ops = ops

    @property
    def project_name(self) -> str:
        return self._ops.project

    @property
    def name(self) -> str:
        return self._ops.collection

    async def create(self) -> None:
        context = self._ops.context
        await context.channel.send(
            "CREATE_COLLECTION", context.encoder.create_collection(self._ops.project, self._ops.collection)
        )

    async def drop(self) -> None:
        context = self._ops.context
        await context.channel.send(
            "DROP_COLLECTION", context.encoder.drop_collection(self._ops.project, self._ops.collection)
        )

    async def save(self, value: T) -> SaveResult:
        return await self._ops.save(value)

    async def insert(self, value: T) -> SaveResult:
        return await self._ops.insert(value)

    async def save_all(self, values: Sequence[T]) -> BulkSaveResult:
        return await self._ops.save_all(values)

    async def insert_all(self, values: Sequence[T]) -> BulkSaveResult:
        return await self._ops.insert_all(values)

    async def find_by_id(self, document_id: str, *, dirty_read: bool = False) -> R | None:
        return await self._ops.find_by_id(document_id, dirty_read)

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

    def indexes(self) -> AsyncIndexes:
        return AsyncIndexes(self._ops.context, self._ops.project, self._ops.collection)

    def schema(self) -> AsyncSchema:
        return AsyncSchema(self._ops.context, self._ops.project, self._ops.collection)

    def triggers(self) -> AsyncTriggers:
        return AsyncTriggers(self._ops.context, self._ops.project, self._ops.collection)

    async def listen(self, handler: Handler[R], query: AsyncQuery[R] | None = None) -> AsyncSubscription:
        return await self._ops.listen(async_callbacks(handler), () if query is None else query.steps)
