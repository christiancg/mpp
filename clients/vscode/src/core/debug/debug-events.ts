import type { DebugStoppedEvent } from "mpp-client";
import type { Capabilities, OutputEventBody, StoppedEventBody } from "./dap-protocol.js";

export const THROWN_FILTER = "thrown";

export const CAPABILITIES: Capabilities = {
    supportsConfigurationDoneRequest: true,
    supportsConditionalBreakpoints: true,
    supportsHitConditionalBreakpoints: true,
    supportsLogPoints: true,
    supportsEvaluateForHovers: true,
    exceptionBreakpointFilters: [{ filter: THROWN_FILTER, label: "Thrown errors" }],
};

const STOP_REASONS: Readonly<Record<string, string>> = {
    debugger: "debugger statement",
};

export function threadName(event: DebugStoppedEvent): string {
    return `${event.procedureName} (${event.kind.toLowerCase()}, ${event.runId.slice(0, 8)})`;
}

export function stoppedBody(event: DebugStoppedEvent, threadId: number): StoppedEventBody {
    const exception =
        event.reason === "exception" ? `${event.exceptionName ?? "Error"}: ${event.exceptionMessage ?? ""}` : undefined;
    return {
        reason: STOP_REASONS[event.reason] ?? event.reason,
        threadId,
        allThreadsStopped: false,
        ...(exception === undefined ? {} : { description: exception, text: exception }),
        ...(event.breakpointIds.length === 0 ? {} : { hitBreakpointIds: event.breakpointIds }),
    };
}

export function stoppedNotes(event: DebugStoppedEvent): OutputEventBody[] {
    const notes: OutputEventBody[] = [];
    if (event.conditionError !== undefined) {
        notes.push({ category: "stderr", output: `breakpoint condition failed: ${event.conditionError}\n` });
    }
    if (event.holdsLocks) {
        notes.push({
            category: "important",
            output: `${event.procedureName} holds collection locks while it is paused; writes to them wait until it resumes\n`,
        });
    }
    return notes;
}

export function outputBody(category: string, text: string): OutputEventBody {
    return { category: category === "logpoint" ? "console" : "stdout", output: `${text}\n` };
}

export function messageOf(failure: unknown): string {
    return failure instanceof Error ? failure.message : String(failure);
}
