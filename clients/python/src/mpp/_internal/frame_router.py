from __future__ import annotations

from enum import Enum

from mpp._internal.values_codec import JsonObject

LISTEN_ENDED_CODE = "410-1"
DEBUG_SESSION_ENDED_CODE = "410-2"


class Route(Enum):
    RESPONSE = "RESPONSE"
    PUSH = "PUSH"
    SERVER_CLOSE = "SERVER_CLOSE"


def is_listen_end(frame: JsonObject) -> bool:
    return frame.get("errorCode") == LISTEN_ENDED_CODE


def is_debug_session_end(frame: JsonObject) -> bool:
    return frame.get("errorCode") == DEBUG_SESSION_ENDED_CODE


def _is_push(frame: JsonObject) -> bool:
    return frame.get("isUpdate") is True or is_listen_end(frame)


def _is_debug_push(frame: JsonObject) -> bool:
    return frame.get("isEvent") is True or is_debug_session_end(frame)


def route(frame: JsonObject, awaiting_close: bool) -> Route:
    kind = frame.get("type")
    if kind == "LISTEN" and _is_push(frame):
        return Route.PUSH
    if kind == "DEBUG_ATTACH" and _is_debug_push(frame):
        return Route.PUSH
    if kind == "CLOSE_CONNECTION" and not awaiting_close:
        return Route.SERVER_CLOSE
    return Route.RESPONSE
