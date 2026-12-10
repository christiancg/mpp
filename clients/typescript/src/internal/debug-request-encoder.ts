import type {
    DebugAction,
    DebugBreakpoint,
    DebugSettings,
    StackTraceOptions,
    VariablesOptions,
} from "../debug/types.js";
import { request } from "./request-encoder.js";
import type { Json, JsonObject } from "./values-codec.js";

function optional(field: string, value: Json | undefined): JsonObject {
    return value === undefined ? {} : { [field]: value };
}

function settings(chosen: DebugSettings): JsonObject {
    return {
        ...optional("kinds", chosen.kinds === undefined ? undefined : [...chosen.kinds]),
        ...optional("pauseOnThrow", chosen.pauseOnThrow),
    };
}

function breakpoint(placed: DebugBreakpoint): JsonObject {
    return {
        line: placed.line,
        ...optional("condition", placed.condition),
        ...optional("hitCondition", placed.hitCondition),
        ...optional("logMessage", placed.logMessage),
    };
}

function session(type: string, sessionId: string): JsonObject {
    return { ...request(type), sessionId };
}

function run(type: string, sessionId: string, runId: string): JsonObject {
    return { ...session(type, sessionId), runId };
}

export class DebugRequestEncoder {
    attach(project: string, chosen: DebugSettings): JsonObject {
        return { ...request("DEBUG_ATTACH", project), ...settings(chosen) };
    }

    configure(sessionId: string, chosen: DebugSettings): JsonObject {
        return { ...session("DEBUG_CONFIGURE", sessionId), ...settings(chosen) };
    }

    setBreakpoints(sessionId: string, procedureName: string, breakpoints: readonly DebugBreakpoint[]): JsonObject {
        return {
            ...session("DEBUG_SET_BREAKPOINTS", sessionId),
            procedureName,
            breakpoints: breakpoints.map(breakpoint),
        };
    }

    setScriptBreakpoints(sessionId: string, script: string, breakpoints: readonly DebugBreakpoint[]): JsonObject {
        return {
            ...session("DEBUG_SET_BREAKPOINTS", sessionId),
            script,
            breakpoints: breakpoints.map(breakpoint),
        };
    }

    control(sessionId: string, runId: string | undefined, action: DebugAction): JsonObject {
        return { ...session("DEBUG_CONTROL", sessionId), ...optional("runId", runId), action };
    }

    stackTrace(sessionId: string, runId: string, options: StackTraceOptions): JsonObject {
        return {
            ...run("DEBUG_STACK_TRACE", sessionId, runId),
            startFrame: options.startFrame ?? 0,
            levels: options.levels ?? 0,
        };
    }

    scopes(sessionId: string, runId: string, frameId: number): JsonObject {
        return { ...run("DEBUG_SCOPES", sessionId, runId), frameId };
    }

    variables(sessionId: string, runId: string, variablesReference: number, options: VariablesOptions): JsonObject {
        return {
            ...run("DEBUG_VARIABLES", sessionId, runId),
            variablesReference,
            ...optional("filter", options.filter),
            ...optional("start", options.start),
            ...optional("count", options.count),
        };
    }

    evaluate(sessionId: string, runId: string, frameId: number, expression: string): JsonObject {
        return { ...run("DEBUG_EVALUATE", sessionId, runId), frameId, expression };
    }

    source(sessionId: string, runId: string, module: string): JsonObject {
        return { ...run("DEBUG_SOURCE", sessionId, runId), module };
    }

    detach(sessionId: string): JsonObject {
        return session("DEBUG_DETACH", sessionId);
    }
}
