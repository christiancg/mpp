import { existsSync, mkdtempSync, rmSync, symlinkSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, test } from "vitest";
import { CAPABILITIES } from "../../../src/core/debug/debug-events.js";
import { OTHER_SESSION_MESSAGE } from "../../../src/core/debug/debug-adapter-core.js";
import { STALE_BREAKPOINT_MESSAGE } from "../../../src/core/debug/source-map.js";
import { writeLocal } from "../../../src/core/local.js";
import { sha256 } from "../../../src/core/state.js";
import { AdapterHarness, stopped } from "./fake-gateway.js";

const QUOTE = "const value = 1;\nreturn value;\n";
const QUOTE_HASH = sha256(new TextEncoder().encode(QUOTE));

let root: string;
let harness: AdapterHarness;

async function attached(extra: Record<string, unknown> = {}): Promise<AdapterHarness> {
    await harness.body("initialize", { linesStartAt1: true, columnsStartAt1: true });
    await harness.body("attach", { connection: "local", project: "shop", root, ...extra });
    return harness;
}

async function pausedThread(): Promise<number> {
    harness.gateway.push(stopped());
    const { threads } = await harness.body<{ threads: { id: number }[] }>("threads");
    return threads[0]?.id ?? -1;
}

beforeEach(async () => {
    root = mkdtempSync(join(tmpdir(), "mpp-debug-unit-"));
    await writeLocal(root, "procedures/quote.js", new TextEncoder().encode(QUOTE));
    harness = new AdapterHarness();
});

afterEach(() => {
    rmSync(root, { recursive: true, force: true });
});

describe("the debug adapter lifecycle", () => {
    test("initialize answers the capabilities and attach sends initialized after its response", async () => {
        expect(await harness.body("initialize", {})).toEqual(CAPABILITIES);
        await harness.body("attach", { connection: "local", project: "shop", kinds: ["CALL_PROCEDURE"] });
        expect(harness.gateway.configuration).toMatchObject({ request: "attach", project: "shop" });
        const kinds = harness.sent.map((message) => (message.type === "event" ? message.event : message.command));
        expect(kinds).toEqual(["initialize", "attach", "initialized"]);
        await harness.body("configurationDone");
        expect(harness.gateway.calls).toEqual(["attach"]);
    });

    test("a configuration without a connection, project or launch procedure is refused", async () => {
        expect((await harness.request("attach", { project: "shop" })).message).toMatch(/connection and a project/);
        expect((await harness.request("launch", { connection: "c", project: "shop" })).message).toMatch(/procedure/);
        harness.gateway.attachFailure = new Error("403-7 disabled");
        const refused = await harness.request("attach", { connection: "c", project: "shop" });
        expect(refused.success).toBe(false);
        expect(refused.message).toBe("403-7 disabled");
        expect(harness.events("initialized")).toEqual([]);
    });

    test("an unknown request fails and a request without arguments still runs", async () => {
        expect((await harness.request("restartFrame")).message).toBe("restartFrame is not supported");
        expect(await harness.body("threads")).toEqual({ threads: [] });
    });

    test("the session ending on the server terminates once, with its reason", async () => {
        await attached();
        harness.gateway.listener?.ended(new Error("The debug session ended (410-2)"));
        harness.gateway.listener?.ended(undefined);
        expect(harness.events("output")).toEqual([
            {
                event: "output",
                body: { category: "stderr", output: "the debug session ended: The debug session ended (410-2)\n" },
            },
        ]);
        expect(harness.events("terminated")).toHaveLength(1);
    });

    test("disconnect detaches and the end that follows sends nothing", async () => {
        await attached();
        await harness.body("disconnect", { terminateDebuggee: false });
        harness.gateway.listener?.ended(undefined);
        expect(harness.gateway.calls).toEqual(["attach", "detach"]);
        expect(harness.events("terminated")).toEqual([]);
    });

    test("launch calls the procedure after configurationDone, prints the result and terminates", async () => {
        await harness.body("launch", { connection: "local", project: "shop", procedureName: "quote", args: { n: 5 } });
        await harness.body("configurationDone");
        await new Promise((resolve) => setTimeout(resolve, 10));
        expect(harness.gateway.calls).toEqual(["attach", 'call:quote:{"n":5}', "detach"]);
        const [printed] = harness.events("output");
        expect(printed?.body).toMatchObject({ category: "console" });
        expect(JSON.stringify(printed?.body)).toContain("value:\\n11");
        expect(harness.events("terminated")).toHaveLength(1);
    });

    test("a failed launch call prints its error, and a launch without args sends an empty object", async () => {
        harness.gateway.result = new Error("Script execution failed (400-9)");
        await harness.body("launch", { connection: "local", project: "shop", procedureName: "quote" });
        await harness.body("configurationDone");
        await new Promise((resolve) => setTimeout(resolve, 10));
        expect(harness.gateway.calls).toContain("call:quote:{}");
        expect(harness.events("output")[0]?.body).toEqual({
            category: "stderr",
            output: "quote failed: Script execution failed (400-9)\n",
        });
        expect(harness.events("terminated")).toHaveLength(1);
    });

    test("a launch whose detach fails still terminates after printing the result", async () => {
        harness.gateway.detachFailure = new Error("connection lost");
        await harness.body("launch", { connection: "local", project: "shop", procedureName: "quote" });
        await harness.body("configurationDone");
        await new Promise((resolve) => setTimeout(resolve, 10));
        expect(harness.events().map((event) => event.event)).toEqual(["initialized", "output", "terminated"]);
    });

    test("a launch whose session ended first prints the result after the termination", async () => {
        await harness.body("launch", { connection: "local", project: "shop", procedureName: "quote" });
        harness.gateway.listener?.ended(new Error("shutting down"));
        await harness.body("configurationDone");
        await new Promise((resolve) => setTimeout(resolve, 10));
        expect(harness.events().map((event) => event.event)).toEqual(["initialized", "output", "terminated", "output"]);
        expect(harness.gateway.calls).not.toContain("detach");
    });
});

