import type {
    BreakpointsPlaced,
    DebugAction,
    DebugBreakpoint,
    DebugEvent,
    DebugScope,
    DebugSettings,
    DebugSource,
    DebugStoppedEvent,
    DebugVariable,
    Document,
    EvaluateResult,
    ScriptBreakpointsSet,
    ScriptResult,
    StackTrace,
    StackTraceOptions,
    VariablesOptions,
} from "mpp-client";
import { MppDebugAdapterCore } from "../../../src/core/debug/debug-adapter-core.js";
import type { DapMessage, DapResponse } from "../../../src/core/debug/dap-protocol.js";
import type { DebugGateway, DebugListener, MppDebugConfiguration } from "../../../src/core/debug/debug-gateway.js";
import { LaunchOutcomes } from "../../../src/core/debug/launch-outcomes.js";

export const RUN = "3c9e2a41-58b7-4f0d-9a62-1e7d4b8c0f35";

export function stopped(overrides: Partial<DebugStoppedEvent> = {}): DebugStoppedEvent {
    return {
        event: "stopped",
        sessionId: "s",
        runId: RUN,
        node: "local",
        kind: "CALL_PROCEDURE",
        procedureName: "quote",
        reason: "breakpoint",
        breakpointIds: [1],
        module: "procedures/quote",
        line: 4,
        column: 1,
        holdsLocks: false,
        exceptionName: undefined,
        exceptionMessage: undefined,
        conditionError: undefined,
        ...overrides,
    };
}

export class FakeGateway implements DebugGateway {
    readonly calls: string[] = [];
    listener: DebugListener | undefined;
    configuration: MppDebugConfiguration | undefined;
    settings: DebugSettings | undefined;
    breakpoints: readonly DebugBreakpoint[] = [];
    placed: (procedure: string, breakpoints: readonly DebugBreakpoint[]) => BreakpointsPlaced = (procedure, sent) => ({
        procedureName: procedure,
        version: 1,
        sourceHash: undefined,
        breakpoints: sent.map((breakpoint, index) => ({
            id: index + 1,
            line: breakpoint.line,
            verified: true,
            message: undefined,
        })),
        nodes: ["local"],
    });
    trace: StackTrace = {
        frames: [{ id: 0, name: "main", module: "procedures/quote", line: 4, column: 1, sourceHash: "h" }],
        totalFrames: 1,
    };
    scopeList: DebugScope[] = [{ name: "Local", variablesReference: 7, expensive: false }];
    variableList: DebugVariable[] = [
        { name: "start", value: "5", type: "number", variablesReference: 0, namedVariables: 0, indexedVariables: 0 },
        {
            name: "lines",
            value: "Array(2)",
            type: "Array",
            variablesReference: 9,
            namedVariables: 0,
            indexedVariables: 2,
        },
    ];
    evaluation: EvaluateResult | Error = {
        value: "50",
        valueType: "number",
        variablesReference: 0,
        indexedVariables: 0,
    };
    sourceText = "export function double(x) {}\n";
    result: ScriptResult | Error = { value: 11, logs: [], logsTruncated: false, runId: RUN };
    attachFailure: Error | undefined;

    attach(configuration: MppDebugConfiguration, listener: DebugListener): Promise<void> {
        this.calls.push("attach");
        if (this.attachFailure !== undefined) {
            return Promise.reject(this.attachFailure);
        }
        this.configuration = configuration;
        this.listener = listener;
        return Promise.resolve();
    }

    configure(settings: DebugSettings): Promise<void> {
        this.calls.push("configure");
        this.settings = settings;
        return Promise.resolve();
    }

    setBreakpoints(procedure: string, breakpoints: readonly DebugBreakpoint[]): Promise<BreakpointsPlaced> {
        this.calls.push(`setBreakpoints:${procedure}`);
        this.breakpoints = breakpoints;
        return Promise.resolve(this.placed(procedure, breakpoints));
    }

    scripts: string[] = [];
    scriptPlaced: (script: string, breakpoints: readonly DebugBreakpoint[]) => ScriptBreakpointsSet = (_, sent) => ({
        scriptHash: "hash",
        breakpoints: sent.map((breakpoint, index) => ({
            id: index + 10,
            line: breakpoint.line,
            verified: true,
            message: undefined,
        })),
        nodes: ["local"],
    });

