import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, test } from "vitest";
import { writeLocal } from "../../../src/core/local.js";
import { sha256 } from "../../../src/core/state.js";
import { AdapterHarness, RUN, stopped } from "./fake-gateway.js";

const QUOTE = "const value = 1;\nreturn value;\n";
const QUOTE_HASH = sha256(new TextEncoder().encode(QUOTE));

interface Frame {
    readonly id: number;
    readonly name: string;
    readonly line: number;
    readonly source: { readonly path?: string; readonly sourceReference?: number; readonly name?: string };
}

let root: string;
let harness: AdapterHarness;

async function paused(): Promise<number> {
    await harness.body("attach", { connection: "local", project: "shop", root });
    harness.gateway.push(stopped());
    const { threads } = await harness.body<{ threads: { id: number; name: string }[] }>("threads");
    return threads[0]?.id ?? -1;
}

async function topFrame(threadId: number): Promise<Frame> {
    const { stackFrames } = await harness.body<{ stackFrames: Frame[] }>("stackTrace", { threadId });
    const [top] = stackFrames;
    if (top === undefined) {
        throw new Error("no frame");
    }
    return top;
}

beforeEach(async () => {
    root = mkdtempSync(join(tmpdir(), "mpp-debug-runs-"));
    await writeLocal(root, "procedures/quote.js", new TextEncoder().encode(QUOTE));
    harness = new AdapterHarness();
});

afterEach(() => {
    rmSync(root, { recursive: true, force: true });
});

describe("paused runs", () => {
    test("a stop starts a thread once and reports the breakpoint", async () => {
        const threadId = await paused();
        harness.gateway.push(stopped({ reason: "step", breakpointIds: [] }));
        expect(harness.events("thread")).toEqual([{ event: "thread", body: { reason: "started", threadId } }]);
        expect(harness.events("stopped").map((event) => event.body)).toEqual([
            { reason: "breakpoint", threadId, allThreadsStopped: false, hitBreakpointIds: [1] },
            { reason: "step", threadId, allThreadsStopped: false },
        ]);
        const { threads } = await harness.body<{ threads: { name: string }[] }>("threads");
        expect(threads[0]?.name).toBe("quote (call_procedure, 3c9e2a41)");
    });

    test("an exception, a debugger statement, a failed condition and held locks are described", async () => {
        await harness.body("attach", { connection: "local", project: "shop" });
        harness.gateway.push(
            stopped({
                reason: "exception",
                breakpointIds: [],
                exceptionName: "TypeError",
                exceptionMessage: "boom",
                conditionError: "ReferenceError: nope",
                holdsLocks: true,
            }),
        );
        harness.gateway.push(stopped({ reason: "exception", breakpointIds: [] }));
        harness.gateway.push(stopped({ reason: "debugger", breakpointIds: [] }));
        const bodies = harness.events("stopped").map((event) => event.body);
        expect(bodies[0]).toMatchObject({
            reason: "exception",
            description: "TypeError: boom",
            text: "TypeError: boom",
        });
        expect(bodies[1]).toMatchObject({ description: "Error: " });
        expect(bodies[2]).toMatchObject({ reason: "debugger statement" });
        expect(harness.events("output").map((event) => (event.body as { category: string }).category)).toEqual([
            "stderr",
            "important",
        ]);
    });

    test("stack frames point at the local file when its hash matches, otherwise at a source reference", async () => {
        const threadId = await paused();
        harness.gateway.trace = {
            frames: [
                { id: 0, name: "double", module: "procedures/pricing", line: 2, column: 5, sourceHash: "x" },
                { id: 1, name: "main", module: "procedures/quote", line: 4, column: 1, sourceHash: QUOTE_HASH },
                { id: 2, name: "script", module: "script", line: 1, column: 1, sourceHash: undefined },
                { id: 3, name: "again", module: "procedures/pricing", line: 3, column: 5, sourceHash: "x" },
            ],
            totalFrames: 9,
        };
        const result = await harness.body<{ stackFrames: Frame[]; totalFrames: number }>("stackTrace", {
            threadId,
            startFrame: 0,
            levels: 4,
        });
        expect(harness.gateway.calls).toContain(`stackTrace:${RUN}:0:4`);
        expect(result.totalFrames).toBe(9);
        const [pricing, quote, script, again] = result.stackFrames;
        expect(quote?.source).toEqual({ name: "quote.js", path: join(root, "procedures", "quote.js") });
        expect(pricing?.source).toMatchObject({ name: "procedures/pricing.js" });
        expect(again?.source.sourceReference).toBe(pricing?.source.sourceReference);
        expect(script?.source.sourceReference).not.toBe(pricing?.source.sourceReference);
        const reference = pricing?.source.sourceReference ?? 0;
        const first = await harness.body<{ content: string }>("source", { sourceReference: reference });
        await harness.body("source", { source: { sourceReference: reference }, sourceReference: reference });
        expect(first).toEqual({ content: harness.gateway.sourceText, mimeType: "text/javascript" });
        expect(harness.gateway.calls.filter((call) => call.startsWith("source:"))).toEqual([
            `source:${RUN}:procedures/pricing`,
        ]);
        expect((await harness.request("source", { sourceReference: 999 })).message).toMatch(/no longer available/);
    });

    test("scopes and variables map their references per run", async () => {
        const frame = await topFrame(await paused());
        const { scopes } = await harness.body<{ scopes: { variablesReference: number }[] }>("scopes", {
            frameId: frame.id,
        });
        expect(harness.gateway.calls).toContain(`scopes:${RUN}:0`);
        const local = scopes[0]?.variablesReference ?? 0;
        const { variables } = await harness.body<{ variables: { name: string; variablesReference: number }[] }>(
            "variables",
            { variablesReference: local, filter: "indexed", start: 0, count: 10 },
        );
        expect(harness.gateway.calls).toContain(`variables:${RUN}:7:{"filter":"indexed","start":0,"count":10}`);
        expect(variables[0]).toEqual({
            name: "start",
            value: "5",
            type: "number",
            variablesReference: 0,
            namedVariables: 0,
            indexedVariables: 0,
        });
        await harness.body("variables", { variablesReference: variables[1]?.variablesReference ?? 0 });
        expect(harness.gateway.calls).toContain(`variables:${RUN}:9:{}`);
        expect(await harness.body("variables", { variablesReference: 12345 })).toEqual({ variables: [] });
    });

    test("evaluate runs in the frame and needs one", async () => {
        const frame = await topFrame(await paused());
        expect(
            await harness.body("evaluate", { expression: "start * 10", frameId: frame.id, context: "watch" }),
        ).toEqual({ result: "50", type: "number", variablesReference: 0, indexedVariables: 0 });
        harness.gateway.evaluation = new Error("TypeError: boom (400-55)");
        expect((await harness.request("evaluate", { expression: "x.y", frameId: frame.id })).message).toBe(
            "TypeError: boom (400-55)",
        );
        expect((await harness.request("evaluate", { expression: "1", context: "repl" })).message).toMatch(
            /pause a run/,
        );
        expect((await harness.request("scopes", { frameId: 999 })).message).toMatch(/frame is gone/);
    });

    test("continue and the steps control the run and drop its frames", async () => {
        const threadId = await paused();
        const frame = await topFrame(threadId);
        for (const command of ["next", "stepIn", "stepOut", "continue"]) {
            expect(await harness.body(command, { threadId })).toEqual({ allThreadsContinued: false });
        }
        expect(harness.gateway.calls.filter((call) => call.startsWith("control:"))).toEqual([
            `control:STEP_OVER:${RUN}`,
            `control:STEP_INTO:${RUN}`,
            `control:STEP_OUT:${RUN}`,
            `control:CONTINUE:${RUN}`,
        ]);
        expect((await harness.request("scopes", { frameId: frame.id })).success).toBe(false);
        expect((await harness.request("continue", { threadId: 42 })).message).toMatch(/not a paused run/);
    });

    test("pause targets the thread's run, or the next run without one", async () => {
        const threadId = await paused();
        await harness.body("pause", { threadId });
        await harness.body("pause", { threadId: 77 });
        expect(harness.gateway.calls.slice(-2)).toEqual([`control:PAUSE:${RUN}`, "pause"]);
    });
});

