from __future__ import annotations

from dataclasses import dataclass
from enum import StrEnum
from typing import TypeAlias


class DebugRunKind(StrEnum):
    RUN_SCRIPT = "RUN_SCRIPT"
    CALL_PROCEDURE = "CALL_PROCEDURE"
    TRIGGER = "TRIGGER"
    SCHEDULE = "SCHEDULE"
    BEFORE_TRIGGER = "BEFORE_TRIGGER"
    ENTRYPOINT = "ENTRYPOINT"
    MIDDLEWARE = "MIDDLEWARE"


class DebugAction(StrEnum):
    CONTINUE = "CONTINUE"
    STEP_OVER = "STEP_OVER"
    STEP_INTO = "STEP_INTO"
    STEP_OUT = "STEP_OUT"
    PAUSE = "PAUSE"
    RELEASE = "RELEASE"


class VariablesFilter(StrEnum):
    INDEXED = "indexed"
    NAMED = "named"


@dataclass(frozen=True, slots=True)
class Breakpoint:
    line: int
    condition: str | None = None
    hit_condition: str | None = None
    log_message: str | None = None


@dataclass(frozen=True, slots=True)
class PlacedBreakpoint:
    id: int
    line: int
    verified: bool
    message: str | None


@dataclass(frozen=True, slots=True)
class BreakpointsSet:
    procedure_name: str
    version: int
    source_hash: str | None
    breakpoints: tuple[PlacedBreakpoint, ...]
    node_ids: tuple[str, ...]


@dataclass(frozen=True, slots=True)
class ScriptBreakpointsSet:
    source_hash: str
    breakpoints: tuple[PlacedBreakpoint, ...]
    node_ids: tuple[str, ...]


@dataclass(frozen=True, slots=True)
class StackFrame:
    id: int
    name: str
    module: str
    line: int
    column: int
    source_hash: str | None


@dataclass(frozen=True, slots=True)
class StackTrace:
    frames: tuple[StackFrame, ...]
    total_frames: int


@dataclass(frozen=True, slots=True)
class DebugScope:
    name: str
    variables_reference: int
    expensive: bool


@dataclass(frozen=True, slots=True)
class DebugVariable:
    name: str
    value: str
    type: str
    variables_reference: int
    named_variables: int
    indexed_variables: int


@dataclass(frozen=True, slots=True)
class DebugEvaluation:
    value: str
    value_type: str
    variables_reference: int
    indexed_variables: int


@dataclass(frozen=True, slots=True)
class DebugSource:
    module: str
    source: str
    source_hash: str | None


@dataclass(frozen=True, slots=True)
class DebugStoppedEvent:
    session_id: str
    run_id: str
    node_id: str
    kind: str
    procedure_name: str
    reason: str
    breakpoint_ids: tuple[int, ...]
    module: str
    line: int
    column: int
    holds_locks: bool
    error_name: str | None
    error_message: str | None
    condition_error: str | None


@dataclass(frozen=True, slots=True)
class DebugContinuedEvent:
    session_id: str
    run_id: str


@dataclass(frozen=True, slots=True)
class DebugOutputEvent:
    session_id: str
    run_id: str
    category: str
    text: str


@dataclass(frozen=True, slots=True)
class DebugEndedEvent:
    session_id: str
    run_id: str
    outcome: str


@dataclass(frozen=True, slots=True)
class DebugReleasedEvent:
    session_id: str
    run_id: str
    reason: str


DebugEvent: TypeAlias = (
    DebugStoppedEvent | DebugContinuedEvent | DebugOutputEvent | DebugEndedEvent | DebugReleasedEvent
)
