from __future__ import annotations

import dataclasses
from dataclasses import dataclass

from mpp.errors import MppError
from mpp.internal.debuggers import Debuggers
from mpp.internal.listens import Listens
from mpp.internal.request_channel import RequestChannel
from mpp.internal.request_encoder import RequestEncoder
from mpp.internal.script_request_encoder import ScriptRequestEncoder


@dataclass(frozen=True, slots=True)
class ClientContext:
    channel: RequestChannel
    encoder: RequestEncoder
    scripts: ScriptRequestEncoder
    listens: Listens | None
    debuggers: Debuggers | None
    username: str | None
    request_timeout: float


def with_channel(context: ClientContext, channel: RequestChannel) -> ClientContext:
    return dataclasses.replace(context, channel=channel, listens=None, debuggers=None)


def listens_of(context: ClientContext) -> Listens:
    if context.listens is None:
        raise MppError("listens are not available here")
    return context.listens


def debuggers_of(context: ClientContext) -> Debuggers:
    if context.debuggers is None:
        raise MppError("debug sessions are not available here")
    return context.debuggers
