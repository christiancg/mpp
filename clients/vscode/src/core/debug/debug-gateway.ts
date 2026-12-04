import type {
    BreakpointsPlaced,
    DebugAction,
    DebugBreakpoint,
    DebugEvent,
    DebugRunKind,
    DebugScope,
    DebugSettings,
    DebugSource,
    DebugVariable,
    Document,
    EvaluateResult,
    ScriptResult,
    StackTrace,
    StackTraceOptions,
    VariablesOptions,
} from "mpp-client";

export interface MppDebugConfiguration {
    readonly request: "attach" | "launch";
    readonly connection: string;
    readonly project: string;
    readonly root?: string;
    readonly kinds?: readonly DebugRunKind[];
    readonly pauseOnThrow?: boolean;
    readonly procedure?: string;
    readonly args?: Document;
}

export interface DebugListener {
    event(event: DebugEvent): void;
    ended(reason: Error | undefined): void;
}

export interface DebugGateway {
    attach(configuration: MppDebugConfiguration, listener: DebugListener): Promise<void>;
    configure(settings: DebugSettings): Promise<void>;
    setBreakpoints(procedure: string, breakpoints: readonly DebugBreakpoint[]): Promise<BreakpointsPlaced>;
    control(runId: string, action: DebugAction): Promise<void>;
    pause(): Promise<void>;
    stackTrace(runId: string, options: StackTraceOptions): Promise<StackTrace>;
    scopes(runId: string, frameId: number): Promise<readonly DebugScope[]>;
    variables(runId: string, reference: number, options: VariablesOptions): Promise<readonly DebugVariable[]>;
    evaluate(runId: string, frameId: number, expression: string): Promise<EvaluateResult>;
    source(runId: string, module: string): Promise<DebugSource>;
    call(procedure: string, args: Document): Promise<ScriptResult>;
    detach(): Promise<void>;
}
