from __future__ import annotations

import asyncio
from collections.abc import Sequence

from mpp._async.debug import AsyncDebugSession
from mpp._internal import debug_requests
from mpp._internal.connection_factory import ConnectionFactory
from mpp._internal.debug_connection import DebugConnection
from mpp._internal.handler_adapter import DebugCallbacks
from mpp._internal.response_decoder import strings, text_of
from mpp.debug_types import DebugRunKind


class Debuggers:
    def __init__(self, factory: ConnectionFactory, request_timeout: float) -> None:
        self._factory = factory
        self._request_timeout = request_timeout
        self._connections: list[DebugConnection] = []

    @property
    def open_sessions(self) -> int:
        return sum(1 for connection in self._connections if connection.is_open)

    async def attach(
        self,
        project: str,
        kinds: Sequence[DebugRunKind] | None,
        pause_on_throw: bool | None,
        callbacks: DebugCallbacks,
    ) -> AsyncDebugSession:
        request = debug_requests.attach(project, kinds, pause_on_throw)
        connection = DebugConnection(await self._factory.open(), self._request_timeout, callbacks, self._remove)
        self._connections.append(connection)
        try:
            reply = await connection.send("DEBUG_ATTACH", request)
        except BaseException:
            await connection.close()
            raise
        return AsyncDebugSession(text_of(reply.get("sessionId")) or "", strings(reply.get("nodes")), connection)

    async def close(self) -> None:
        connections, self._connections = self._connections, []
        await asyncio.gather(*(connection.close() for connection in connections))

    def _remove(self, connection: DebugConnection) -> None:
        if connection in self._connections:
            self._connections.remove(connection)
