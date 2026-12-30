import { chmodSync, mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, test, vi } from "vitest";
import { NOT_RUN_MESSAGE, UNPLACEABLE_MESSAGE } from "../../../src/core/debug/debug-adapter-core.js";
import { LaunchOutcomes } from "../../../src/core/debug/launch-outcomes.js";
import { writeLocal } from "../../../src/core/local.js";
import { sourceHash } from "../../../src/core/testing/test-files.js";
import { AdapterHarness, RUN, stopped } from "./fake-gateway.js";

const TEST_FILE = 'import { it } from "node:test";\nit("works", () => {\n    const x = 1;\n});\n';
const REPORT = {
    tests: [{ name: "works", path: ["works"], status: "passed", durationMs: 1 }],
    summary: { passed: 1, failed: 0, skipped: 0, todo: 0, cancelled: 0, durationMs: 3 },
    logLinesEmitted: 1,
};

let root: string;
let harness: AdapterHarness;

function launch(extra: Record<string, unknown> = {}): Record<string, unknown> {
    return { connection: "local", project: "shop", root, testFile: "tests/pricing.test.js", ...extra };
}

async function launched(extra: Record<string, unknown> = {}): Promise<void> {
    await harness.body("initialize", { linesStartAt1: true });
    await harness.body("launch", launch(extra));
    await harness.body("configurationDone");
    await vi.waitFor(() => {
        expect(harness.events("terminated")).not.toHaveLength(0);
    });
}

beforeEach(async () => {
    root = mkdtempSync(join(tmpdir(), "mpp-debug-tests-"));
    await writeLocal(root, "tests/pricing.test.js", new TextEncoder().encode(TEST_FILE));
    await writeLocal(root, "procedures/quote.js", new TextEncoder().encode("return 1;\n"));
    harness = new AdapterHarness();
    harness.gateway.scriptResult = { value: REPORT, logs: ["hello"], logsTruncated: false, runId: RUN };
});

afterEach(() => {
    rmSync(root, { recursive: true, force: true });
});

