export interface DapRequest {
    readonly seq: number;
    readonly type: "request";
    readonly command: string;
    readonly arguments?: unknown;
}

export interface DapResponse {
    readonly seq: number;
    readonly type: "response";
    readonly request_seq: number;
    readonly success: boolean;
    readonly command: string;
    readonly message?: string;
    readonly body?: unknown;
}

export interface DapEvent {
    readonly seq: number;
    readonly type: "event";
    readonly event: string;
    readonly body?: unknown;
}

export type DapMessage = DapRequest | DapResponse | DapEvent;

export interface ExceptionBreakpointsFilter {
    readonly filter: string;
    readonly label: string;
    readonly default?: boolean;
}

export interface Capabilities {
    readonly supportsConfigurationDoneRequest: boolean;
    readonly supportsConditionalBreakpoints: boolean;
    readonly supportsHitConditionalBreakpoints: boolean;
    readonly supportsLogPoints: boolean;
    readonly supportsEvaluateForHovers: boolean;
    readonly exceptionBreakpointFilters: readonly ExceptionBreakpointsFilter[];
}

export interface InitializeArguments {
    readonly linesStartAt1?: boolean;
    readonly columnsStartAt1?: boolean;
}

export interface Source {
    readonly name?: string;
    readonly path?: string;
    readonly sourceReference?: number;
    readonly presentationHint?: "normal" | "emphasize" | "deemphasize";
}

export interface SourceBreakpoint {
    readonly line: number;
    readonly column?: number;
    readonly condition?: string;
    readonly hitCondition?: string;
    readonly logMessage?: string;
}

export interface Breakpoint {
    readonly id?: number;
    readonly verified: boolean;
    readonly message?: string;
    readonly line?: number;
    readonly source?: Source;
}

export interface SetBreakpointsArguments {
    readonly source: Source;
    readonly breakpoints?: readonly SourceBreakpoint[];
}

export interface SetExceptionBreakpointsArguments {
    readonly filters: readonly string[];
}

export interface Thread {
    readonly id: number;
    readonly name: string;
}

export interface ThreadArguments {
    readonly threadId: number;
}

export interface StackTraceArguments extends ThreadArguments {
    readonly startFrame?: number;
    readonly levels?: number;
}

export interface StackFrame {
    readonly id: number;
    readonly name: string;
    readonly source?: Source;
    readonly line: number;
    readonly column: number;
    readonly presentationHint?: "normal" | "label" | "subtle";
}

export interface ScopesArguments {
    readonly frameId: number;
}

export interface Scope {
    readonly name: string;
    readonly variablesReference: number;
    readonly expensive: boolean;
}

export interface VariablesArguments {
    readonly variablesReference: number;
    readonly filter?: "indexed" | "named";
    readonly start?: number;
    readonly count?: number;
}

export interface Variable {
    readonly name: string;
    readonly value: string;
    readonly type?: string;
    readonly variablesReference: number;
    readonly namedVariables?: number;
    readonly indexedVariables?: number;
}

export interface EvaluateArguments {
    readonly expression: string;
    readonly frameId?: number;
    readonly context?: string;
}

export interface SourceArguments {
    readonly source?: Source;
    readonly sourceReference: number;
}

export interface StoppedEventBody {
    readonly reason: string;
    readonly threadId: number;
    readonly description?: string;
    readonly text?: string;
    readonly allThreadsStopped: boolean;
    readonly hitBreakpointIds?: readonly number[];
}

export interface OutputEventBody {
    readonly category: "console" | "stdout" | "stderr" | "important";
    readonly output: string;
}
