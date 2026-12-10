import { DebugSession, type Operation } from "../../src/index.js";
import type { DebugTransport } from "../../src/internal/debug-channel.js";
import { DebugRequestEncoder } from "../../src/internal/debug-request-encoder.js";
import type { JsonObject } from "../../src/internal/values-codec.js";
import type { RecordingChannel } from "../support/recording-channel.js";
import type { FixtureCall, Recorder } from "./recorder.js";

const SESSION_ID = "9b2f6c1e-7d3a-4c55-8e21-0f4b8a6d2c11";
const RUN_ID = "3c9e2a41-58b7-4f0d-9a62-1e7d4b8c0f35";
const ENCODER = new DebugRequestEncoder();
const SCRIPT = 'import args from "args";\nconst total = args.qty * 2;\nreturn total;\n';

function transport(channel: RecordingChannel): DebugTransport {
    const send = (frame: JsonObject): Promise<JsonObject> => channel.send(frame.type as Operation, frame);
    return {
        isOpen: true,
        request: send,
        detach: async (frame) => {
            await send(frame);
        },
    };
}

function debugged(call: (session: DebugSession) => Promise<unknown>): FixtureCall {
    return (r: Recorder) => call(new DebugSession(transport(r.channel), ENCODER, "shop", SESSION_ID, []));
}

export function addDebugCases(cases: Map<string, FixtureCall>): void {
    cases.set("debugging.attach", (r) =>
        r.raw(ENCODER.attach("shop", { kinds: ["CALL_PROCEDURE", "ENTRYPOINT"], pauseOnThrow: false })),
    );
    cases.set("debugging.attach_all", (r) => r.raw(ENCODER.attach("shop", {})));
    cases.set(
        "debugging.configure",
        debugged((s) => s.configure({ kinds: ["TRIGGER"], pauseOnThrow: true })),
    );
    cases.set(
        "debugging.set_breakpoints",
        debugged((s) =>
            s.setBreakpoints("getOrder", [
                { line: 12 },
                { line: 20, condition: "args.pathParams.id === 'o1'", hitCondition: ">= 2" },
                { line: 31, logMessage: "total is {order.total}" },
            ]),
        ),
    );
    cases.set(
        "debugging.clear_breakpoints",
        debugged((s) => s.setBreakpoints("getOrder", [])),
    );
    cases.set(
        "debugging.set_script_breakpoints",
        debugged((s) => s.setScriptBreakpoints(SCRIPT, [{ line: 2 }, { line: 3, condition: "total > 10" }])),
    );
    cases.set(
        "debugging.continue",
        debugged((s) => s.control(RUN_ID, "CONTINUE")),
    );
    cases.set(
        "debugging.step_over",
        debugged((s) => s.control(RUN_ID, "STEP_OVER")),
    );
    cases.set(
        "debugging.step_into",
        debugged((s) => s.control(RUN_ID, "STEP_INTO")),
    );
    cases.set(
        "debugging.step_out",
        debugged((s) => s.control(RUN_ID, "STEP_OUT")),
    );
    cases.set(
        "debugging.release",
        debugged((s) => s.control(RUN_ID, "RELEASE")),
    );
    cases.set(
        "debugging.pause_run",
        debugged((s) => s.control(RUN_ID, "PAUSE")),
    );
    cases.set(
        "debugging.pause_session",
        debugged((s) => s.pause()),
    );
    cases.set(
        "debugging.stack_trace",
        debugged((s) => s.stackTrace(RUN_ID, { startFrame: 0, levels: 20 })),
    );
    cases.set(
        "debugging.scopes",
        debugged((s) => s.scopes(RUN_ID, 0)),
    );
    cases.set(
        "debugging.variables",
        debugged((s) => s.variables(RUN_ID, 1)),
    );
    cases.set(
        "debugging.variables_page",
        debugged((s) => s.variables(RUN_ID, 3, { filter: "indexed", start: 100, count: 100 })),
    );
    cases.set(
        "debugging.evaluate",
        debugged((s) => s.evaluate(RUN_ID, 0, "order.total * 2")),
    );
    cases.set(
        "debugging.source",
        debugged((s) => s.source(RUN_ID, "procedures/pricing")),
    );
    cases.set(
        "debugging.detach",
        debugged((s) => s.detach()),
    );
}
