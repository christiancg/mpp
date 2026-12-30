import type {
    BreakpointsPlaced,
    DebugEvent,
    DebugFrame,
    DebugScope,
    DebugSource,
    DebugVariable,
    EvaluateResult,
    PlacedBreakpoint,
    ScriptBreakpointsSet,
    StackTrace,
} from "../debug/types.js";
import { booleanOf, numberOf, strings, textOf } from "./response-decoder.js";
import type { Json, JsonObject } from "./values-codec.js";

function isObject(node: Json | undefined): node is JsonObject {
    return typeof node === "object" && node !== null && !Array.isArray(node);
}

function objects(frame: JsonObject, field: string): JsonObject[] {
    const node = frame[field];
    return Array.isArray(node) ? node.filter(isObject) : [];
}

function text(frame: JsonObject, field: string): string {
    return textOf(frame[field]) ?? "";
}

function optionalText(frame: JsonObject, field: string): string | undefined {
    return textOf(frame[field]);
}

function whole(frame: JsonObject, field: string): number {
    return numberOf(frame[field]) ?? 0;
}

function numbers(node: Json | undefined): number[] {
    return Array.isArray(node) ? node.filter((item): item is number => typeof item === "number") : [];
}

export function nodesOf(reply: JsonObject): string[] {
    return strings(reply.nodes);
}

function placed(row: JsonObject): PlacedBreakpoint {
    return {
        id: whole(row, "id"),
        line: whole(row, "line"),
        verified: booleanOf(row.verified, false),
        message: optionalText(row, "message"),
    };
}

export function breakpointsPlaced(reply: JsonObject): BreakpointsPlaced {
    return {
        procedureName: text(reply, "procedureName"),
        version: numberOf(reply.version) ?? -1,
        sourceHash: optionalText(reply, "sourceHash"),
        breakpoints: objects(reply, "breakpoints").map(placed),
        nodes: nodesOf(reply),
    };
}

export function scriptBreakpointsSet(reply: JsonObject): ScriptBreakpointsSet {
    return {
        sourceHash: text(reply, "sourceHash"),
        breakpoints: objects(reply, "breakpoints").map(placed),
        nodes: nodesOf(reply),
    };
}

function frame(row: JsonObject): DebugFrame {
    return {
        id: whole(row, "id"),
        name: text(row, "name"),
        module: text(row, "module"),
        line: whole(row, "line"),
        column: whole(row, "column"),
        sourceHash: optionalText(row, "sourceHash"),
    };
}

export function stackTrace(reply: JsonObject): StackTrace {
    const frames = objects(reply, "frames").map(frame);
    return { frames, totalFrames: numberOf(reply.totalFrames) ?? frames.length };
}

export function scopes(reply: JsonObject): DebugScope[] {
    return objects(reply, "scopes").map((row) => ({
        name: text(row, "name"),
        variablesReference: whole(row, "variablesReference"),
        expensive: booleanOf(row.expensive, false),
    }));
}

export function variables(reply: JsonObject): DebugVariable[] {
    return objects(reply, "variables").map((row) => ({
        name: text(row, "name"),
        value: text(row, "value"),
        type: text(row, "type"),
        variablesReference: whole(row, "variablesReference"),
        namedVariables: whole(row, "namedVariables"),
        indexedVariables: whole(row, "indexedVariables"),
    }));
}

export function evaluated(reply: JsonObject): EvaluateResult {
    return {
        value: text(reply, "value"),
        valueType: text(reply, "valueType"),
        variablesReference: whole(reply, "variablesReference"),
        indexedVariables: whole(reply, "indexedVariables"),
    };
}

export function source(reply: JsonObject): DebugSource {
    return {
        module: text(reply, "module"),
        source: text(reply, "source"),
        sourceHash: optionalText(reply, "sourceHash"),
    };
}

function stopped(push: JsonObject, sessionId: string, runId: string): DebugEvent {
    return {
        event: "stopped",
        sessionId,
        runId,
        node: text(push, "node"),
        kind: text(push, "kind"),
        procedureName: text(push, "procedureName"),
        reason: text(push, "reason"),
        breakpointIds: numbers(push.breakpointIds),
        module: text(push, "module"),
        line: whole(push, "line"),
        column: whole(push, "column"),
        holdsLocks: booleanOf(push.holdsLocks, false),
        exceptionName: optionalText(push, "exceptionName"),
        exceptionMessage: optionalText(push, "exceptionMessage"),
        conditionError: optionalText(push, "conditionError"),
    };
}

export function debugEvent(push: JsonObject): DebugEvent | undefined {
    const sessionId = text(push, "sessionId");
    const runId = text(push, "runId");
    switch (push.event) {
        case "stopped":
            return stopped(push, sessionId, runId);
        case "continued":
            return { event: "continued", sessionId, runId };
        case "output":
            return { event: "output", sessionId, runId, category: text(push, "category"), text: text(push, "text") };
        case "ended":
            return { event: "ended", sessionId, runId, outcome: text(push, "outcome") };
        case "released":
            return { event: "released", sessionId, runId, reason: text(push, "reason") };
        default:
            return undefined;
    }
}
