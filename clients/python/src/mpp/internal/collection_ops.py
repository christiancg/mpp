from __future__ import annotations

from collections.abc import Awaitable, Callable, Sequence
from typing import Generic, Protocol, TypeVar

from mpp.aio.subscription import AsyncSubscription
from mpp.document import Document, DocumentCodec
from mpp.error_codes import ErrorCode
from mpp.errors import NotFoundError
from mpp.internal.client_context import ClientContext, listens_of
from mpp.internal.handler_adapter import Callbacks
from mpp.internal.names import collection_name, document_id, project_name
from mpp.internal.response_decoder import boolean_of, documents, number_of, strings, text_of
from mpp.internal.response_decoder import document as document_at
from mpp.internal.values_codec import JsonObject
from mpp.query.types import Filter, PipelineStep
from mpp.query.update import Update
from mpp.results import AnalyzeResult, BulkSaveResult, SaveResult

T = TypeVar("T")
R = TypeVar("R")
R_co = TypeVar("R_co", covariant=True)
V = TypeVar("V")


class QueryTarget(Protocol[R_co]):
    def decode(self, document: Document) -> R_co: ...

    async def aggregate(self, steps: Sequence[PipelineStep], dirty_read: bool) -> list[Document]: ...

    async def analyze(self, steps: Sequence[PipelineStep], dirty_read: bool) -> AnalyzeResult: ...


class DocumentRows:
    __slots__ = ()

    @staticmethod
    def encode(value: Document) -> Document:
        return value

    @staticmethod
    def decode(document: Document) -> Document:
        return document


DOCUMENT_ROWS = DocumentRows()


async def empty_on(code: str, empty: V, read: Callable[[], Awaitable[V]]) -> V:
    try:
        return await read()
    except NotFoundError as error:
        if error.has_code(code):
            return empty
        raise


def _saved(reply: JsonObject) -> SaveResult:
    return SaveResult(text_of(reply.get("_id")), boolean_of(reply.get("inserted"), fallback=False))


def _updated_count(reply: JsonObject) -> int:
    updated = number_of(reply.get("updatedCount"))
    return 0 if updated is None else int(updated)


class CollectionOps(Generic[T, R]):
    def __init__(self, context: ClientContext, project: str, collection: str, codec: DocumentCodec[T, R]) -> None:
        self.context = context
        self.project = project_name(project)
        self.collection = collection_name(collection)
        self.codec = codec

    def decode(self, document: Document) -> R:
        return self.codec.decode(document)

    async def save(self, value: T) -> SaveResult:
        reply = await self.context.channel.send(
            "SAVE", self.context.encoder.save(self.project, self.collection, self._encode(value))
        )
        return _saved(reply)

    async def insert(self, value: T) -> SaveResult:
        reply = await self.context.channel.send(
            "SAVE", self.context.encoder.insert(self.project, self.collection, self._encode(value))
        )
        return _saved(reply)

    async def bulk_save(self, values: Sequence[T]) -> BulkSaveResult:
        encoded = [self._encode(value) for value in values]
        return await self._send_bulk(self.context.encoder.bulk_save(self.project, self.collection, encoded))

    async def bulk_insert(self, values: Sequence[T]) -> BulkSaveResult:
        encoded = [self._encode(value) for value in values]
        return await self._send_bulk(self.context.encoder.bulk_insert(self.project, self.collection, encoded))

    async def _send_bulk(self, frame: JsonObject) -> BulkSaveResult:
        reply = await self.context.channel.send("BULK_SAVE", frame)
        return BulkSaveResult(strings(reply.get("insertedIds")), strings(reply.get("updatedIds")))

    async def find_by_id(self, value: str, dirty_read: bool) -> R | None:
        request = self.context.encoder.find_by_id(self.project, self.collection, document_id(value), dirty_read)

        async def read() -> R | None:
            found = document_at(await self.context.channel.send("FIND_BY_ID", request), "document")
            return None if found is None else self.codec.decode(found)

        return await empty_on(ErrorCode.DOCUMENT_NOT_FOUND, None, read)

    async def update_where(self, condition: Filter, fields: Document) -> int:
        reply = await self.context.channel.send(
            "SAVE",
            self.context.encoder.update_where(
                self.project, self.collection, condition, self.context.encoder.document(fields)
            ),
        )
        return _updated_count(reply)

    async def update(self, condition: Filter, changes: Update) -> int:
        reply = await self.context.channel.send(
            "SAVE", self.context.encoder.update(self.project, self.collection, condition, changes)
        )
        return _updated_count(reply)

    async def update_by_id(self, value: str, changes: Update) -> None:
        await self.context.channel.send(
            "SAVE", self.context.encoder.update_by_id(self.project, self.collection, document_id(value), changes)
        )

    async def delete(self, value: str) -> None:
        await self.context.channel.send(
            "DELETE", self.context.encoder.delete(self.project, self.collection, document_id(value))
        )

    async def delete_where(self, condition: Filter) -> int:
        reply = await self.context.channel.send(
            "DELETE", self.context.encoder.delete_where(self.project, self.collection, condition)
        )
        deleted = number_of(reply.get("deletedCount"))
        return 0 if deleted is None else int(deleted)

    async def aggregate(self, steps: Sequence[PipelineStep], dirty_read: bool) -> list[Document]:
        request = self.context.encoder.aggregate(self.project, self.collection, steps, dirty_read, analyze=False)

        async def read() -> list[Document]:
            return documents(await self.context.channel.send("AGGREGATE", request), "results")

        return await empty_on(ErrorCode.NO_RESULTS, [], read)

    async def analyze(self, steps: Sequence[PipelineStep], dirty_read: bool) -> AnalyzeResult:
        reply = await self.context.channel.send(
            "AGGREGATE",
            self.context.encoder.aggregate(self.project, self.collection, steps, dirty_read, analyze=True),
        )
        return AnalyzeResult(tuple(documents(reply, "results")), document_at(reply, "analyzeResult") or {})

    async def listen(self, callbacks: Callbacks, steps: Sequence[PipelineStep]) -> AsyncSubscription:
        return await listens_of(self.context).listen(self.project, self.collection, steps, self.decode, callbacks)

    def _encode(self, value: T) -> JsonObject:
        encoded = self.context.encoder.document(self.codec.encode(value))
        identifier = encoded.get("_id")
        if identifier is not None:
            document_id(identifier)
        return encoded
