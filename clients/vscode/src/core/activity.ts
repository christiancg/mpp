import type { Document } from "mpp-client";

export const ACTIVITY_LIMIT = 100;
export const RUN_STARTED_FIELD = "startedAt";

export interface RunRow {
    readonly runId: string;
    readonly kind: string;
    readonly name: string;
    readonly outcome: string;
    readonly startedAt: number;
    readonly durationMs: number;
    readonly collection: string | undefined;
    readonly event: string | undefined;
    readonly username: string | undefined;
    readonly errorName: string | undefined;
    readonly errorMessage: string | undefined;
    readonly stack: readonly string[];
    readonly logs: readonly string[];
}

function text(row: Document, key: string): string | undefined {
    const value = row[key];
    return typeof value === "string" ? value : undefined;
}

function count(row: Document, key: string): number {
    const value = row[key];
    return typeof value === "number" ? value : 0;
}

function lines(row: Document, key: string): string[] {
    const value = row[key];
    return Array.isArray(value) ? value.filter((line): line is string => typeof line === "string") : [];
}

export function runRowOf(row: Document): RunRow {
    return {
        runId: text(row, "runId") ?? text(row, "_id") ?? "",
        kind: text(row, "kind") ?? "RUN",
        name: text(row, "name") ?? text(row, "procedureName") ?? "",
        outcome: text(row, "outcome") ?? "unknown",
        startedAt: count(row, RUN_STARTED_FIELD),
        durationMs: count(row, "durationMs"),
        collection: text(row, "collection"),
        event: text(row, "event"),
        username: text(row, "username"),
        errorName: text(row, "errorName"),
        errorMessage: text(row, "errorMessage"),
        stack: lines(row, "stack"),
        logs: lines(row, "logs"),
    };
}

export function runLabel(row: RunRow): string {
    return `${row.kind} ${row.name}`.trim();
}

export function runDescription(row: RunRow): string {
    const time = row.startedAt > 0 ? new Date(row.startedAt).toTimeString().slice(0, 8) : "";
    return [row.outcome, `${row.durationMs} ms`, time].filter((part) => part !== "").join(" · ");
}

export function runFailed(row: RunRow): boolean {
    return row.errorName !== undefined || row.errorMessage !== undefined;
}

export function runDetails(row: RunRow): string {
    const context = [
        row.collection === undefined ? undefined : `collection ${row.collection}`,
        row.event === undefined ? undefined : `event ${row.event}`,
        row.username === undefined ? undefined : `user ${row.username}`,
    ].filter((part): part is string => part !== undefined);
    const error = runFailed(row) ? [`${row.errorName ?? "Error"}: ${row.errorMessage ?? ""}`, ...row.stack] : [];
    const logs = row.logs.length > 0 ? ["logs:", ...row.logs.map((line) => `  ${line}`)] : [];
    return [`${runLabel(row)} (${runDescription(row)}) ${row.runId}`, ...context, ...error, ...logs].join("\n");
}
