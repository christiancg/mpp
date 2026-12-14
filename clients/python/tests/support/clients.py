from __future__ import annotations

from mpp import AsyncMppClient, ClientSettings, MppClient
from mpp.internal.client_core import ClientCore, open_blocking
from mpp.internal.connection_factory import open_streams
from tests.conftest import no_backoff


async def open_core(settings: ClientSettings) -> ClientCore:
    return await ClientCore.open(settings, no_backoff, open_streams)


async def connect_async(settings: ClientSettings) -> AsyncMppClient:
    return AsyncMppClient(await open_core(settings))


def connect_blocking(settings: ClientSettings) -> MppClient:
    return MppClient(*open_blocking(settings, no_backoff, open_streams))
