import { readFile } from "node:fs/promises";
import type { Breakpoint, DebugAction, DebugEvent, DebugSettings, PlacedBreakpoint } from "mpp-client";
import { formatScriptResult } from "../results.js";
import { argumentsFor, describeOutcome, failureOutcome, outcomeOf, type FileOutcome } from "../testing/runner.js";
import type {
    Breakpoint as DapBreakpoint,
    DapMessage,
    DapRequest,
    EvaluateArguments,
    InitializeArguments,
    OutputEventBody,
    Scope,
    ScopesArguments,
    SetBreakpointsArguments,
    SetExceptionBreakpointsArguments,
    SourceArguments,
    StackFrame,
    StackTraceArguments,
    ThreadArguments,
    Variable,
    VariablesArguments,
} from "./dap-protocol.js";
import type { DebugGateway, MppDebugConfiguration } from "./debug-gateway.js";
import {
    CAPABILITIES,
    messageOf,
    outputBody,
    stoppedBody,
    stoppedNotes,
    THROWN_FILTER,
    threadName,
} from "./debug-events.js";
import { LAUNCH_OUTCOMES, type LaunchOutcomes } from "./launch-outcomes.js";
import { RunHandles } from "./run-handles.js";
import { isPlatformModule, remoteProcedureOf, SourceMap, STALE_BREAKPOINT_MESSAGE } from "./source-map.js";
import { ThreadIds } from "./thread-ids.js";

type Handler = (args: never) => unknown;

export const LAUNCH_DRAIN_MS = 250;
export const NOT_RUN_MESSAGE = "the debug session ended before the test file ran";
export const OTHER_SESSION_MESSAGE =
    "this server document belongs to another connection or project than the debug session";
export const UNPLACEABLE_MESSAGE =
    "only the procedures (procedures/<name>.js) and test files (tests/...) of an MPP mirror can have breakpoints";

const STEPS: Readonly<Record<string, DebugAction>> = {
    continue: "CONTINUE",
    next: "STEP_OVER",
    stepIn: "STEP_INTO",
    stepOut: "STEP_OUT",
};

export class MppDebugAdapterCore {
    readonly #gateway: DebugGateway;
    readonly #send: (message: DapMessage) => void;
    readonly #threads = new ThreadIds();
    readonly #handles = new RunHandles();
    readonly #handlers: Readonly<Record<string, Handler>>;
    readonly #drainMs: number;
    readonly #outcomes: LaunchOutcomes;
    #sources = new SourceMap(undefined);
    #configuration: MppDebugConfiguration | undefined;
    #pauseOnThrow = false;
    #lineOffset = 0;
    #columnOffset = 0;
    #sequence = 1;
    #ended = false;
    #outcome: OutputEventBody | undefined;
    #launchId: string | undefined;
    #launched = false;

    constructor(
        gateway: DebugGateway,
        send: (message: DapMessage) => void,
        drainMs = LAUNCH_DRAIN_MS,
        outcomes: LaunchOutcomes = LAUNCH_OUTCOMES,
    ) {
        this.#gateway = gateway;
        this.#send = send;
        this.#drainMs = drainMs;
        this.#outcomes = outcomes;
        this.#handlers = {
            initialize: (args: InitializeArguments) => this.#initialize(args),
            attach: (args: MppDebugConfiguration) => this.#attach({ ...args, request: "attach" }),
            launch: (args: MppDebugConfiguration) => this.#attach({ ...args, request: "launch" }),
            setBreakpoints: (args: SetBreakpointsArguments) => this.#setBreakpoints(args),
            setExceptionBreakpoints: (args: SetExceptionBreakpointsArguments) => this.#setExceptionBreakpoints(args),
            configurationDone: () => undefined,
            threads: () => ({ threads: this.#threads.threads() }),
            stackTrace: (args: StackTraceArguments) => this.#stackTrace(args),
            scopes: (args: ScopesArguments) => this.#scopes(args),
            variables: (args: VariablesArguments) => this.#variables(args),
            evaluate: (args: EvaluateArguments) => this.#evaluate(args),
            source: (args: SourceArguments) => this.#source(args),
            continue: (args: ThreadArguments) => this.#step("continue", args),
            next: (args: ThreadArguments) => this.#step("next", args),
            stepIn: (args: ThreadArguments) => this.#step("stepIn", args),
            stepOut: (args: ThreadArguments) => this.#step("stepOut", args),
            pause: (args: ThreadArguments) => this.#pause(args),
            disconnect: () => this.#disconnect(),
        };
    }

    async handle(request: DapRequest): Promise<void> {
        const handler = this.#handlers[request.command];
        if (handler === undefined) {
            this.#respond(request, false, undefined, `${request.command} is not supported`);
            return;
        }
        let body: unknown;
        try {
            body = await handler((request.arguments ?? {}) as never);
        } catch (failure) {
            if (request.command === "launch") {
                this.#settleLaunch(failureOutcome(failure, 0));
            }
            this.#respond(request, false, undefined, messageOf(failure));
            return;
        }
        this.#respond(request, true, body);
        if (request.command === "attach" || request.command === "launch") {
            this.#emit("initialized");
        }
        if (request.command === "configurationDone" && this.#configuration?.request === "launch") {
            void this.#launch(this.#configuration);
        }
    }

    #initialize(args: InitializeArguments): unknown {
        this.#lineOffset = args.linesStartAt1 === false ? 1 : 0;
        this.#columnOffset = args.columnsStartAt1 === false ? 1 : 0;
        return CAPABILITIES;
    }

