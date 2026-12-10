from __future__ import annotations

from collections.abc import Sequence

from mpp._internal.request_encoder import request
from mpp._internal.values_codec import Json, JsonObject
from mpp.debug_types import Breakpoint, DebugAction, DebugRunKind, VariablesFilter


def _optional(**fields: Json) -> JsonObject:
    kept: JsonObject = {}
    for name, value in fields.items():
        if value is not None:
            kept[name] = value
    return kept


def _kinds(kinds: Sequence[DebugRunKind] | None) -> list[Json] | None:
    if kinds is None:
        return None
    names: list[Json] = []
    names.extend(str(kind) for kind in kinds)
    return names


def _breakpoint(placed: Breakpoint) -> Json:
    return {
        "line": placed.line,
        **_optional(
            condition=placed.condition,
            hitCondition=placed.hit_condition,
            logMessage=placed.log_message,
        ),
    }


def _session(kind: str, session_id: str) -> JsonObject:
    return {**request(kind), "sessionId": session_id}


def _run(kind: str, session_id: str, run_id: str) -> JsonObject:
    return {**_session(kind, session_id), "runId": run_id}


def attach(project: str, kinds: Sequence[DebugRunKind] | None, pause_on_throw: bool | None) -> JsonObject:
    return {**request("DEBUG_ATTACH", project), **_optional(kinds=_kinds(kinds), pauseOnThrow=pause_on_throw)}


def configure(session_id: str, kinds: Sequence[DebugRunKind] | None, pause_on_throw: bool | None) -> JsonObject:
    return {**_session("DEBUG_CONFIGURE", session_id), **_optional(kinds=_kinds(kinds), pauseOnThrow=pause_on_throw)}


def set_breakpoints(session_id: str, procedure_name: str, breakpoints: Sequence[Breakpoint]) -> JsonObject:
    return {
        **_session("DEBUG_SET_BREAKPOINTS", session_id),
        "procedureName": procedure_name,
        "breakpoints": [_breakpoint(placed) for placed in breakpoints],
    }


def set_script_breakpoints(session_id: str, script: str, breakpoints: Sequence[Breakpoint]) -> JsonObject:
    return {
        **_session("DEBUG_SET_BREAKPOINTS", session_id),
        "script": script,
        "breakpoints": [_breakpoint(placed) for placed in breakpoints],
    }


def control(session_id: str, run_id: str | None, action: DebugAction) -> JsonObject:
    return {**_session("DEBUG_CONTROL", session_id), **_optional(runId=run_id), "action": str(action)}


def stack_trace(session_id: str, run_id: str, start_frame: int, levels: int) -> JsonObject:
    return {**_run("DEBUG_STACK_TRACE", session_id, run_id), "startFrame": start_frame, "levels": levels}


def scopes(session_id: str, run_id: str, frame_id: int) -> JsonObject:
    return {**_run("DEBUG_SCOPES", session_id, run_id), "frameId": frame_id}


def variables(
    session_id: str,
    run_id: str,
    variables_reference: int,
    variables_filter: VariablesFilter | None,
    start: int | None,
    count: int | None,
) -> JsonObject:
    kind = None if variables_filter is None else str(variables_filter)
    return {
        **_run("DEBUG_VARIABLES", session_id, run_id),
        "variablesReference": variables_reference,
        **_optional(filter=kind, start=start, count=count),
    }


def evaluate(session_id: str, run_id: str, frame_id: int, expression: str) -> JsonObject:
    return {**_run("DEBUG_EVALUATE", session_id, run_id), "frameId": frame_id, "expression": expression}


def source(session_id: str, run_id: str, module: str) -> JsonObject:
    return {**_run("DEBUG_SOURCE", session_id, run_id), "module": module}


def detach(session_id: str) -> JsonObject:
    return _session("DEBUG_DETACH", session_id)
