import { afterEach, describe, expect, test } from "vitest";
import { connectWith, type MppClient } from "../../src/client.js";
import {
    ConflictError,
    ConnectionLostError,
    type DebugEvent,
    DebugSessionEndedError,
    ForbiddenError,
    MppError,
    Project,
    UnavailableError,
} from "../../src/index.js";
import type { JsonObject } from "../../src/internal/values-codec.js";
import { FakeServer, type Session } from "../support/fake-server.js";
import { responses } from "../support/protocol-fixtures.js";
import { error, ok, RecordingChannel, recordingContext } from "../support/recording-channel.js";

const SESSION_ID = "9b2f6c1e-7d3a-4c55-8e21-0f4b8a6d2c11";
const RUN_ID = "3c9e2a41-58b7-4f0d-9a62-1e7d4b8c0f35";

let server: FakeServer | undefined;
let client: MppClient | undefined;

function fixture(name: string): JsonObject {
    const found = responses().find((candidate) => candidate.name === name);
    if (found === undefined) {
        throw new Error(`no fixture ${name}`);
    }
    return found.body.frame as JsonObject;
}

const REPLIES: Record<string, string> = {
    DEBUG_ATTACH: "ok.debug_attach",
    DEBUG_CONFIGURE: "ok.debug_configure",
    DEBUG_SET_BREAKPOINTS: "ok.debug_set_breakpoints",
    DEBUG_CONTROL: "ok.debug_control",
    DEBUG_STACK_TRACE: "ok.debug_stack_trace",
    DEBUG_SCOPES: "ok.debug_scopes",
    DEBUG_VARIABLES: "ok.debug_variables",
    DEBUG_EVALUATE: "ok.debug_evaluate",
    DEBUG_SOURCE: "ok.debug_source",
    DEBUG_DETACH: "ok.debug_detach",
};

type Override = (request: JsonObject, session: Session) => boolean;

async function start(override: Override = () => false): Promise<MppClient> {
    server = await FakeServer.start((request, session) => {
        if (override(request, session)) {
            return;
        }
        const reply = REPLIES[request.type as string];
        session.send(reply === undefined ? ok(request) : fixture(reply));
    });
    client = await connectWith({ hosts: server.hosts, poolSize: 1 }, {});
    return client;
}

function recorder(): { events: DebugEvent[]; ended: unknown[]; options: Parameters<Project["debug"]>[0] } {
    const events: DebugEvent[] = [];
    const ended: unknown[] = [];
    return {
        events,
        ended,
        options: {
            onEvent: (event) => {
                events.push(event);
            },
            onEnded: (reason) => {
                ended.push(reason ?? "detached");
            },
        },
    };
}

async function until(condition: () => boolean): Promise<void> {
    for (let tries = 0; tries < 200 && !condition(); tries++) {
        await new Promise((resolve) => setTimeout(resolve, 5));
    }
    expect(condition()).toBe(true);
}

function lastSession(): Session {
    const session = server?.sessions.at(-1);
    if (session === undefined) {
        throw new Error("no session");
    }
    return session;
}

afterEach(async () => {
    await client?.close();
    await server?.close();
    client = undefined;
    server = undefined;
});

