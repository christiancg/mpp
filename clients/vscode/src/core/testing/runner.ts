import type { Document, ScriptResult } from "mpp-client";
import { fullName, namePattern, readReport, TestStatus, type TestEntry, type TestReport } from "./report.js";

export interface TestSelection {
    readonly path: readonly string[];
    readonly withChildren: boolean;
}

export interface ScriptRunner {
    runScript(script: string, args?: Document): Promise<ScriptResult>;
}

export interface FileReport {
    readonly kind: "report";
    readonly report: TestReport;
    readonly logs: readonly string[];
    readonly logsTruncated: boolean;
    readonly runId: string | undefined;
    readonly durationMs: number;
}

export interface FileError {
    readonly kind: "error";
    readonly message: string;
    readonly durationMs: number;
}

export type FileOutcome = FileReport | FileError;

export const PATTERNS_ARGUMENT = "testNamePatterns";

export function patternsOf(selection: readonly TestSelection[] | undefined): string[] | undefined {
    return selection === undefined || selection.length === 0
        ? undefined
        : selection.map((chosen) => namePattern(chosen.path, chosen.withChildren));
}

export function argumentsFor(patterns: readonly string[] | undefined): Document | undefined {
    return patterns === undefined || patterns.length === 0 ? undefined : { [PATTERNS_ARGUMENT]: [...patterns] };
}

export function outcomeOf(result: ScriptResult, durationMs: number): FileReport {
    return {
        kind: "report",
        report: readReport(result.value),
        logs: result.logs,
        logsTruncated: result.logsTruncated,
        runId: result.runId,
        durationMs,
    };
}

export function failureOutcome(failure: unknown, durationMs: number): FileError {
    return { kind: "error", message: failure instanceof Error ? failure.message : String(failure), durationMs };
}

export async function runTestFile(
    client: ScriptRunner,
    source: string,
    selection: readonly TestSelection[] | undefined,
    now: () => number = Date.now,
): Promise<FileOutcome> {
    const started = now();
    try {
        const args = argumentsFor(patternsOf(selection));
        const result = await (args === undefined ? client.runScript(source) : client.runScript(source, args));
        return outcomeOf(result, now() - started);
    } catch (failure) {
        return failureOutcome(failure, now() - started);
    }
}

function indented(text: string): string[] {
    return text
        .replace(/\n+$/, "")
        .split("\n")
        .map((line) => `    ${line}`);
}

function describeEntry(entry: TestEntry): string[] {
    const name = fullName(entry.path);
    const took = entry.durationMs === undefined ? "" : ` (${entry.durationMs} ms)`;
    const reason = entry.reason === undefined ? "" : `: ${entry.reason}`;
    switch (entry.status) {
        case TestStatus.PASSED:
            return [`PASS ${name}${took}`];
        case TestStatus.SKIPPED:
            return [`SKIP ${name}${reason}`];
        case TestStatus.TODO:
            return [`TODO ${name}${reason}`];
        default: {
            const label = entry.status === TestStatus.FAILED ? "FAIL" : "CANCELLED";
            const message = entry.error?.message ?? entry.reason;
            return [`${label} ${name}${took}`, ...(message === undefined ? [] : indented(message))];
        }
    }
}

export function describeOutcome(outcome: FileOutcome, file: string): string {
    if (outcome.kind === "error") {
        return `ERROR ${file}: ${outcome.message}`;
    }
    const { report } = outcome;
    const { summary } = report;
    const lines = [
        ...report.tests.flatMap(describeEntry),
        ...(report.note === undefined ? [] : [`${file}: ${report.note}`]),
        `tests ${report.tests.length}, passed ${summary.passed}, failed ${summary.failed}, skipped ${summary.skipped}, ` +
            `todo ${summary.todo}, cancelled ${summary.cancelled}, ${summary.durationMs} ms`,
    ];
    return lines.join("\n");
}
