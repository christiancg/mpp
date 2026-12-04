from __future__ import annotations

import asyncio
import contextlib
from collections.abc import Awaitable, Callable

from mpp._internal.debug_descriptors import debug_event
from mpp._internal.frame_router import is_debug_session_end
from mpp._internal.handler_adapter import DebugCallbacks
from mpp._internal.response_decoder import check, raise_for
from mpp._internal.values_codec import JsonObject
from mpp._internal.wire_connection import WireConnection
from mpp.errors import DebugSessionEndedError, MppError

Task = Callable[[], Awaitable[None]]


class DebugConnection:
    def __init__(
        self,
        connection: WireConnection,
        request_timeout: float,
        callbacks: DebugCallbacks,
        on_lost: Callable[[DebugConnection], None],
    ) -> None:
        self._connection = connection
        self._request_timeout = request_timeout
        self._callbacks = callbacks
        self._on_lost = on_lost
        self._tasks: asyncio.Queue[Task | None] = asyncio.Queue()
        self._closing = False
        self._ended = False
        self._stopped = False
        self._dispatcher = asyncio.get_running_loop().create_task(self._drain(), name="mpp-debug-dispatch")
        connection.on_push(self._on_push)
        connection.on_close(self._on_close)

    @property
    def is_open(self) -> bool:
        return not self._closing and not self._ended and self._connection.is_open

    async def send(self, operation: str, request: JsonObject) -> JsonObject:
        if self._ended:
            raise DebugSessionEndedError(f"the debug session ended, so {operation} was not sent", operation=operation)
        return check(await self._connection.request(request, self._request_timeout))

    async def close(self) -> None:
        self._closing = True
        await self._connection.close_gracefully(self._request_timeout)
        self._stop_dispatching()
        self._on_lost(self)

    def _on_push(self, frame: JsonObject) -> None:
        if is_debug_session_end(frame):
            reason = raise_for(frame)
            ended = reason if isinstance(reason, DebugSessionEndedError) else DebugSessionEndedError(str(reason))
            self._dispatch(lambda: self._end(ended))
            return
        event = debug_event(frame)
        if event is not None:
            self._dispatch(lambda: self._callbacks.on_event(event))

    def _on_close(self, cause: MppError) -> None:
        if not self._closing:
            self._dispatch(lambda: self._end(cause))
        self._stop_dispatching()
        self._on_lost(self)

    async def _end(self, reason: MppError) -> None:
        if self._ended or self._closing:
            return
        self._ended = True
        with contextlib.suppress(Exception):
            await self._callbacks.on_ended(reason)
        if self._connection.is_open:
            await self.close()

    def _dispatch(self, task: Task) -> None:
        if not self._stopped:
            self._tasks.put_nowait(task)

    def _stop_dispatching(self) -> None:
        if not self._stopped:
            self._stopped = True
            self._tasks.put_nowait(None)

    async def _drain(self) -> None:
        while (task := await self._tasks.get()) is not None:
            with contextlib.suppress(Exception):
                await task()
