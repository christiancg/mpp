from __future__ import annotations

import inspect
from collections.abc import Callable
from typing import Any

from mpp import (
    Admin,
    AsyncAdmin,
    AsyncDebugSession,
    AsyncProject,
    AsyncSharedModules,
    DebugSession,
    Project,
    SharedModules,
)
from mpp.internal.portal import SyncRuntime
from mpp.internal.values_codec import JsonObject
from tests.support.recording_channel import RecordingChannel, RecordingDebugChannel, recording_context


class Recorder:
    def __init__(self, runtime: SyncRuntime | None = None) -> None:
        self.channel = RecordingChannel()
        self.context = recording_context(self.channel)
        self.encoder = self.context.encoder
        self.scripts = self.context.scripts
        self._runtime = runtime
        shop = AsyncProject(self.context, "shop")
        admin = AsyncAdmin(self.context)
        self.shop: Any = shop if runtime is None else Project(runtime, self.context, "shop")
        self.admin: Any = admin if runtime is None else Admin(runtime, admin)
        shared = AsyncSharedModules(self.context)
        self.shared_modules: Any = shared if runtime is None else SharedModules(runtime, shared)
        self.orders: Any = self.shop.collection("orders")

    def debug_session(self, session_id: str) -> Any:
        session = AsyncDebugSession(session_id, (), RecordingDebugChannel(self.channel))
        return session if self._runtime is None else DebugSession(self._runtime, session)

    def raw(self, request: JsonObject) -> Any:
        sending = self.channel.send("SERVER_INFO", request)
        return sending if self._runtime is None else self._runtime.run(sending)


FixtureCall = Callable[[Recorder], object]


async def record_async(call: FixtureCall) -> Recorder:
    recorder = Recorder()
    result = call(recorder)
    if inspect.isawaitable(result):
        await result
    return recorder


def record_sync(call: FixtureCall, runtime: SyncRuntime) -> Recorder:
    recorder = Recorder(runtime)
    result = call(recorder)
    if inspect.isawaitable(result):
        raise AssertionError("a sync facade returned an awaitable")
    return recorder
