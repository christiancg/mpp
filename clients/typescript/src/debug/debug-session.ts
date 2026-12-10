import type { DebugTransport } from "../internal/debug-channel.js";
import {
    breakpointsPlaced,
    evaluated,
    nodesOf,
    scopes,
    scriptBreakpointsSet,
    source,
    stackTrace,
    variables,
} from "../internal/debug-replies.js";
import type { DebugRequestEncoder } from "../internal/debug-request-encoder.js";
import type {
    BreakpointsPlaced,
    DebugAction,
    DebugBreakpoint,
    DebugScope,
    DebugSettings,
    DebugSource,
    DebugVariable,
    EvaluateResult,
    ScriptBreakpointsSet,
    StackTrace,
    StackTraceOptions,
    VariablesOptions,
} from "./types.js";

export class DebugSession implements AsyncDisposable {
    readonly id: string;
    readonly project: string;
    readonly #transport: DebugTransport;
    readonly #encoder: DebugRequestEncoder;
    #nodes: readonly string[];

    constructor(
        transport: DebugTransport,
        encoder: DebugRequestEncoder,
        project: string,
        id: string,
        nodes: readonly string[],
    ) {
        this.#transport = transport;
        this.#encoder = encoder;
        this.project = project;
        this.id = id;
        this.#nodes = nodes;
    }

    get nodes(): readonly string[] {
        return this.#nodes;
    }

    get isActive(): boolean {
        return this.#transport.isOpen;
    }

    async configure(settings: DebugSettings): Promise<readonly string[]> {
        this.#nodes = nodesOf(await this.#transport.request(this.#encoder.configure(this.id, settings)));
        return this.#nodes;
    }

    async setBreakpoints(procedureName: string, breakpoints: readonly DebugBreakpoint[]): Promise<BreakpointsPlaced> {
        const placed = breakpointsPlaced(
            await this.#transport.request(this.#encoder.setBreakpoints(this.id, procedureName, breakpoints)),
        );
        this.#nodes = placed.nodes;
        return placed;
    }

    async setScriptBreakpoints(script: string, breakpoints: readonly DebugBreakpoint[]): Promise<ScriptBreakpointsSet> {
        const placed = scriptBreakpointsSet(
            await this.#transport.request(this.#encoder.setScriptBreakpoints(this.id, script, breakpoints)),
        );
        this.#nodes = placed.nodes;
        return placed;
    }

    async control(runId: string, action: DebugAction): Promise<void> {
        await this.#transport.request(this.#encoder.control(this.id, runId, action));
    }

    async pause(): Promise<void> {
        await this.#transport.request(this.#encoder.control(this.id, undefined, "PAUSE"));
    }

    async stackTrace(runId: string, options: StackTraceOptions = {}): Promise<StackTrace> {
        return stackTrace(await this.#transport.request(this.#encoder.stackTrace(this.id, runId, options)));
    }

    async scopes(runId: string, frameId: number): Promise<DebugScope[]> {
        return scopes(await this.#transport.request(this.#encoder.scopes(this.id, runId, frameId)));
    }

    async variables(
        runId: string,
        variablesReference: number,
        options: VariablesOptions = {},
    ): Promise<DebugVariable[]> {
        return variables(
            await this.#transport.request(this.#encoder.variables(this.id, runId, variablesReference, options)),
        );
    }

    async evaluate(runId: string, frameId: number, expression: string): Promise<EvaluateResult> {
        return evaluated(await this.#transport.request(this.#encoder.evaluate(this.id, runId, frameId, expression)));
    }

    async source(runId: string, module: string): Promise<DebugSource> {
        return source(await this.#transport.request(this.#encoder.source(this.id, runId, module)));
    }

    async detach(): Promise<void> {
        await this.#transport.detach(this.#encoder.detach(this.id));
    }

    async [Symbol.asyncDispose](): Promise<void> {
        await this.detach();
    }
}