    setScriptBreakpoints(script: string, breakpoints: readonly DebugBreakpoint[]): Promise<ScriptBreakpointsSet> {
        this.calls.push(`setScriptBreakpoints:${breakpoints.length}`);
        this.scripts.push(script);
        this.breakpoints = breakpoints;
        return Promise.resolve(this.scriptPlaced(script, breakpoints));
    }

    control(runId: string, action: DebugAction): Promise<void> {
        this.calls.push(`control:${action}:${runId}`);
        return Promise.resolve();
    }

    pause(): Promise<void> {
        this.calls.push("pause");
        return Promise.resolve();
    }

    stackTrace(runId: string, options: StackTraceOptions): Promise<StackTrace> {
        this.calls.push(`stackTrace:${runId}:${options.startFrame ?? -1}:${options.levels ?? -1}`);
        return Promise.resolve(this.trace);
    }

    scopes(runId: string, frameId: number): Promise<readonly DebugScope[]> {
        this.calls.push(`scopes:${runId}:${frameId}`);
        return Promise.resolve(this.scopeList);
    }

    variables(runId: string, reference: number, options: VariablesOptions): Promise<readonly DebugVariable[]> {
        this.calls.push(`variables:${runId}:${reference}:${JSON.stringify(options)}`);
        return Promise.resolve(this.variableList);
    }

    evaluate(runId: string, frameId: number, expression: string): Promise<EvaluateResult> {
        this.calls.push(`evaluate:${runId}:${frameId}:${expression}`);
        return this.evaluation instanceof Error ? Promise.reject(this.evaluation) : Promise.resolve(this.evaluation);
    }

    source(runId: string, module: string): Promise<DebugSource> {
        this.calls.push(`source:${runId}:${module}`);
        return Promise.resolve({ module, source: this.sourceText, sourceHash: undefined });
    }

    call(procedure: string, args: Document): Promise<ScriptResult> {
        this.calls.push(`call:${procedure}:${JSON.stringify(args)}`);
        return this.result instanceof Error ? Promise.reject(this.result) : Promise.resolve(this.result);
    }

    scriptResult: ScriptResult | Error = { value: 1, logs: [], logsTruncated: false, runId: RUN };

    runScript(source: string, args: Document | undefined): Promise<ScriptResult> {
        this.calls.push(`runScript:${JSON.stringify(args ?? null)}`);
        this.scripts.push(source);
        return this.scriptResult instanceof Error
            ? Promise.reject(this.scriptResult)
            : Promise.resolve(this.scriptResult);
    }

    detachFailure: Error | undefined;

    detach(): Promise<void> {
        this.calls.push("detach");
        if (this.detachFailure !== undefined) {
            return Promise.reject(this.detachFailure);
        }
        this.listener?.ended(undefined);
        return Promise.resolve();
    }

    push(event: DebugEvent): void {
        this.listener?.event(event);
    }
}

export class AdapterHarness {
    readonly gateway = new FakeGateway();
    readonly sent: DapMessage[] = [];
    readonly outcomes = new LaunchOutcomes();
    readonly core = new MppDebugAdapterCore(
        this.gateway,
        (message) => {
            this.sent.push(message);
        },
        0,
        this.outcomes,
    );
    #seq = 1;

    async request(command: string, args?: unknown): Promise<DapResponse> {
        const seq = this.#seq++;
        await this.core.handle({ seq, type: "request", command, ...(args === undefined ? {} : { arguments: args }) });
        const response = this.sent.find(
            (message): message is DapResponse => message.type === "response" && message.request_seq === seq,
        );
        if (response === undefined) {
            throw new Error(`no response to ${command}`);
        }
        return response;
    }

    async body<B>(command: string, args?: unknown): Promise<B> {
        const response = await this.request(command, args);
        if (!response.success) {
            throw new Error(`${command} failed: ${response.message ?? ""}`);
        }
        return response.body as B;
    }

    events(name?: string): { event: string; body?: unknown }[] {
        return this.sent
            .filter((message) => message.type === "event")
            .filter((message) => name === undefined || message.event === name)
            .map((message) => ({
                event: message.event,
                ...(message.body === undefined ? {} : { body: message.body }),
            }));
    }
}