describe("run events", () => {
    test("continued, output, ended and released become DAP events", async () => {
        const threadId = await paused();
        harness.gateway.push({ event: "continued", sessionId: "s", runId: RUN });
        harness.gateway.push({ event: "continued", sessionId: "s", runId: "other" });
        harness.gateway.push({ event: "output", sessionId: "s", runId: RUN, category: "console", text: "hi" });
        harness.gateway.push({ event: "output", sessionId: "s", runId: RUN, category: "logpoint", text: "v=1" });
        harness.gateway.push({ event: "ended", sessionId: "s", runId: RUN, outcome: "error" });
        harness.gateway.push({ event: "ended", sessionId: "s", runId: "other", outcome: "ok" });
        expect(harness.events("continued")).toEqual([
            { event: "continued", body: { threadId, allThreadsContinued: false } },
        ]);
        expect(harness.events("output").map((event) => event.body)).toEqual([
            { category: "stdout", output: "hi\n" },
            { category: "console", output: "v=1\n" },
            { category: "console", output: "run ended: error\n" },
        ]);
        expect(harness.events("thread").at(-1)).toEqual({ event: "thread", body: { reason: "exited", threadId } });
        expect(await harness.body("threads")).toEqual({ threads: [] });
        harness.gateway.push(stopped({ runId: "second" }));
        harness.gateway.push({ event: "released", sessionId: "s", runId: "second", reason: "pauseLimit" });
        expect(harness.events("output").at(-1)?.body).toEqual({
            category: "console",
            output: "the server released the run (pauseLimit)\n",
        });
        expect(harness.events("thread").at(-1)?.body).toMatchObject({ reason: "exited" });
    });
});