    async #attach(requested: MppDebugConfiguration): Promise<void> {
        this.#launchId = requested.launchId;
        if (!requested.connection || !requested.project) {
            throw new Error("the debug configuration needs a connection and a project");
        }
        if (requested.request === "launch" && !requested.procedureName && !requested.testFile) {
            throw new Error("a launch configuration needs the procedure to call or the testFile to run");
        }
        const configuration: MppDebugConfiguration =
            requested.testFile && requested.kinds === undefined ? { ...requested, kinds: ["RUN_SCRIPT"] } : requested;
        this.#configuration = configuration;
        this.#pauseOnThrow = configuration.pauseOnThrow === true;
        this.#sources = new SourceMap(configuration.root);
        await this.#gateway.attach(configuration, {
            event: (event) => {
                this.#onEvent(event);
            },
            ended: (reason) => {
                this.#onEnded(reason);
            },
        });
    }

    async #setBreakpoints(args: SetBreakpointsArguments): Promise<{ breakpoints: DapBreakpoint[] }> {
        const requested = args.breakpoints ?? [];
        const path = args.source.path;
        const procedure = path === undefined ? undefined : this.#sources.procedureOf(path);
        const unplaced = (message: string): { breakpoints: DapBreakpoint[] } => ({
            breakpoints: requested.map((breakpoint) => ({ verified: false, line: breakpoint.line, message })),
        });
        const sent: Breakpoint[] = requested.map((breakpoint) => ({
            line: breakpoint.line + this.#lineOffset,
            ...(breakpoint.condition === undefined ? {} : { condition: breakpoint.condition }),
            ...(breakpoint.hitCondition === undefined ? {} : { hitCondition: breakpoint.hitCondition }),
            ...(breakpoint.logMessage === undefined ? {} : { logMessage: breakpoint.logMessage }),
        }));
        const remote = path === undefined ? undefined : remoteProcedureOf(path);
        if (remote !== undefined) {
            if (
                remote.connection !== this.#configuration?.connection ||
                remote.project !== this.#configuration.project
            ) {
                return unplaced(OTHER_SESSION_MESSAGE);
            }
            const placed = await this.#gateway.setBreakpoints(remote.procedureName, sent);
            return { breakpoints: placed.breakpoints.map((breakpoint) => this.#placed(args, breakpoint, false)) };
        }
        if (path !== undefined && procedure === undefined && this.#sources.isScriptPath(path)) {
            const source = await readFile(path, "utf8").catch(() => undefined);
            if (source === undefined) {
                return unplaced("the test file cannot be read");
            }
            this.#sources.registerScript(path, source);
            const placed = await this.#gateway.setScriptBreakpoints(source, sent);
            return { breakpoints: placed.breakpoints.map((breakpoint) => this.#placed(args, breakpoint, false)) };
        }
        if (path === undefined || procedure === undefined) {
            return unplaced(UNPLACEABLE_MESSAGE);
        }
        const placed = await this.#gateway.setBreakpoints(procedure, sent);
        const stale = await this.#sources.differs(path, placed.sourceHash);
        return { breakpoints: placed.breakpoints.map((breakpoint) => this.#placed(args, breakpoint, stale)) };
    }

    #placed(args: SetBreakpointsArguments, breakpoint: PlacedBreakpoint, stale: boolean): DapBreakpoint {
        const message = stale ? STALE_BREAKPOINT_MESSAGE : breakpoint.message;
        return {
            id: breakpoint.id,
            verified: breakpoint.verified && !stale,
            line: breakpoint.line - this.#lineOffset,
            source: args.source,
            ...(message === undefined ? {} : { message }),
        };
    }

    async #setExceptionBreakpoints(args: SetExceptionBreakpointsArguments): Promise<void> {
        const kinds = this.#configuration?.kinds;
        const settings: DebugSettings = {
            pauseOnThrow: this.#pauseOnThrow || args.filters.includes(THROWN_FILTER),
            ...(kinds === undefined ? {} : { kinds }),
        };
        await this.#gateway.configure(settings);
    }

    async #stackTrace(args: StackTraceArguments): Promise<{ stackFrames: StackFrame[]; totalFrames: number }> {
        const runId = this.#runOf(args.threadId);
        const trace = await this.#gateway.stackTrace(runId, {
            startFrame: args.startFrame ?? 0,
            levels: args.levels ?? 0,
        });
        const stackFrames: StackFrame[] = [];
        for (const frame of trace.frames) {
            stackFrames.push({
                id: this.#handles.frame(runId, frame.id),
                name: frame.name,
                source: await this.#sources.sourceOf(runId, frame.module, frame.sourceHash),
                line: frame.line - this.#lineOffset,
                column: frame.column - this.#columnOffset,
                ...(isPlatformModule(frame.module) ? { presentationHint: "subtle" as const } : {}),
            });
        }
        return { stackFrames, totalFrames: trace.totalFrames };
    }

    async #scopes(args: ScopesArguments): Promise<{ scopes: Scope[] }> {
        const frame = this.#frameOf(args.frameId);
        const scopes = await this.#gateway.scopes(frame.runId, frame.frameId);
        return {
            scopes: scopes.map((scope) => ({
                name: scope.name,
                variablesReference: this.#handles.variables(frame.runId, scope.variablesReference),
                expensive: scope.expensive,
            })),
        };
    }

    async #variables(args: VariablesArguments): Promise<{ variables: Variable[] }> {
        const handle = this.#handles.variablesOf(args.variablesReference);
        if (handle === undefined) {
            return { variables: [] };
        }
        const variables = await this.#gateway.variables(handle.runId, handle.reference, {
            ...(args.filter === undefined ? {} : { filter: args.filter }),
            ...(args.start === undefined ? {} : { start: args.start }),
            ...(args.count === undefined ? {} : { count: args.count }),
        });
        return {
            variables: variables.map((variable) => ({
                name: variable.name,
                value: variable.value,
                type: variable.type,
                variablesReference: this.#handles.variables(handle.runId, variable.variablesReference),
                namedVariables: variable.namedVariables,
                indexedVariables: variable.indexedVariables,
            })),
        };
    }

    async #evaluate(args: EvaluateArguments): Promise<unknown> {
        if (args.frameId === undefined) {
            throw new Error("pause a run to evaluate expressions");
        }
        const frame = this.#frameOf(args.frameId);
        const result = await this.#gateway.evaluate(frame.runId, frame.frameId, args.expression);
        return {
            result: result.value,
            type: result.valueType,
            variablesReference: this.#handles.variables(frame.runId, result.variablesReference),
            indexedVariables: result.indexedVariables,
        };
    }

    async #source(args: SourceArguments): Promise<{ content: string; mimeType: string }> {
        const reference = this.#sources.referenceOf(args.source?.sourceReference ?? args.sourceReference);
        if (reference === undefined) {
            throw new Error("the source is no longer available");
        }
        reference.content ??= (await this.#gateway.source(reference.runId, reference.module)).source;
        return { content: reference.content, mimeType: "text/javascript" };
    }

    async #step(command: string, args: ThreadArguments): Promise<{ allThreadsContinued: boolean }> {
        const runId = this.#runOf(args.threadId);
        this.#handles.release(runId);
        await this.#gateway.control(runId, STEPS[command] ?? "CONTINUE");
        return { allThreadsContinued: false };
    }

    async #pause(args: ThreadArguments): Promise<void> {
        const runId = this.#threads.runOf(args.threadId);
        await (runId === undefined ? this.#gateway.pause() : this.#gateway.control(runId, "PAUSE"));
    }

    async #disconnect(): Promise<void> {
        this.#ended = true;
        this.#settleUnlaunched();
        await this.#gateway.detach();
    }

    async #launch(configuration: MppDebugConfiguration): Promise<void> {
        this.#launched = true;
        const outcome = configuration.testFile
            ? await this.#runTestFile(configuration.testFile, configuration.testNamePatterns)
            : await this.#callProcedure(configuration);
        await new Promise((resolve) => setTimeout(resolve, this.#drainMs));
        if (this.#ended) {
            this.#output(outcome);
            return;
        }
        this.#outcome = outcome;
        try {
            await this.#gateway.detach();
        } catch {
            this.#onEnded(undefined);
        }
    }

    async #callProcedure(configuration: MppDebugConfiguration): Promise<OutputEventBody> {
        const procedure = configuration.procedureName ?? "";
        const started = Date.now();
        try {
            const result = await this.#gateway.call(procedure, configuration.args ?? {});
            const title = `${configuration.project}: ${procedure}`;
            return { category: "console", output: `${formatScriptResult(title, result, Date.now() - started)}\n` };
        } catch (failure) {
            return { category: "stderr", output: `${procedure} failed: ${messageOf(failure)}\n` };
        }
    }

    async #runTestFile(testFile: string, patterns: readonly string[] | undefined): Promise<OutputEventBody> {
        const started = Date.now();
        let outcome: FileOutcome;
        try {
            const path = this.#sources.resolve(testFile);
            const source = await readFile(path, "utf8");
            this.#sources.registerScript(path, source);
            outcome = outcomeOf(await this.#gateway.runScript(source, argumentsFor(patterns)), Date.now() - started);
        } catch (failure) {
            outcome = failureOutcome(failure, Date.now() - started);
        }
        this.#settleLaunch(outcome);
        const logs = outcome.kind === "report" && outcome.logs.length > 0 ? ["logs:", ...outcome.logs] : [];
        return {
            category: outcome.kind === "error" ? "stderr" : "console",
            output: `${[describeOutcome(outcome, testFile), ...logs].join("\n")}\n`,
        };
    }

    #settleLaunch(outcome: FileOutcome): void {
        this.#outcomes.settle(this.#launchId, outcome);
    }

    #settleUnlaunched(): void {
        if (!this.#launched) {
            this.#settleLaunch(failureOutcome(new Error(NOT_RUN_MESSAGE), 0));
        }
    }

    #onEvent(event: DebugEvent): void {
        switch (event.event) {
            case "stopped": {
                const isNew = this.#threads.threadOf(event.runId) === undefined;
                const threadId = this.#threads.idOf(event.runId, threadName(event));
                if (isNew) {
                    this.#emit("thread", { reason: "started", threadId });
                }
                stoppedNotes(event).forEach((note) => {
                    this.#output(note);
                });
                this.#emit("stopped", stoppedBody(event, threadId));
                return;
            }
            case "continued": {
                this.#handles.release(event.runId);
                const threadId = this.#threads.threadOf(event.runId);
                if (threadId !== undefined) {
                    this.#emit("continued", { threadId, allThreadsContinued: false });
                }
                return;
            }
            case "output":
                this.#output(outputBody(event.category, event.text));
                return;
            case "ended":
                this.#exited(event.runId, event.outcome === "OK" ? undefined : `run ended: ${event.outcome}`);
                return;
            case "released":
                this.#exited(event.runId, `the server released the run (${event.reason})`);
        }
    }

    #exited(runId: string, note: string | undefined): void {
        this.#handles.release(runId);
        const threadId = this.#threads.forget(runId);
        if (note !== undefined) {
            this.#output({ category: "console", output: `${note}\n` });
        }
        if (threadId !== undefined) {
            this.#emit("thread", { reason: "exited", threadId });
        }
    }

    #onEnded(reason: Error | undefined): void {
        if (this.#ended) {
            return;
        }
        this.#ended = true;
        this.#settleUnlaunched();
        if (reason !== undefined) {
            this.#output({ category: "stderr", output: `the debug session ended: ${reason.message}\n` });
        }
        if (this.#outcome !== undefined) {
            this.#output(this.#outcome);
        }
        this.#emit("terminated");
    }

    #runOf(threadId: number): string {
        const runId = this.#threads.runOf(threadId);
        if (runId === undefined) {
            throw new Error(`thread ${threadId} is not a paused run`);
        }
        return runId;
    }

    #frameOf(frameId: number): { runId: string; frameId: number } {
        const frame = this.#handles.frameOf(frameId);
        if (frame === undefined) {
            throw new Error("the frame is gone; the run has resumed");
        }
        return frame;
    }

    #output(body: OutputEventBody): void {
        this.#emit("output", body);
    }

    #emit(event: string, body?: unknown): void {
        this.#send({ seq: this.#sequence++, type: "event", event, ...(body === undefined ? {} : { body }) });
    }

    #respond(request: DapRequest, success: boolean, body: unknown, message?: string): void {
        this.#send({
            seq: this.#sequence++,
            type: "response",
            request_seq: request.seq,
            success,
            command: request.command,
            ...(message === undefined ? {} : { message }),
            ...(body === undefined ? {} : { body }),
        });
    }
}
