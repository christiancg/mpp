import { strict as assert } from "node:assert";
import * as vscode from "vscode";

export interface DapMessage {
    readonly type: string;
    readonly event?: string;
    readonly command?: string;
    readonly body?: Record<string, unknown>;
    readonly arguments?: Record<string, unknown>;
    readonly success?: boolean;
    readonly message?: string;
}

export interface Stop {
    readonly reason: string;
    readonly threadId: number;
}

export interface PlacedBreakpoint {
    readonly line: number;
    readonly verified: boolean;
    readonly message?: string;
}

export interface StackFrame {
    readonly id: number;
    readonly name: string;
    readonly line: number;
    readonly source?: { readonly name?: string; readonly path?: string; readonly sourceReference?: number };
}

export interface Variable {
    readonly name: string;
    readonly value: string;
    readonly variablesReference: number;
    readonly indexedVariables?: number;
}

export interface Evaluated {
    readonly result: string;
    readonly variablesReference: number;
}

interface Entry {
    readonly direction: "in" | "out";
    readonly session: string;
    readonly message: DapMessage;
}

export const sleep = (ms: number): Promise<void> => new Promise((resolve) => setTimeout(resolve, ms));

export async function until<V>(
    read: () => Promise<V> | V,
    done: (value: V) => boolean,
    what: string,
    ms = 30_000,
): Promise<V> {
    const deadline = Date.now() + ms;
    let value = await read();
    while (!done(value)) {
        if (Date.now() > deadline) {
            throw new Error(`timed out waiting for ${what}`);
        }
        await sleep(100);
        value = await read();
    }
    return value;
}

export type Settled<T> = "pending" | { readonly value: T } | { readonly error: string };

export function settled<T>(promise: Promise<T>, ms: number): Promise<Settled<T>> {
    return Promise.race([
        promise.then(
            (value) => ({ value }),
            (error: unknown) => ({ error: error instanceof Error ? error.message : String(error) }),
        ),
        sleep(ms).then(() => "pending" as const),
    ]);
}

export function failureOf(work: PromiseLike<unknown>): Promise<string> {
    return Promise.resolve(work).then(
        () => "no error",
        (error: unknown) => (error instanceof Error ? error.message : String(error)),
    );
}

function text(body: Record<string, unknown> | undefined, key: string): string {
    const value = body?.[key];
    return typeof value === "string" ? value : "";
}

function count(body: Record<string, unknown> | undefined, key: string): number {
    const value = body?.[key];
    return typeof value === "number" ? value : -1;
}

export class DapLog implements vscode.Disposable {
    readonly #entries: Entry[] = [];
    readonly #registration: vscode.Disposable;

