from __future__ import annotations

from collections.abc import Callable

from mpp.debug_types import (
    BreakpointsSet,
    DebugContinuedEvent,
    DebugEndedEvent,
    DebugEvaluation,
    DebugEvent,
    DebugOutputEvent,
    DebugReleasedEvent,
    DebugScope,
    DebugSource,
    DebugStoppedEvent,
    DebugVariable,
    PlacedBreakpoint,
    ScriptBreakpointsSet,
    StackFrame,
    StackTrace,
)
from mpp.internal.response_decoder import number_of, strings, text_of
from mpp.internal.values_codec import Json, JsonObject


def _whole(node: Json | None, fallback: int = 0) -> int:
    number = number_of(node)
    return fallback if number is None else int(number)


def _flag(row: JsonObject, field: str) -> bool:
    return row.get(field) is True


def _text(row: JsonObject, field: str) -> str:
    return text_of(row.get(field)) or ""


def _rows(frame: JsonObject, field: str) -> list[JsonObject]:
    node = frame.get(field)
    return [row for row in node if isinstance(row, dict)] if isinstance(node, list) else []


def _wholes(node: Json | None) -> tuple[int, ...]:
    return tuple(_whole(item) for item in node) if isinstance(node, list) else ()


def _placed(reply: JsonObject) -> tuple[PlacedBreakpoint, ...]:
    return tuple(
        PlacedBreakpoint(
            id=_whole(row.get("id")),
            line=_whole(row.get("line")),
            verified=_flag(row, "verified"),
            message=text_of(row.get("message")),
        )
        for row in _rows(reply, "breakpoints")
    )


def breakpoints_set(reply: JsonObject) -> BreakpointsSet:
    return BreakpointsSet(
        procedure_name=_text(reply, "procedureName"),
        version=_whole(reply.get("version"), -1),
        source_hash=text_of(reply.get("sourceHash")),
        breakpoints=_placed(reply),
        nodes=strings(reply.get("nodes")),
    )


def script_breakpoints_set(reply: JsonObject) -> ScriptBreakpointsSet:
    return ScriptBreakpointsSet(
        source_hash=_text(reply, "sourceHash"),
        breakpoints=_placed(reply),
        nodes=strings(reply.get("nodes")),
    )


def stack_trace(reply: JsonObject) -> StackTrace:
    frames = tuple(
        StackFrame(
            id=_whole(row.get("id")),
            name=_text(row, "name"),
            module=_text(row, "module"),
            line=_whole(row.get("line")),
            column=_whole(row.get("column")),
            source_hash=text_of(row.get("sourceHash")),
        )
        for row in _rows(reply, "frames")
    )
    return StackTrace(frames, _whole(reply.get("totalFrames"), len(frames)))


def scopes(reply: JsonObject) -> tuple[DebugScope, ...]:
    return tuple(
        DebugScope(
            name=_text(row, "name"),
            variables_reference=_whole(row.get("variablesReference")),
            expensive=_flag(row, "expensive"),
        )
        for row in _rows(reply, "scopes")
    )


def variables(reply: JsonObject) -> tuple[DebugVariable, ...]:
    return tuple(
        DebugVariable(
            name=_text(row, "name"),
            value=_text(row, "value"),
            type=_text(row, "type"),
            variables_reference=_whole(row.get("variablesReference")),
            named_variables=_whole(row.get("namedVariables")),
            indexed_variables=_whole(row.get("indexedVariables")),
        )
        for row in _rows(reply, "variables")
    )


def evaluation(reply: JsonObject) -> DebugEvaluation:
    return DebugEvaluation(
        value=_text(reply, "value"),
        value_type=_text(reply, "valueType"),
        variables_reference=_whole(reply.get("variablesReference")),
        indexed_variables=_whole(reply.get("indexedVariables")),
    )


def source(reply: JsonObject) -> DebugSource:
    return DebugSource(_text(reply, "module"), _text(reply, "source"), text_of(reply.get("sourceHash")))


def _stopped(frame: JsonObject, session_id: str, run_id: str) -> DebugEvent:
    return DebugStoppedEvent(
        session_id=session_id,
        run_id=run_id,
        node=_text(frame, "node"),
        kind=_text(frame, "kind"),
        procedure_name=_text(frame, "procedureName"),
        reason=_text(frame, "reason"),
        breakpoint_ids=_wholes(frame.get("breakpointIds")),
        module=_text(frame, "module"),
        line=_whole(frame.get("line")),
        column=_whole(frame.get("column")),
        holds_locks=_flag(frame, "holdsLocks"),
        exception_name=text_of(frame.get("exceptionName")),
        exception_message=text_of(frame.get("exceptionMessage")),
        condition_error=text_of(frame.get("conditionError")),
    )


def _continued(frame: JsonObject, session_id: str, run_id: str) -> DebugEvent:
    del frame
    return DebugContinuedEvent(session_id, run_id)


def _output(frame: JsonObject, session_id: str, run_id: str) -> DebugEvent:
    return DebugOutputEvent(session_id, run_id, _text(frame, "category"), _text(frame, "text"))


def _ended(frame: JsonObject, session_id: str, run_id: str) -> DebugEvent:
    return DebugEndedEvent(session_id, run_id, _text(frame, "outcome"))


def _released(frame: JsonObject, session_id: str, run_id: str) -> DebugEvent:
    return DebugReleasedEvent(session_id, run_id, _text(frame, "reason"))


_EVENTS: dict[str, Callable[[JsonObject, str, str], DebugEvent]] = {
    "stopped": _stopped,
    "continued": _continued,
    "output": _output,
    "ended": _ended,
    "released": _released,
}


def debug_event(frame: JsonObject) -> DebugEvent | None:
    decode = _EVENTS.get(_text(frame, "event"))
    if decode is None:
        return None
    return decode(frame, _text(frame, "sessionId"), _text(frame, "runId"))
