import type {
    BreakpointsPlaced,
    DebugAction,
    DebugBreakpoint,
    DebugScope,
    DebugSession,
    DebugSettings,
    DebugSource,
    DebugVariable,
    Document,
    EvaluateResult,
    MppClient,
    Project,
    ScriptBreakpointsSet,
    ScriptResult,
    StackTrace,
    StackTraceOptions,
    VariablesOptions,
} from "mpp-client";
import { fromPlain } from "../codecs.js";
import type { DebugGateway, DebugListener, MppDebugConfiguration } from "./debug-gateway.js";

export const UNBOUNDED_TIMEOUT_MS = 2 ** 31 - 1;

export type ClientOpener = (connection: string, requestTimeoutMs?: number) => Promise<MppClient>;

export class ClientDebugGateway implements DebugGateway {
    readonly #open: ClientOpener;
    #client: MppClient | undefined;
    #session: DebugSession | undefined;
    #configuration: MppDebugConfiguration | undefined;

    constructor(open: ClientOpener) {
        this.#open = open;
    }

    async attach(configuration: MppDebugConfiguration, listener: DebugListener): Promise<void> {
        const client = await this.#open(configuration.connection);
        try {
            this.#session = await client.project(configuration.project).debug({
                ...(configuration.kinds === undefined ? {} : { kinds: configuration.kinds }),
                ...(configuration.pauseOnThrow === undefined ? {} : { pauseOnThrow: configuration.pauseOnThrow }),
                onEvent: (event) => {
                    listener.event(event);
                },
                onEnded: (reason) => {
                    listener.ended(reason);
                },
            });
        } catch (failure) {
            await client.close();
            throw failure;
        }
        this.#client = client;
        this.#configuration = configuration;
    }

    async configure(settings: DebugSettings): Promise<void> {
        await this.#with((session) => session.configure(settings));
    }

    setBreakpoints(procedure: string, breakpoints: readonly DebugBreakpoint[]): Promise<BreakpointsPlaced> {
        return this.#with((session) => session.setBreakpoints(procedure, breakpoints));
    }

    setScriptBreakpoints(script: string, breakpoints: readonly DebugBreakpoint[]): Promise<ScriptBreakpointsSet> {
        return this.#with((session) => session.setScriptBreakpoints(script, breakpoints));
    }

    control(runId: string, action: DebugAction): Promise<void> {
        return this.#with((session) => session.control(runId, action));
    }

    pause(): Promise<void> {
        return this.#with((session) => session.pause());
    }

    stackTrace(runId: string, options: StackTraceOptions): Promise<StackTrace> {
        return this.#with((session) => session.stackTrace(runId, options));
    }

    scopes(runId: string, frameId: number): Promise<readonly DebugScope[]> {
        return this.#with((session) => session.scopes(runId, frameId));
    }

    variables(runId: string, reference: number, options: VariablesOptions): Promise<readonly DebugVariable[]> {
        return this.#with((session) => session.variables(runId, reference, options));
    }

    evaluate(runId: string, frameId: number, expression: string): Promise<EvaluateResult> {
        return this.#with((session) => session.evaluate(runId, frameId, expression));
    }

    source(runId: string, module: string): Promise<DebugSource> {
        return this.#with((session) => session.source(runId, module));
    }

    call(procedure: string, args: Document): Promise<ScriptResult> {
        return this.#unbounded((project) => project.procedures().call(procedure, fromPlain(args) as Document));
    }

    runScript(source: string, args: Document | undefined): Promise<ScriptResult> {
        return this.#unbounded((project) =>
            args === undefined ? project.runScript(source) : project.runScript(source, args),
        );
    }

    async #unbounded(action: (project: Project) => Promise<ScriptResult>): Promise<ScriptResult> {
        const configuration = this.#configuration;
        if (configuration === undefined) {
            throw new Error("the debugger is not attached");
        }
        const client = await this.#open(configuration.connection, UNBOUNDED_TIMEOUT_MS);
        try {
            return await action(client.project(configuration.project));
        } finally {
            await client.close();
        }
    }

    async detach(): Promise<void> {
        const session = this.#session;
        const client = this.#client;
        this.#session = undefined;
        this.#client = undefined;
        try {
            await session?.detach();
        } finally {
            await client?.close();
        }
    }

    #with<V>(action: (session: DebugSession) => Promise<V>): Promise<V> {
        return this.#session === undefined
            ? Promise.reject(new Error("the debugger is not attached"))
            : action(this.#session);
    }
}
