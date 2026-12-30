import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { MppClient } from "mpp-client";
import { afterAll, beforeAll, describe, expect, test } from "vitest";
import { ClientDebugGateway } from "../../src/core/debug/client-debug-gateway.js";
import type { DapEvent, DapMessage, DapResponse } from "../../src/core/debug/dap-protocol.js";
import { MppDebugAdapterCore } from "../../src/core/debug/debug-adapter-core.js";
import { writeLocal } from "../../src/core/local.js";
import { serverIt } from "./support.js";

const PROJECT = "debug_shop";
const LIBRARY = "export function double(x) {\n    const y = x * 2;\n    return y;\n}\n";
const QUOTE =
    'import { double } from "procedures/pricing";\n' +
    'import args from "args";\n' +
    "const start = args.n;\n" +
    "const value = double(start);\n" +
    "return value + 1;\n";

class Driver {
    readonly messages: DapMessage[] = [];
    readonly core: MppDebugAdapterCore;
    readonly #waiters: (() => void)[] = [];
    #seq = 1;

    constructor(gateway: ClientDebugGateway) {
        this.core = new MppDebugAdapterCore(gateway, (message) => {
            this.messages.push(message);
            this.#waiters.splice(0).forEach((wake) => {
                wake();
            });
        });
    }

    async request<B>(command: string, args?: unknown): Promise<B> {
        const seq = this.#seq++;
        await this.core.handle({ seq, type: "request", command, ...(args === undefined ? {} : { arguments: args }) });
        const response = this.messages.find(
            (message): message is DapResponse => message.type === "response" && message.request_seq === seq,
        );
        expect(response?.success, `${command}: ${response?.message ?? "no response"}`).toBe(true);
        return response?.body as B;
    }

    async event(name: string, after = 0): Promise<DapEvent> {
        const deadline = Date.now() + 15_000;
        for (;;) {
            const found = this.messages
                .slice(after)
                .find((message): message is DapEvent => message.type === "event" && message.event === name);
            if (found !== undefined) {
                return found;
            }
            if (Date.now() > deadline) {
                throw new Error(`no ${name} event within 15 s`);
            }
            await new Promise<void>((resolve) => {
                this.#waiters.push(resolve);
                setTimeout(resolve, 200);
            });
        }
    }
}

const it = serverIt();
let root: string;
let opened: MppClient[];

beforeAll(async () => {
    const project = it.client.project(PROJECT);
    await project.create();
    await project.procedures().save({ name: "pricing", source: LIBRARY });
    await project.procedures().save({ name: "quote", source: QUOTE });
    root = mkdtempSync(join(tmpdir(), "mpp-vscode-debug-"));
    await writeLocal(root, "procedures/quote.js", new TextEncoder().encode(QUOTE));
    opened = [];
});

afterAll(async () => {
    await Promise.all(opened.map((client) => client.close()));
    rmSync(root, { recursive: true, force: true });
});

function gateway(): ClientDebugGateway {
    return new ClientDebugGateway(async (_, requestTimeoutMs) => {
        const client = await MppClient.connect(it.settings(requestTimeoutMs === undefined ? {} : { requestTimeoutMs }));
        opened.push(client);
        return client;
    });
}

describe("the debug adapter against a real server", () => {
    test("attach, stop at a breakpoint, inspect the paused run, continue and disconnect", async () => {
        const driver = new Driver(gateway());
        await driver.request("initialize", { linesStartAt1: true, columnsStartAt1: true, adapterID: "mpp" });
        await driver.request("attach", { connection: "it", project: PROJECT, root, kinds: ["CALL_PROCEDURE"] });
        await driver.event("initialized");
        const quotePath = join(root, "procedures", "quote.js");
        const { breakpoints } = await driver.request<{ breakpoints: { verified: boolean; line: number }[] }>(
            "setBreakpoints",
            { source: { path: quotePath }, breakpoints: [{ line: 4 }] },
        );
        expect(breakpoints).toMatchObject([{ verified: true, line: 4 }]);
        await driver.request("setExceptionBreakpoints", { filters: [] });
        await driver.request("configurationDone");

        const call = it.client.project(PROJECT).procedures().call("quote", { n: 5 });
        const stopped = await driver.event("stopped");
        const threadId = (stopped.body as { threadId: number; reason: string }).threadId;
        expect(stopped.body).toMatchObject({ reason: "breakpoint" });
        const { threads } = await driver.request<{ threads: { id: number }[] }>("threads");
        expect(threads.map((thread) => thread.id)).toEqual([threadId]);

        const { stackFrames } = await driver.request<{
            stackFrames: { id: number; line: number; source: { path?: string } }[];
        }>("stackTrace", { threadId, startFrame: 0, levels: 20 });
        const top = stackFrames[0];
        expect(top?.line).toBe(4);
        expect(top?.source.path).toBe(quotePath);
        const { scopes } = await driver.request<{ scopes: { variablesReference: number }[] }>("scopes", {
            frameId: top?.id,
        });
        const { variables } = await driver.request<{ variables: { name: string; value: string }[] }>("variables", {
            variablesReference: scopes[0]?.variablesReference,
        });
        expect(variables.find((variable) => variable.name === "start")?.value).toBe("5");
        const evaluated = await driver.request<{ result: string }>("evaluate", {
            expression: "start * 10",
            frameId: top?.id,
            context: "watch",
        });
        expect(evaluated.result).toBe("50");

        const before = driver.messages.length;
        await driver.request("stepIn", { threadId });
        const stepped = await driver.event("stopped", before);
        expect(stepped.body).toMatchObject({ reason: "step", threadId });
        const inner = await driver.request<{ stackFrames: { source: { sourceReference?: number } }[] }>("stackTrace", {
            threadId,
        });
        const reference = inner.stackFrames[0]?.source.sourceReference ?? 0;
        expect(reference).toBeGreaterThan(0);
        const library = await driver.request<{ content: string }>("source", { sourceReference: reference });
        expect(library.content).toBe(LIBRARY);

        await driver.request("continue", { threadId });
        expect((await call).value).toBe(11);
        const exited = await driver.event("thread", before);
        expect(exited.body).toMatchObject({ reason: "exited", threadId });

        await driver.request("disconnect", { terminateDebuggee: false });
        expect((await it.client.project(PROJECT).procedures().call("quote", { n: 1 })).value).toBe(3);
    });

    test("launch calls the procedure under the debugger and terminates when it returns", async () => {
        const driver = new Driver(gateway());
        await driver.request("initialize", {});
        await driver.request("launch", {
            connection: "it",
            project: PROJECT,
            root,
            procedureName: "quote",
            args: { n: 2 },
        });
        await driver.request("setBreakpoints", {
            source: { path: join(root, "procedures", "quote.js") },
            breakpoints: [{ line: 5, logMessage: "value is {value}" }],
        });
        await driver.request("configurationDone");
        const logged = await driver.event("output");
        expect(logged.body).toEqual({ category: "console", output: "value is 4\n" });
        await driver.event("terminated");
        const outputs = driver.messages
            .filter((message): message is DapEvent => message.type === "event" && message.event === "output")
            .map((message) => (message.body as { output: string }).output);
        expect(outputs.some((output) => output.includes("value:\n5"))).toBe(true);
    });
});
