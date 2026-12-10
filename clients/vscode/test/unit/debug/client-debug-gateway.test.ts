import type { DebugOptions, DebugSession, MppClient } from "mpp-client";
import { describe, expect, test } from "vitest";
import { ClientDebugGateway, UNBOUNDED_TIMEOUT_MS } from "../../../src/core/debug/client-debug-gateway.js";
import type { DebugListener } from "../../../src/core/debug/debug-gateway.js";

const CONFIGURATION = { request: "attach", connection: "local", project: "shop" } as const;

class Recorder {
    readonly calls: string[] = [];
    options: DebugOptions | undefined;
    attachFailure: Error | undefined;

    session(): DebugSession {
        const record =
            (name: string) =>
            (...args: unknown[]) => {
                this.calls.push(`${name}:${JSON.stringify(args)}`);
                return Promise.resolve(name === "detach" || name === "configure" ? undefined : { from: name });
            };
        return {
            configure: record("configure"),
            setBreakpoints: record("setBreakpoints"),
            setScriptBreakpoints: record("setScriptBreakpoints"),
            control: record("control"),
            pause: record("pause"),
            stackTrace: record("stackTrace"),
            scopes: record("scopes"),
            variables: record("variables"),
            evaluate: record("evaluate"),
            source: record("source"),
            detach: record("detach"),
        } as unknown as DebugSession;
    }

    open = (connection: string, timeout?: number): Promise<MppClient> => {
        this.calls.push(`open:${connection}:${timeout ?? "default"}`);
        const client = {
            project: (project: string) => ({
                debug: (options: DebugOptions) => {
                    this.calls.push(`debug:${project}:${JSON.stringify(options)}`);
                    this.options = options;
                    return this.attachFailure === undefined
                        ? Promise.resolve(this.session())
                        : Promise.reject(this.attachFailure);
                },
                runScript: (source: string, ...rest: unknown[]) => {
                    this.calls.push(`runScript:${project}:${source}:${JSON.stringify(rest)}`);
                    return Promise.resolve({ value: 2 });
                },
                procedures: () => ({
                    call: (name: string, args: unknown) => {
                        this.calls.push(`call:${project}:${name}:${JSON.stringify(args)}`);
                        return Promise.resolve({ value: 1 });
                    },
                }),
            }),
            close: () => {
                this.calls.push(`close:${connection}`);
                return Promise.resolve();
            },
        };
        return Promise.resolve(client as unknown as MppClient);
    };
}

function listener(seen: unknown[]): DebugListener {
    return {
        event: (event) => {
            seen.push(event);
        },
        ended: (reason) => {
            seen.push(reason ?? "ended");
        },
    };
}

describe("the client debug gateway", () => {
    test("attach opens a client, forwards the settings and the session's events", async () => {
        const recorder = new Recorder();
        const gateway = new ClientDebugGateway(recorder.open);
        const seen: unknown[] = [];
        await gateway.attach({ ...CONFIGURATION, kinds: ["TRIGGER"], pauseOnThrow: true }, listener(seen));
        expect(recorder.calls).toEqual(["open:local:default", 'debug:shop:{"kinds":["TRIGGER"],"pauseOnThrow":true}']);
        void recorder.options?.onEvent?.({ event: "continued", sessionId: "s", runId: "r" }, recorder.session());
        void recorder.options?.onEnded?.(undefined);
        expect(seen).toEqual([{ event: "continued", sessionId: "s", runId: "r" }, "ended"]);
    });

    test("every request goes to the session", async () => {
        const recorder = new Recorder();
        const gateway = new ClientDebugGateway(recorder.open);
        await gateway.attach(CONFIGURATION, listener([]));
        await gateway.configure({ pauseOnThrow: false });
        expect(await gateway.setBreakpoints("quote", [{ line: 1 }])).toEqual({ from: "setBreakpoints" });
        expect(await gateway.setScriptBreakpoints("it();", [{ line: 1 }])).toEqual({ from: "setScriptBreakpoints" });
        await gateway.control("r", "CONTINUE");
        await gateway.pause();
        await gateway.stackTrace("r", { levels: 1 });
        await gateway.scopes("r", 0);
        await gateway.variables("r", 3, {});
        await gateway.evaluate("r", 0, "x");
        await gateway.source("r", "procedures/quote");
        expect(recorder.calls.slice(2).map((call) => call.split(":")[0])).toEqual([
            "configure",
            "setBreakpoints",
            "setScriptBreakpoints",
            "control",
            "pause",
            "stackTrace",
            "scopes",
            "variables",
            "evaluate",
            "source",
        ]);
    });

    test("call uses a client without a request timeout and closes it", async () => {
        const recorder = new Recorder();
        const gateway = new ClientDebugGateway(recorder.open);
        await expect(gateway.call("quote", {})).rejects.toThrow(/not attached/);
        await gateway.attach(CONFIGURATION, listener([]));
        expect(await gateway.call("quote", { at: "#geo(1,2)" })).toEqual({ value: 1 });
        expect(recorder.calls.slice(2)).toEqual([
            `open:local:${UNBOUNDED_TIMEOUT_MS}`,
            'call:shop:quote:{"at":{"lat":1,"lng":2}}',
            "close:local",
        ]);
    });

    test("runScript runs the test file on a client without a request timeout, with or without arguments", async () => {
        const recorder = new Recorder();
        const gateway = new ClientDebugGateway(recorder.open);
        await expect(gateway.runScript("it();", undefined)).rejects.toThrow(/not attached/);
        await gateway.attach(CONFIGURATION, listener([]));
        expect(await gateway.runScript("it();", undefined)).toEqual({ value: 2 });
        await gateway.runScript("it();", { testNamePatterns: ["^a$"] });
        expect(recorder.calls.slice(2)).toEqual([
            `open:local:${UNBOUNDED_TIMEOUT_MS}`,
            "runScript:shop:it();:[]",
            "close:local",
            `open:local:${UNBOUNDED_TIMEOUT_MS}`,
            'runScript:shop:it();:[{"testNamePatterns":["^a$"]}]',
            "close:local",
        ]);
    });

    test("detach ends the session and closes its client once", async () => {
        const recorder = new Recorder();
        const gateway = new ClientDebugGateway(recorder.open);
        await gateway.attach(CONFIGURATION, listener([]));
        await gateway.detach();
        await gateway.detach();
        expect(recorder.calls.slice(2)).toEqual(["detach:[]", "close:local"]);
        await expect(gateway.pause()).rejects.toThrow(/not attached/);
    });

    test("a refused attach closes the client it opened", async () => {
        const recorder = new Recorder();
        recorder.attachFailure = new Error("403-7");
        const gateway = new ClientDebugGateway(recorder.open);
        await expect(gateway.attach(CONFIGURATION, listener([]))).rejects.toThrow("403-7");
        expect(recorder.calls.at(-1)).toBe("close:local");
    });
});
