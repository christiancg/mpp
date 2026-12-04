from __future__ import annotations

import dataclasses
from dataclasses import dataclass

from mpp._internal.debuggers import Debuggers
from mpp._internal.listens import Listens
from mpp._internal.request_channel import RequestChannel
from mpp._internal.request_encoder import RequestEncoder
from mpp._internal.script_request_encoder import ScriptRequestEncoder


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
