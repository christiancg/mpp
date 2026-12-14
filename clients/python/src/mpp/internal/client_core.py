from __future__ import annotations

from mpp.internal.client_context import ClientContext
from mpp.internal.connection_factory import ConnectionFactory, Opener
from mpp.internal.connection_pool import ConnectionPool
from mpp.internal.debuggers import Debuggers
from mpp.internal.listens import Listens
from mpp.internal.portal import SyncRuntime
from mpp.internal.request_channel import Backoff, PooledChannel
from mpp.internal.request_encoder import RequestEncoder
from mpp.internal.script_request_encoder import ScriptRequestEncoder
from mpp.internal.transaction_state import TransactionState
from mpp.internal.values_codec import EncodeOptions
from mpp.settings import ClientSettings, check_zone


class ClientCore:
    __slots__ = ("context", "debuggers", "listens", "pool", "settings")

    def __init__(self, settings: ClientSettings, backoff: Backoff, opener: Opener) -> None:
        self.settings = settings
        zone = None if settings.temporal_zone is None else check_zone(settings.temporal_zone)
        encoder = RequestEncoder(EncodeOptions(zone))
        factory = ConnectionFactory(settings, encoder, opener)
        self.pool = ConnectionPool(factory)
        self.listens = Listens(factory, encoder, settings.request_timeout)
        self.debuggers = Debuggers(factory, settings.request_timeout)
        self.context = ClientContext(
            channel=PooledChannel(self.pool, settings.retry_policy, settings.request_timeout, backoff),
            encoder=encoder,
            scripts=ScriptRequestEncoder(encoder),
            listens=self.listens,
            debuggers=self.debuggers,
            username=None if settings.credentials is None else settings.credentials.username,
            request_timeout=settings.request_timeout,
        )

    @classmethod
    async def open(cls, settings: ClientSettings, backoff: Backoff, opener: Opener) -> ClientCore:
        core = cls(settings, backoff, opener)
        try:
            lease = await core.pool.borrow()
        except BaseException:
            await core.close()
            raise
        lease.release()
        return core

    async def begin_transaction(self) -> TransactionState:
        return await TransactionState.start(await self.pool.borrow(), self.context)

    async def close(self) -> None:
        await self.debuggers.close()
        await self.listens.close()
        await self.pool.close()


def open_blocking(settings: ClientSettings, backoff: Backoff, opener: Opener) -> tuple[SyncRuntime, ClientCore]:
    runtime = SyncRuntime()
    try:
        core = runtime.run(ClientCore.open(settings, backoff, opener))
    except BaseException:
        runtime.stop(settings.shutdown_timeout)
        raise
    return runtime, core