describe("debugging a test file", () => {
    test("a launch stops only script runs, runs the saved file, prints the report and settles its outcome", async () => {
        const outcome = harness.outcomes.expect("l1");
        await launched({ launchId: "l1", testNamePatterns: ["^works$"] });
        expect(harness.gateway.configuration).toMatchObject({ kinds: ["RUN_SCRIPT"], launchId: "l1" });
        expect(harness.gateway.calls).toEqual(["attach", 'runScript:{"testNamePatterns":["^works$"]}', "detach"]);
        expect(harness.gateway.scripts).toEqual([TEST_FILE]);
        expect(await outcome).toMatchObject({
            kind: "report",
            logs: ["hello"],
            report: { tests: [{ name: "works" }] },
        });
        expect(harness.events("output")[0]?.body).toEqual({
            category: "console",
            output: "PASS works (1 ms)\ntests 1, passed 1, failed 0, skipped 0, todo 0, cancelled 0, 3 ms\nlogs:\nhello\n",
        });
        expect(harness.events("terminated")).toHaveLength(1);
    });

    test("explicit kinds are kept, and a run without patterns or logs sends no arguments", async () => {
        harness.gateway.scriptResult = { value: REPORT, logs: [], logsTruncated: false, runId: RUN };
        await launched({ kinds: ["CALL_PROCEDURE"], testFile: join(root, "tests", "pricing.test.js") });
        expect(harness.gateway.configuration?.kinds).toEqual(["CALL_PROCEDURE"]);
        expect(harness.gateway.calls).toContain("runScript:null");
        expect(JSON.stringify(harness.events("output")[0]?.body)).not.toContain("logs:");
    });

    test("a refused run or a missing file is an error outcome printed to stderr", async () => {
        harness.gateway.scriptResult = new Error("Script execution failed (400-9)");
        const refused = harness.outcomes.expect("l2");
        await launched({ launchId: "l2" });
        expect(await refused).toMatchObject({ kind: "error", message: "Script execution failed (400-9)" });
        expect(harness.events("output")[0]?.body).toEqual({
            category: "stderr",
            output: "ERROR tests/pricing.test.js: Script execution failed (400-9)\n",
        });

        harness = new AdapterHarness();
        const missing = harness.outcomes.expect("l3");
        await launched({ launchId: "l3", testFile: "tests/missing.test.js" });
        expect(await missing).toMatchObject({ kind: "error", message: expect.stringMatching(/ENOENT/) as string });
    });

    test("a launch that never ran settles its outcome with why", async () => {
        const refused = harness.outcomes.expect("bad");
        await harness.request("launch", { project: "shop", launchId: "bad" });
        expect(await refused).toMatchObject({ kind: "error", message: expect.stringMatching(/connection/) as string });

        harness = new AdapterHarness();
        const stopped = harness.outcomes.expect("early");
        await harness.body("launch", launch({ launchId: "early" }));
        await harness.body("disconnect", {});
        expect(await stopped).toEqual({ kind: "error", message: NOT_RUN_MESSAGE, durationMs: 0 });

        harness = new AdapterHarness();
        const ended = harness.outcomes.expect("ended");
        await harness.body("launch", launch({ launchId: "ended" }));
        harness.gateway.listener?.ended(new Error("server stopped"));
        expect(await ended).toMatchObject({ message: NOT_RUN_MESSAGE });
    });

    test("breakpoints in a test file are set by its saved content, others still need a procedure", async () => {
        await harness.body("initialize", { linesStartAt1: true });
        await harness.body("attach", { connection: "local", project: "shop", root });
        const path = join(root, "tests", "pricing.test.js");
        const placed = await harness.body<{ breakpoints: { id?: number; line: number; verified: boolean }[] }>(
            "setBreakpoints",
            { source: { path }, breakpoints: [{ line: 3, condition: "x > 0" }] },
        );
        expect(placed.breakpoints).toEqual([{ id: 10, line: 3, verified: true, source: { path } }]);
        expect(harness.gateway.scripts).toEqual([TEST_FILE]);
        expect(harness.gateway.breakpoints).toEqual([{ line: 3, condition: "x > 0" }]);

        const helper = join(root, "notes.js");
        const refused = await harness.body<{ breakpoints: { message?: string }[] }>("setBreakpoints", {
            source: { path: helper },
            breakpoints: [{ line: 1 }],
        });
        expect(refused.breakpoints[0]?.message).toBe(UNPLACEABLE_MESSAGE);
    });

    test("an unreadable test file leaves its breakpoints unverified", async () => {
        await writeLocal(root, "tests/locked.test.js", new TextEncoder().encode("it('x', () => {});"));
        const locked = join(root, "tests", "locked.test.js");
        chmodSync(locked, 0);
        try {
            await harness.body("attach", { connection: "local", project: "shop", root });
            const placed = await harness.body<{ breakpoints: { verified: boolean; message?: string }[] }>(
                "setBreakpoints",
                { source: { path: locked }, breakpoints: [{ line: 1 }] },
            );
            expect(placed.breakpoints).toEqual([{ verified: false, line: 1, message: "the test file cannot be read" }]);
        } finally {
            chmodSync(locked, 0o644);
        }
    });

    test("a paused frame of the script opens the local test file it was run from", async () => {
        await harness.body("initialize", { linesStartAt1: true });
        await harness.body("attach", { connection: "local", project: "shop", root });
        harness.gateway.trace = {
            frames: [
                { id: 0, name: "<anonymous>", module: "main", line: 3, column: 5, sourceHash: sourceHash(TEST_FILE) },
                { id: 1, name: "other", module: "main", line: 1, column: 1, sourceHash: "unknown" },
                { id: 2, name: "runTest", module: "node:test", line: 682, column: 17, sourceHash: undefined },
            ],
            totalFrames: 3,
        };
        harness.gateway.push(stopped({ kind: "RUN_SCRIPT", module: "main", line: 3 }));
        const { threads } = await harness.body<{ threads: { id: number }[] }>("threads");
        const trace = await harness.body<{
            stackFrames: {
                source: { path?: string; name: string; presentationHint?: string };
                presentationHint?: string;
            }[];
        }>("stackTrace", {
            threadId: threads[0]?.id,
        });
        expect(trace.stackFrames[0]?.source).toEqual({
            name: "pricing.test.js",
            path: join(root, "tests", "pricing.test.js"),
        });
        expect(trace.stackFrames[1]?.source).toMatchObject({ name: "main.js" });
        expect(trace.stackFrames[0]).not.toHaveProperty("presentationHint");
        expect(trace.stackFrames[2]).toMatchObject({
            name: "runTest",
            presentationHint: "subtle",
            source: { name: "node:test.js", presentationHint: "deemphasize" },
        });
    });
});

describe("launch outcomes", () => {
    test("the first outcome wins, early outcomes wait for their reader, and an id-less launch settles nothing", async () => {
        const outcomes = new LaunchOutcomes();
        const first = { kind: "error", message: "first", durationMs: 0 } as const;
        expect(outcomes.settle("a", first)).toBe(true);
        expect(outcomes.settle("a", { ...first, message: "second" })).toBe(false);
        expect(await outcomes.expect("a")).toEqual(first);
        outcomes.forget("a");
        expect(outcomes.settle(undefined, first)).toBe(false);
    });
});