    constructor() {
        this.#registration = vscode.debug.registerDebugAdapterTrackerFactory("mpp", {
            createDebugAdapterTracker: (session) => ({
                onWillReceiveMessage: (message: unknown) => {
                    this.#entries.push({ direction: "in", session: session.name, message: message as DapMessage });
                },
                onDidSendMessage: (message: unknown) => {
                    this.#entries.push({ direction: "out", session: session.name, message: message as DapMessage });
                },
            }),
        });
    }

    dispose(): void {
        this.#registration.dispose();
    }

    mark(): number {
        return this.#entries.length;
    }

    #messages(mark: number, direction: "in" | "out", session: string | undefined): DapMessage[] {
        return this.#entries
            .slice(mark)
            .filter((entry) => entry.direction === direction && (session === undefined || entry.session === session))
            .map((entry) => entry.message);
    }

    events(mark: number, name: string, session?: string): DapMessage[] {
        return this.#messages(mark, "out", session).filter((m) => m.type === "event" && m.event === name);
    }

    responses(mark: number, command: string, session?: string): DapMessage[] {
        return this.#messages(mark, "out", session).filter((m) => m.type === "response" && m.command === command);
    }

    requests(mark: number, command: string, session?: string): Record<string, unknown>[] {
        return this.#messages(mark, "in", session)
            .filter((m) => m.command === command)
            .map((m) => m.arguments ?? {});
    }

    commands(mark: number): string[] {
        return this.#messages(mark, "in", undefined).flatMap((m) => (m.command === undefined ? [] : [m.command]));
    }

    stops(mark: number, session?: string): Stop[] {
        return this.events(mark, "stopped", session).map((m) => ({
            reason: text(m.body, "reason"),
            threadId: count(m.body, "threadId"),
        }));
    }

    async awaitStops(mark: number, wanted: number, what: string, session?: string): Promise<Stop[]> {
        return until(
            () => this.stops(mark, session),
            (found) => found.length >= wanted,
            what,
        );
    }

    async awaitStop(mark: number, what: string, session?: string): Promise<Stop> {
        const [stop] = await this.awaitStops(mark, 1, what, session);
        assert.ok(stop);
        return stop;
    }

    output(mark: number, session?: string): string[] {
        return this.events(mark, "output", session).map((m) => text(m.body, "output").trim());
    }

    stderr(mark: number): string[] {
        return this.events(mark, "output")
            .filter((m) => text(m.body, "category") === "stderr")
            .map((m) => text(m.body, "output").trim());
    }

    exitedThreads(mark: number): number {
        return this.events(mark, "thread").filter((m) => text(m.body, "reason") === "exited").length;
    }

    async awaitPlaced(mark: number, what: string, session?: string): Promise<PlacedBreakpoint[]> {
        const answers = await until(
            () => this.responses(mark, "setBreakpoints", session),
            (found) => found.length > 0,
            what,
        );
        return this.#placed(answers[answers.length - 1]);
    }

    placedBy(session: string): PlacedBreakpoint[][] {
        return this.responses(0, "setBreakpoints", session).map((answer) => this.#placed(answer));
    }

    #placed(answer: DapMessage | undefined): PlacedBreakpoint[] {
        const list = answer?.body?.breakpoints;
        return Array.isArray(list) ? (list as PlacedBreakpoint[]) : [];
    }
}

export async function stackFrames(session: vscode.DebugSession, threadId: number): Promise<StackFrame[]> {
    const answer = (await session.customRequest("stackTrace", { threadId, startFrame: 0, levels: 20 })) as {
        stackFrames: StackFrame[];
    };
    return answer.stackFrames;
}

export async function topFrame(session: vscode.DebugSession, threadId: number): Promise<StackFrame> {
    const [top] = await stackFrames(session, threadId);
    assert.ok(top, "a paused frame");
    return top;
}

export async function threads(session: vscode.DebugSession): Promise<{ id: number; name: string }[]> {
    const answer = (await session.customRequest("threads")) as { threads: { id: number; name: string }[] };
    return answer.threads;
}

export async function variables(
    session: vscode.DebugSession,
    variablesReference: number,
    paging: Record<string, unknown> = {},
): Promise<Variable[]> {
    const answer = (await session.customRequest("variables", { variablesReference, ...paging })) as {
        variables: Variable[];
    };
    return answer.variables;
}

export async function locals(session: vscode.DebugSession, frameId: number): Promise<Variable[]> {
    const answer = (await session.customRequest("scopes", { frameId })) as {
        scopes: { name: string; variablesReference: number }[];
    };
    const [first] = answer.scopes;
    assert.ok(first, "a scope");
    return variables(session, first.variablesReference);
}

export function named(list: readonly Variable[], name: string): Variable {
    const found = list.find((variable) => variable.name === name);
    assert.ok(found, `a variable named ${name} among ${list.map((v) => v.name).join(",")}`);
    return found;
}

export async function evaluate(
    session: vscode.DebugSession,
    frameId: number,
    expression: string,
    context = "watch",
): Promise<Evaluated> {
    return (await session.customRequest("evaluate", { expression, frameId, context })) as Evaluated;
}

export async function resume(session: vscode.DebugSession, threadId: number): Promise<void> {
    await session.customRequest("continue", { threadId });
}

export async function step(session: vscode.DebugSession, command: string, threadId: number): Promise<void> {
    await session.customRequest(command, { threadId });
}
