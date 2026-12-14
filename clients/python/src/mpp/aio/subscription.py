from __future__ import annotations

from types import TracebackType
from typing import Self

from mpp.internal.subscription_state import SubscriptionState


class AsyncSubscription:
    def __init__(self, state: SubscriptionState) -> None:
        self._state = state

    @property
    def listen_id(self) -> str:
        return self._state.listen_id

    @property
    def is_active(self) -> bool:
        return not self._state.closed and self._state.channel.is_open

    async def close(self) -> None:
        if self._state.closed:
            return
        self._state.closed = True
        if self._state.channel.is_open:
            await self._state.channel.stop(self._state.listen_id)

    async def __aenter__(self) -> Self:
        return self

    async def __aexit__(
        self,
        exc_type: type[BaseException] | None,
        exc: BaseException | None,
        traceback: TracebackType | None,
    ) -> None:
        await self.close()
