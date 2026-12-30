import { createHash } from "node:crypto";
import { afterAll, beforeAll, describe, expect, test } from "vitest";
import {
    ConflictError,
    type DebugEvent,
    type DebugStoppedEvent,
    MppClient,
    MppError,
    type Project,
} from "../../src/index.js";
import { serverIt } from "./server-it.js";

const LIBRARY = "export function double(x) {\n    const y = x * 2;\n    return y;\n}\n";
const QUOTE =
    'import { double } from "procedures/pricing";\n' +
    'import args from "args";\n' +
    "const start = args.n;\n" +
    "const value = double(start);\n" +
    "return value + 1;\n";

type Seen = DebugEvent | { readonly event: "sessionEnded"; readonly reason: MppError | undefined };

class Events {
    readonly #queue: Seen[] = [];
    readonly #waiters: ((event: Seen) => void)[] = [];

    push(event: Seen): void {
        const waiter = this.#waiters.shift();
        if (waiter === undefined) {
            this.#queue.push(event);
        } else {
            waiter(event);
        }
    }

    next(): Promise<Seen> {
        const queued = this.#queue.shift();
        if (queued !== undefined) {
            return Promise.resolve(queued);
        }
        return new Promise((resolve, reject) => {
            const timer = setTimeout(() => {
                reject(new Error("no debug event within 15 s"));
            }, 15_000);
            this.#waiters.push((event) => {
                clearTimeout(timer);
                resolve(event);
            });
        });
    }

    async stopped(): Promise<DebugStoppedEvent> {
        const event = await this.next();
        expect(event.event).toBe("stopped");
        return event as DebugStoppedEvent;
    }
}

const it = serverIt();
let project: Project;
let caller: MppClient;

beforeAll(async () => {
    project = it.client.project("debug_it");
    await project.create();
    await project.procedures().save({ name: "pricing", source: LIBRARY });
    await project.procedures().save({ name: "quote", source: QUOTE });
    caller = await MppClient.connect(it.settings({ requestTimeoutMs: 120_000 }));
});

afterAll(async () => {
    await caller.close();
});

describe("debugging", () => {
    test("a breakpoint stops a procedure called by another client, which steps into its import", async () => {
        const events = new Events();
        const session = await project.debug({
            kinds: ["CALL_PROCEDURE"],
            onEvent: (event) => {
                events.push(event);
            },
            onEnded: (reason) => {
                events.push({ event: "sessionEnded", reason });
            },
        });
        expect(session.id).toMatch(/^[0-9a-f-]{36}$/);
        expect(session.nodeIds.length).toBeGreaterThan(0);

        const placed = await session.setBreakpoints("quote", [{ line: 4 }, { line: 99 }]);
        expect(placed.version).toBeGreaterThan(0);
        expect(placed.sourceHash).toBe(createHash("sha256").update(QUOTE).digest("hex"));
        expect(placed.breakpoints.map((breakpoint) => [breakpoint.line, breakpoint.verified])).toEqual([
            [4, true],
            [99, false],
        ]);
        expect(placed.breakpoints[1]?.message).toBeTruthy();

        const call = caller.project("debug_it").procedures().call("quote", { n: 5 });
        const stopped = await events.stopped();
        expect(stopped).toMatchObject({
            reason: "breakpoint",
            kind: "CALL_PROCEDURE",
            procedureName: "quote",
            module: "procedures/quote",
            line: 4,
            breakpointIds: [placed.breakpoints[0]?.id],
        });
        const runId = stopped.runId;

        const trace = await session.stackTrace(runId);
        const top = trace.frames[0];
        expect(top?.line).toBe(4);
        expect(top?.module).toBe("procedures/quote");
        const scopes = await session.scopes(runId, top?.id ?? 0);
        expect(scopes.length).toBeGreaterThan(0);
        const locals = await session.variables(runId, scopes[0]?.variablesReference ?? 0);
        expect(locals.find((variable) => variable.name === "start")?.value).toBe("5");
        expect((await session.evaluate(runId, top?.id ?? 0, "start * 10")).value).toBe("50");
        await expect(session.evaluate(runId, top?.id ?? 0, "null.boom")).rejects.toThrow(/400-55/);

        await session.control(runId, "STEP_INTO");
        expect((await events.next()).event).toBe("continued");
        const stepped = await events.stopped();
        expect(stepped.reason).toBe("step");
        expect(stepped.module).toBe("procedures/pricing");
        const library = await session.source(runId, "procedures/pricing");
        expect(library.source).toBe(LIBRARY);
        expect(library.sourceHash).toBe(createHash("sha256").update(LIBRARY).digest("hex"));

        await session.control(runId, "CONTINUE");
        expect((await events.next()).event).toBe("continued");
        expect((await call).value).toBe(11);
        expect(await events.next()).toMatchObject({ event: "ended", runId, outcome: "OK" });
        await expect(session.scopes(runId, 0)).rejects.toBeInstanceOf(ConflictError);

        await session.detach();
        expect(session.isActive).toBe(false);
        expect(await events.next()).toEqual({ event: "sessionEnded", reason: undefined });
        expect((await caller.project("debug_it").procedures().call("quote", { n: 1 })).value).toBe(3);
    });

    test("a logpoint sends output without stopping, and configure narrows the kinds", async () => {
        const events = new Events();
        const session = await project.debug({
            onEvent: (event) => {
                events.push(event);
            },
        });
        await session.setBreakpoints("quote", [{ line: 5, logMessage: "value is {value}" }]);
        expect((await caller.project("debug_it").procedures().call("quote", { n: 2 })).value).toBe(5);
        expect(await events.next()).toMatchObject({ event: "output", category: "logpoint", text: "value is 4" });
        await session.configure({ kinds: ["TRIGGER"] });
        await session.setBreakpoints("quote", [{ line: 4 }]);
        expect((await caller.project("debug_it").procedures().call("quote", { n: 3 })).value).toBe(7);
        await session.detach();
    });
});
