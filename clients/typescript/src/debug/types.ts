import type { MppError } from "../errors/errors.js";
import type { DebugSession } from "./debug-session.js";

export const DebugRunKind = {
    RUN_SCRIPT: "RUN_SCRIPT",
    CALL_PROCEDURE: "CALL_PROCEDURE",
    TRIGGER: "TRIGGER",
    SCHEDULE: "SCHEDULE",
    BEFORE_TRIGGER: "BEFORE_TRIGGER",
    ENTRYPOINT: "ENTRYPOINT",
    MIDDLEWARE: "MIDDLEWARE",
} as const;
export type DebugRunKind = (typeof DebugRunKind)[keyof typeof DebugRunKind];

export const DebugAction = {
    CONTINUE: "CONTINUE",
    STEP_OVER: "STEP_OVER",
    STEP_INTO: "STEP_INTO",
    STEP_OUT: "STEP_OUT",
    PAUSE: "PAUSE",
    RELEASE: "RELEASE",
} as const;
export type DebugAction = (typeof DebugAction)[keyof typeof DebugAction];

export interface DebugSettings {
    readonly kinds?: readonly DebugRunKind[];
    readonly pauseOnThrow?: boolean;
}

export interface DebugOptions extends DebugSettings {
    onEvent?(event: DebugEvent, session: DebugSession): void | Promise<void>;
    onEnded?(reason: MppError | undefined): void | Promise<void>;
}

export interface DebugBreakpoint {
    readonly line: number;
    readonly condition?: string;
    readonly hitCondition?: string;
    readonly logMessage?: string;
}

export interface PlacedBreakpoint {
    readonly id: number;
    readonly line: number;
    readonly verified: boolean;
    readonly message: string | undefined;
}

export interface BreakpointsPlaced {
    readonly procedureName: string;
    readonly version: number;
    readonly sourceHash: string | undefined;
    readonly breakpoints: readonly PlacedBreakpoint[];
    readonly nodes: readonly string[];
}

export interface ScriptBreakpointsSet {
    readonly scriptHash: string;
    readonly breakpoints: readonly PlacedBreakpoint[];
    readonly nodes: readonly string[];
}

export interface DebugFrame {
    readonly id: number;
    readonly name: string;
    readonly module: string;
    readonly line: number;
    readonly column: number;
    readonly sourceHash: string | undefined;
}

export interface StackTrace {
    readonly frames: readonly DebugFrame[];
    readonly totalFrames: number;
}

export interface StackTraceOptions {
    readonly startFrame?: number;
    readonly levels?: number;
}

export interface DebugScope {
    readonly name: string;
    readonly variablesReference: number;
    readonly expensive: boolean;
}

export interface DebugVariable {
    readonly name: string;
    readonly value: string;
    readonly type: string;
    readonly variablesReference: number;
    readonly namedVariables: number;
    readonly indexedVariables: number;
}

export interface VariablesOptions {
    readonly filter?: "indexed" | "named";
    readonly start?: number;
    readonly count?: number;
}

export interface EvaluateResult {
    readonly value: string;
    readonly valueType: string;
    readonly variablesReference: number;
    readonly indexedVariables: number;
}

export interface DebugSource {
    readonly module: string;
    readonly source: string;
    readonly sourceHash: string | undefined;
}

export interface DebugStoppedEvent {
    readonly event: "stopped";
    readonly sessionId: string;
    readonly runId: string;
    readonly node: string;
    readonly kind: string;
    readonly procedureName: string;
    readonly reason: string;
    readonly breakpointIds: readonly number[];
    readonly module: string;
    readonly line: number;
    readonly column: number;
    readonly holdsLocks: boolean;
    readonly exceptionName: string | undefined;
    readonly exceptionMessage: string | undefined;
    readonly conditionError: string | undefined;
}

export interface DebugContinuedEvent {
    readonly event: "continued";
    readonly sessionId: string;
    readonly runId: string;
}

export interface DebugOutputEvent {
    readonly event: "output";
    readonly sessionId: string;
    readonly runId: string;
    readonly category: string;
    readonly text: string;
}

export interface DebugEndedEvent {
    readonly event: "ended";
    readonly sessionId: string;
    readonly runId: string;
    readonly outcome: string;
}

export interface DebugReleasedEvent {
    readonly event: "released";
    readonly sessionId: string;
    readonly runId: string;
    readonly reason: string;
}

export type DebugEvent =
    DebugStoppedEvent | DebugContinuedEvent | DebugOutputEvent | DebugEndedEvent | DebugReleasedEvent;
