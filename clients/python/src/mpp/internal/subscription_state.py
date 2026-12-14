from __future__ import annotations

from typing import Protocol


class SubscriptionChannel(Protocol):
    @property
    def is_open(self) -> bool: ...

    async def stop(self, listen_id: str) -> None: ...


class SubscriptionState:
    __slots__ = ("channel", "closed", "listen_id")

    def __init__(self, listen_id: str, channel: SubscriptionChannel) -> None:
        self.listen_id = listen_id
        self.channel = channel
        self.closed = False
