from __future__ import annotations

from collections.abc import Sequence
from typing import Generic, TypeVar

from mpp.aio.collection import AsyncCollection
from mpp.blocking.indexes import Indexes, Schema, Triggers
from mpp.blocking.query import Query, SyncTarget
from mpp.blocking.subscription import Subscription
from mpp.document import Document
from mpp.internal.collection_ops import CollectionOps
from mpp.internal.handler_adapter import threaded_callbacks
from mpp.internal.portal import SyncRuntime
from mpp.listen import Handler
from mpp.query.types import Filter
from mpp.query.update import Update
from mpp.results import BulkSaveResult, SaveResult

T = TypeVar("T")
R = TypeVar("R")


class Collection(Generic[T, R]):
    def __init__(self, runtime: SyncRuntime, ops: CollectionOps[T, R]) -> None:
        self._runtime = runtime
        self._ops = ops
        self._inner = AsyncCollection(ops)

    @property
    def project_name(self) -> str:
        return self._inner.project_name

    @property
    def name(self) -> str:
        return self._inner.name

    def create(self) -> None:
        self._runtime.run(self._inner.create())

    def drop(self) -> None:
        self._runtime.run(self._inner.drop())

    def save(self, value: T) -> SaveResult:
        return self._runtime.run(self._inner.save(value))

    def insert(self, value: T) -> SaveResult:
        return self._runtime.run(self._inner.insert(value))

    def save_all(self, values: Sequence[T]) -> BulkSaveResult:
        return self._runtime.run(self._inner.save_all(values))

    def insert_all(self, values: Sequence[T]) -> BulkSaveResult:
        return self._runtime.run(self._inner.insert_all(values))

    def find_by_id(self, document_id: str, *, dirty_read: bool = False) -> R | None:
        return self._runtime.run(self._inner.find_by_id(document_id, dirty_read=dirty_read))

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

    def indexes(self) -> Indexes:
        return Indexes(self._runtime, self._inner.indexes())

    def schema(self) -> Schema:
        return Schema(self._runtime, self._inner.schema())

    def triggers(self) -> Triggers:
        return Triggers(self._runtime, self._inner.triggers())

    def listen(self, handler: Handler[R], query: Query[R] | None = None) -> Subscription:
        callbacks = threaded_callbacks(handler, self._runtime.listen_executor)
        steps = () if query is None else query.steps
        return Subscription(self._runtime, self._runtime.run(self._ops.listen(callbacks, steps)))