describe("breakpoints and settings", () => {
    test("breakpoints on a mirror procedure are sent with their conditions and verified against the local hash", async () => {
        await attached();
        harness.gateway.placed = (procedure, sent) => ({
            procedureName: procedure,
            version: 2,
            sourceHash: QUOTE_HASH,
            breakpoints: sent.map((breakpoint, index) => ({
                id: index + 10,
                line: breakpoint.line,
                verified: index === 0,
                message: index === 0 ? undefined : "No statement at or after line 99",
            })),
            nodeIds: ["local"],
        });
        const source = { path: join(root, "procedures", "quote.js") };
        const { breakpoints } = await harness.body<{ breakpoints: unknown[] }>("setBreakpoints", {
            source,
            breakpoints: [
                { line: 1, condition: "value > 0", hitCondition: ">= 2", logMessage: "v={value}" },
                { line: 99 },
            ],
        });
        expect(harness.gateway.breakpoints).toEqual([
            { line: 1, condition: "value > 0", hitCondition: ">= 2", logMessage: "v={value}" },
            { line: 99 },
        ]);
        expect(harness.gateway.calls).toContain("setBreakpoints:quote");
        expect(breakpoints).toEqual([
            { id: 10, verified: true, line: 1, source },
            { id: 11, verified: false, line: 99, source, message: "No statement at or after line 99" },
        ]);
    });

    test("a local file that differs from the server's leaves every breakpoint unverified", async () => {
        await attached();
        harness.gateway.placed = (procedure) => ({
            procedureName: procedure,
            version: 2,
            sourceHash: "another",
            breakpoints: [{ id: 1, line: 1, verified: true, message: undefined }],
            nodeIds: [],
        });
        const { breakpoints } = await harness.body<{ breakpoints: unknown[] }>("setBreakpoints", {
            source: { path: join(root, "procedures", "quote.js") },
            breakpoints: [{ line: 1 }],
        });
        expect(breakpoints).toMatchObject([{ id: 1, verified: false, message: STALE_BREAKPOINT_MESSAGE }]);
    });

    test("a breakpoint in the server's copy of a procedure of the session's project is placed and verified", async () => {
        await attached();
        const { breakpoints } = await harness.body<{ breakpoints: unknown[] }>("setBreakpoints", {
            source: { path: "mpp-remote:/local/shop/procedures/quote.js" },
            breakpoints: [{ line: 1 }],
        });
        expect(breakpoints).toMatchObject([{ verified: true, line: 1 }]);
    });

    test("a breakpoint in a server document of another project stays unverified", async () => {
        await attached();
        const { breakpoints } = await harness.body<{ breakpoints: unknown[] }>("setBreakpoints", {
            source: { path: "mpp-remote:/local/other/procedures/quote.js" },
            breakpoints: [{ line: 1 }],
        });
        expect(breakpoints).toMatchObject([{ verified: false, message: OTHER_SESSION_MESSAGE }]);
    });

    test("a file that is not a mirror procedure gets unverified breakpoints without a request", async () => {
        await attached();
        const outside = await harness.body<{ breakpoints: unknown[] }>("setBreakpoints", {
            source: { path: join(root, "files", "app.js") },
            breakpoints: [{ line: 3 }],
        });
        expect(outside.breakpoints).toMatchObject([{ verified: false, line: 3 }]);
        const nameless = await harness.body<{ breakpoints: unknown[] }>("setBreakpoints", { source: { name: "x" } });
        expect(nameless.breakpoints).toEqual([]);
        expect(harness.gateway.calls).toEqual(["attach"]);
    });

    test("a mirror reached through a link maps the paths of its real folder", async () => {
        const link = `${root}-link`;
        symlinkSync(root, link, "junction");
        try {
            await attached({ root: link });
            const { breakpoints } = await harness.body<{ breakpoints: unknown[] }>("setBreakpoints", {
                source: { path: join(root, "procedures", "quote.js") },
                breakpoints: [{ line: 1 }],
            });
            expect(harness.gateway.calls).toContain("setBreakpoints:quote");
            expect(breakpoints).toMatchObject([{ verified: true }]);
        } finally {
            rmSync(link, { force: true });
        }
    });

    test("a path in another letter case maps on a file system that ignores case", async (context) => {
        const shouted = join(root, "PROCEDURES", "QUOTE.JS");
        context.skip(!existsSync(shouted), "this file system tells letter cases apart");
        await attached();
        await harness.body("setBreakpoints", { source: { path: shouted }, breakpoints: [{ line: 1 }] });
        expect(harness.gateway.calls).toContain("setBreakpoints:quote");
    });

    test("without a root, a procedures/<name>.js path still maps, and 0-based lines are shifted", async () => {
        await harness.body("initialize", { linesStartAt1: false, columnsStartAt1: false });
        await harness.body("attach", { connection: "local", project: "shop" });
        const { breakpoints } = await harness.body<{ breakpoints: { line: number }[] }>("setBreakpoints", {
            source: { path: "/somewhere/procedures/quote.js" },
            breakpoints: [{ line: 3 }],
        });
        expect(harness.gateway.breakpoints).toEqual([{ line: 4 }]);
        expect(breakpoints[0]?.line).toBe(3);
        const threadId = await pausedThread();
        const { stackFrames } = await harness.body<{
            stackFrames: { line: number; column: number; source: unknown }[];
        }>("stackTrace", { threadId });
        expect(stackFrames[0]).toMatchObject({ line: 3, column: 0, source: { name: "procedures/quote.js" } });
    });

    test("exception breakpoints configure pauseOnThrow with the configured kinds", async () => {
        await attached({ kinds: ["ENTRYPOINT"] });
        await harness.body("setExceptionBreakpoints", { filters: ["thrown"] });
        expect(harness.gateway.settings).toEqual({ pauseOnThrow: true, kinds: ["ENTRYPOINT"] });
        await harness.body("setExceptionBreakpoints", { filters: [] });
        expect(harness.gateway.settings).toEqual({ pauseOnThrow: false, kinds: ["ENTRYPOINT"] });
    });

    test("pauseOnThrow in the configuration keeps pausing without the filter", async () => {
        await attached({ pauseOnThrow: true });
        await harness.body("setExceptionBreakpoints", { filters: [] });
        expect(harness.gateway.settings).toEqual({ pauseOnThrow: true });
    });
});