describe("debug sessions", () => {
    test("attach opens a dedicated connection and decodes the session", async () => {
        const session = await (await start()).project("shop").debug({ kinds: ["CALL_PROCEDURE"], pauseOnThrow: true });
        expect(session.id).toBe(SESSION_ID);
        expect(session.project).toBe("shop");
        expect(session.nodes).toEqual(["10.0.0.1:9989", "10.0.0.2:9989"]);
        expect(session.isActive).toBe(true);
        expect(server?.sessions).toHaveLength(2);
        expect(lastSession().requests).toEqual([
            { type: "DEBUG_ATTACH", projectName: "shop", kinds: ["CALL_PROCEDURE"], pauseOnThrow: true },
        ]);
        expect(await session.configure({ kinds: ["TRIGGER"] })).toEqual(["local"]);
        expect(session.nodes).toEqual(["local"]);
    });

    test("every request decodes its reply", async () => {
        const session = await (await start()).project("shop").debug();
        const placed = await session.setBreakpoints("getOrder", [{ line: 12 }, { line: 99 }]);
        expect(placed).toEqual({
            procedureName: "getOrder",
            version: 3,
            sourceHash: "5a1bbe35a7b00cb3fafe71f3dbbbf5ca94feaa31a2e4beaa2b0b4667bf0d9b8f",
            breakpoints: [
                { id: 1, line: 12, verified: true, message: undefined },
                { id: 2, line: 99, verified: false, message: "No statement at or after line 99" },
            ],
            nodes: ["local"],
        });
        const trace = await session.stackTrace(RUN_ID);
        expect(trace.totalFrames).toBe(2);
        expect(trace.frames[0]).toEqual({
            id: 0,
            name: "total",
            module: "procedures/pricing",
            line: 4,
            column: 5,
            sourceHash: "5a1bbe35a7b00cb3fafe71f3dbbbf5ca94feaa31a2e4beaa2b0b4667bf0d9b8f",
        });
        expect(trace.frames[1]?.sourceHash).toBeUndefined();
        expect(await session.scopes(RUN_ID, 0)).toEqual([
            { name: "Local", variablesReference: 1, expensive: false },
            { name: "Module", variablesReference: 2, expensive: false },
        ]);
        const variables = await session.variables(RUN_ID, 1);
        expect(variables[1]).toEqual({
            name: "lines",
            value: "Array(2)",
            type: "Array",
            variablesReference: 4,
            namedVariables: 0,
            indexedVariables: 2,
        });
        expect(await session.evaluate(RUN_ID, 0, "order.total * 2")).toEqual({
            value: "42",
            valueType: "number",
            variablesReference: 0,
            indexedVariables: 0,
        });
        const source = await session.source(RUN_ID, "procedures/pricing");
        expect(source.module).toBe("procedures/pricing");
        expect(source.source).toContain("export function total");
        await session.control(RUN_ID, "STEP_OVER");
        await session.pause();
        expect(server?.requestsOfType("DEBUG_CONTROL").map((request) => request.runId ?? null)).toEqual([RUN_ID, null]);
    });

    test("missing reply fields decode to defaults", async () => {
        const session = await (
            await start((request, session) => {
                if (request.type === "DEBUG_ATTACH") {
                    return false;
                }
                session.send(ok(request, { frames: [{}], breakpoints: [{}], scopes: [{}], variables: [{}] }));
                return true;
            })
        )
            .project("shop")
            .debug();
        const placed = await session.setBreakpoints("p", []);
        expect(placed.version).toBe(-1);
        expect(placed.sourceHash).toBeUndefined();
        expect(placed.breakpoints).toEqual([{ id: 0, line: 0, verified: false, message: undefined }]);
        expect(await session.stackTrace(RUN_ID)).toEqual({
            frames: [{ id: 0, name: "", module: "", line: 0, column: 0, sourceHash: undefined }],
            totalFrames: 1,
        });
        expect(await session.scopes(RUN_ID, 0)).toEqual([{ name: "", variablesReference: 0, expensive: false }]);
        expect((await session.variables(RUN_ID, 1))[0]?.value).toBe("");
    });

    test("script breakpoints send the source and decode the script's hash", async () => {
        const script = 'import { it } from "node:test";\nit("works", () => {});\n';
        const session = await (
            await start((request, session) => {
                if (request.type !== "DEBUG_SET_BREAKPOINTS") {
                    return false;
                }
                session.send(
                    ok(request, {
                        message: "Breakpoints set",
                        scriptHash: "c41d",
                        breakpoints: [{ id: 4, line: 2, verified: true, message: null }],
                        nodes: ["local", "10.0.0.2:9989"],
                    }),
                );
                return true;
            })
        )
            .project("shop")
            .debug();
        const placed = await session.setScriptBreakpoints(script, [{ line: 2, condition: "x > 1" }]);
        expect(placed).toEqual({
            scriptHash: "c41d",
            breakpoints: [{ id: 4, line: 2, verified: true, message: undefined }],
            nodes: ["local", "10.0.0.2:9989"],
        });
        expect(session.nodes).toEqual(["local", "10.0.0.2:9989"]);
        expect(lastSession().requests.at(-1)).toEqual({
            type: "DEBUG_SET_BREAKPOINTS",
            sessionId: SESSION_ID,
            script,
            breakpoints: [{ line: 2, condition: "x > 1" }],
        });
        expect(await session.setScriptBreakpoints(script, [])).toMatchObject({ scriptHash: "c41d" });
    });

    test("events arrive in order with the session, even when they follow the reply at once", async () => {
        const stopped = fixture("frames.debug_stopped");
        const exception = fixture("frames.debug_stopped_exception");
        const { events, options } = recorder();
        const sessions: unknown[] = [];
        const session = await (
            await start((request, session) => {
                if (request.type !== "DEBUG_ATTACH") {
                    return false;
                }
                session.sendRaw(
                    [fixture("ok.debug_attach"), stopped, exception, { ...stopped, event: "unknown" }]
                        .map((frame) => `${JSON.stringify(frame)}\n`)
                        .join(""),
                );
                return true;
            })
        )
            .project("shop")
            .debug({
                ...options,
                onEvent: (event, owner) => {
                    sessions.push(owner);
                    void options?.onEvent?.(event, owner);
                },
            });
        await until(() => events.length === 2);
        expect(sessions).toEqual([session, session]);
        expect(events[0]).toEqual({
            event: "stopped",
            sessionId: SESSION_ID,
            runId: RUN_ID,
            node: "local",
            kind: "ENTRYPOINT",
            procedure: "getOrder",
            reason: "breakpoint",
            breakpointIds: [1],
            module: "procedures/getOrder",
            line: 12,
            column: 5,
            holdsLocks: false,
            exceptionName: undefined,
            exceptionMessage: undefined,
            conditionError: undefined,
        });
        expect(events[1]).toMatchObject({ reason: "exception", exceptionName: "TypeError", holdsLocks: true });
        for (const name of ["continued", "output", "ended", "released"]) {
            lastSession().send(fixture(`frames.debug_${name}`));
        }
        await until(() => events.length === 6);
        expect(events.slice(2)).toEqual([
            { event: "continued", sessionId: SESSION_ID, runId: RUN_ID },
            { event: "output", sessionId: SESSION_ID, runId: RUN_ID, category: "logpoint", text: "total is 42" },
            { event: "ended", sessionId: SESSION_ID, runId: RUN_ID, outcome: "ok" },
            { event: "released", sessionId: SESSION_ID, runId: RUN_ID, reason: "pauseLimit" },
        ]);
    });
});

