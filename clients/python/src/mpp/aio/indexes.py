from __future__ import annotations

from mpp.internal.client_context import ClientContext
from mpp.internal.response_decoder import number_of, strings
from mpp.internal.values_codec import JsonObject
from mpp.results import ReindexResult


def _result(reply: JsonObject) -> ReindexResult:
    return ReindexResult(
        strings(reply.get("rebuiltFields")),
        number_of(reply.get("primaryKeyEntryCount")),
        number_of(reply.get("unversionedEntryCount")),
    )


class AsyncIndexes:
    def __init__(self, context: ClientContext, project: str, collection: str) -> None:
        self._context = context
        self._project = project
        self._collection = collection

    async def create(self, field: str, *more_fields: str) -> None:
        await self._context.channel.send(
            "CREATE_INDEX",
            self._context.encoder.create_index(self._project, self._collection, (field, *more_fields)),
        )

    async def create_compound(self, field: str, *more_fields: str) -> None:
        await self.create(",".join((field, *more_fields)))

    async def create_unique(self, field: str, *more_fields: str) -> None:
        index_name = ",".join((field, *more_fields))
        await self._context.channel.send(
            "CREATE_INDEX", self._context.encoder.create_unique_index(self._project, self._collection, index_name)
        )

    async def create_text(self, field: str) -> None:
        await self._context.channel.send(
            "CREATE_INDEX", self._context.encoder.create_text_index(self._project, self._collection, field)
        )

    async def drop(self, field: str) -> None:
        await self._context.channel.send(
            "DROP_INDEX", self._context.encoder.drop_index(self._project, self._collection, field)
        )

    async def drop_text(self, field: str) -> None:
        await self._context.channel.send(
            "DROP_INDEX", self._context.encoder.drop_text_index(self._project, self._collection, field)
        )

    async def reindex(self, *fields: str) -> ReindexResult:
        return _result(
            await self._context.channel.send(
                "REINDEX", self._context.encoder.reindex(self._project, self._collection, fields)
            )
        )

    async def reindex_primary_key(self) -> ReindexResult:
        return _result(
            await self._context.channel.send(
                "REINDEX", self._context.encoder.reindex_primary_key(self._project, self._collection)
            )
        )
