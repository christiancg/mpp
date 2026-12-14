from __future__ import annotations

import asyncio
from typing import Any

from mpp.document import DocumentCodec
from mpp.errors import ConnectionLostError, MppError, UnknownOutcomeError
from mpp.internal.client_context import ClientContext, with_channel
from mpp.internal.codecs import codec_for
from mpp.internal.collection_ops import CollectionOps
from mpp.internal.connection_pool import Lease
from mpp.internal.request_channel import PinnedChannel
from mpp.internal.response_decoder import text_of


class TransactionState:
    __slots__ = ("context", "finished", "lease", "transaction_id")

    def __init__(self, transaction_id: str, lease: Lease, context: ClientContext) -> None:
        self.transaction_id = transaction_id
        self.lease = lease
        self.context = context
        self.finished = False

    @classmethod
    async def start(cls, lease: Lease, parent: ClientContext) -> TransactionState:
        context = with_channel(parent, PinnedChannel(lease.connection, parent.request_timeout))
        try:
            reply = await context.channel.send("START_TRANSACTION", context.encoder.start_transaction())
        except BaseException as error:
            if isinstance(error, ConnectionLostError | asyncio.CancelledError):
                lease.discard()
            lease.release()
            raise
        return cls(text_of(reply.get("transactionId")) or "", lease, context)

    def collection_ops(
        self, project: str, collection: str, model: type[Any] | None, codec: DocumentCodec[Any, Any] | None
    ) -> CollectionOps[Any, Any]:
        self.require_open()
        return CollectionOps(self.context, project, collection, codec_for(model, codec))

    async def end(self, operation: str) -> None:
        self.require_open()
        self.finished = True
        encoder = self.context.encoder
        request = encoder.commit_transaction() if operation == "COMMIT_TRANSACTION" else encoder.rollback_transaction()
        try:
            await self.context.channel.send(operation, request)
        except BaseException as error:
            if isinstance(error, UnknownOutcomeError | ConnectionLostError | asyncio.CancelledError):
                self.lease.discard()
            raise
        finally:
            self.lease.release()

    def require_open(self) -> None:
        if self.finished:
            raise MppError("the transaction is already committed or rolled back")