describe("debug session lifecycle", () => {
    test("a throwing event handler does not stop later events", async () => {
        let seen = 0;
        await (await start()).project("shop").debug({
            onEvent: () => {
                seen++;
                throw new Error("handler failed");
            },
        });
        lastSession().send(fixture("frames.debug_continued"));
        lastSession().send(fixture("frames.debug_continued"));
        await until(() => seen === 2);
    });

    test("detach sends DEBUG_DETACH, closes the connection and ends the session once", async () => {
        const { ended, options } = recorder();
        const session = await (await start()).project("shop").debug(options);
        await session.detach();
        expect(lastSession().requests.map((request) => request.type)).toEqual([
            "DEBUG_ATTACH",
            "DEBUG_DETACH",
            "CLOSE_CONNECTION",
        ]);
        expect(session.isActive).toBe(false);
        await until(() => ended.length === 1);
        expect(ended).toEqual(["detached"]);
        await session[Symbol.asyncDispose]();
        expect(server?.requestsOfType("DEBUG_DETACH")).toHaveLength(1);
        await expect(session.stackTrace(RUN_ID)).rejects.toBeInstanceOf(ConnectionLostError);
    });

    test("the server ending the session reports DebugSessionEndedError and closes the connection", async () => {
        const { ended, events, options } = recorder();
        const session = await (await start()).project("shop").debug(options);
        lastSession().send(fixture("frames.debug_session_ended"));
        lastSession().send(fixture("frames.debug_continued"));
        await until(() => ended.length === 1);
        expect(ended[0]).toBeInstanceOf(DebugSessionEndedError);
        expect((ended[0] as MppError).rawCode).toBe("410-2");
        expect(events).toEqual([]);
        expect(session.isActive).toBe(false);
        await expect(session.scopes(RUN_ID, 0)).rejects.toBeInstanceOf(DebugSessionEndedError);
        await session.detach();
        expect(server?.requestsOfType("DEBUG_DETACH")).toEqual([]);
    });

    test("a lost connection ends the session with the cause", async () => {
        const { ended, options } = recorder();
        const session = await (await start()).project("shop").debug(options);
        lastSession().close();
        await until(() => ended.length === 1);
        expect(ended[0]).toBeInstanceOf(ConnectionLostError);
        expect(session.isActive).toBe(false);
    });

    test("refusals map to typed errors and a refused attach closes its connection", async () => {
        const project = (
            await start((request, session) => {
                const codes: Record<string, [string, string]> = {
                    DEBUG_SCOPES: ["ERROR", "409-25"],
                    DEBUG_EVALUATE: ["ERROR", "400-55"],
                };
                const refusal = codes[request.type as string];
                if (request.type === "DEBUG_ATTACH" && request.projectName === "locked") {
                    session.send(error(request, "FORBIDDEN", "403-7"));
                    return true;
                }
                if (request.type === "DEBUG_ATTACH" && request.projectName === "busy") {
                    session.send(error(request, "ERROR", "503-23"));
                    return true;
                }
                if (refusal !== undefined) {
                    session.send(error(request, refusal[0], refusal[1], "TypeError: boom"));
                    return true;
                }
                return false;
            })
        ).project("shop");
        const session = await project.debug();
        await expect(session.scopes(RUN_ID, 0)).rejects.toBeInstanceOf(ConflictError);
        await expect(session.evaluate(RUN_ID, 0, "x.boom")).rejects.toThrow("TypeError: boom (400-55)");
        await expect(client?.project("locked").debug()).rejects.toBeInstanceOf(ForbiddenError);
        await expect(client?.project("busy").debug()).rejects.toBeInstanceOf(UnavailableError);
        await until(() => server?.sessions.slice(2).every((candidate) => candidate.socket.closed) ?? false);
        expect(session.isActive).toBe(true);
    });

    test("closing the client ends every open session", async () => {
        const { ended, options } = recorder();
        const started = await start();
        const session = await started.project("shop").debug(options);
        await started.close();
        expect(session.isActive).toBe(false);
        await until(() => ended.length === 1);
        expect(ended).toEqual(["detached"]);
    });

    test("a session without handlers ignores events and its end", async () => {
        const session = await (await start()).project("shop").debug();
        lastSession().send(fixture("frames.debug_continued"));
        lastSession().close();
        await until(() => !session.isActive);
    });

    test("debugging needs a client connection", async () => {
        const project = new Project(recordingContext(new RecordingChannel()), "shop");
        await expect(project.debug()).rejects.toThrow(/debugging is not available here/);
    });
});
