export const TestStatus = {
    PASSED: "passed",
    FAILED: "failed",
    SKIPPED: "skipped",
    TODO: "todo",
    CANCELLED: "cancelled",
} as const;
export type TestStatus = (typeof TestStatus)[keyof typeof TestStatus];

export interface TestError {
    readonly name?: string;
    readonly code?: string;
    readonly operator?: string;
    readonly message?: string;
    readonly actual?: string;
    readonly expected?: string;
    readonly stack?: string;
}

export interface TestEntry {
    readonly name: string;
    readonly path: readonly string[];
    readonly status: TestStatus;
    readonly line: number | undefined;
    readonly durationMs: number | undefined;
    readonly logRange: readonly [number, number] | undefined;
    readonly error: TestError | undefined;
    readonly reason: string | undefined;
}

export interface TestSummary {
    readonly passed: number;
    readonly failed: number;
    readonly skipped: number;
    readonly todo: number;
    readonly cancelled: number;
    readonly durationMs: number;
}

export interface TestReport {
    readonly tests: readonly TestEntry[];
    readonly summary: TestSummary;
    readonly logLinesEmitted: number;
    readonly note: string | undefined;
}

export interface LogSlice {
    readonly lines: readonly string[];
    readonly truncated: boolean;
}

export const NAME_SEPARATOR = " > ";
export const NO_TESTS_NOTE = "the file registered no tests, so it ran as a plain script";

const STATUSES: ReadonlySet<string> = new Set(Object.values(TestStatus));
const ERROR_FIELDS = ["name", "code", "operator", "message", "actual", "expected", "stack"] as const;

type Plain = Readonly<Record<string, unknown>>;

function isPlain(value: unknown): value is Plain {
    return typeof value === "object" && value !== null && !Array.isArray(value);
}

function text(value: unknown): string | undefined {
    return typeof value === "string" ? value : undefined;
}

function count(value: unknown): number | undefined {
    return typeof value === "number" && Number.isFinite(value) && value >= 0 ? value : undefined;
}

function errorOf(value: unknown): TestError | undefined {
    if (!isPlain(value)) {
        return undefined;
    }
    const error: Record<string, string> = {};
    for (const field of ERROR_FIELDS) {
        const found = text(value[field]);
        if (found !== undefined) {
            error[field] = found;
        }
    }
    return error;
}

function rangeOf(value: unknown): readonly [number, number] | undefined {
    if (!Array.isArray(value) || value.length !== 2) {
        return undefined;
    }
    const first = count(value[0]);
    const end = count(value[1]);
    return first === undefined || end === undefined || end < first ? undefined : [first, end];
}

function entryOf(value: unknown): TestEntry | undefined {
    if (!isPlain(value)) {
        return undefined;
    }
    const path = value.path;
    const status = value.status;
    if (
        !Array.isArray(path) ||
        path.length === 0 ||
        !path.every((part) => typeof part === "string") ||
        typeof status !== "string" ||
        !STATUSES.has(status)
    ) {
        return undefined;
    }
    const names: readonly string[] = path;
    return {
        name: text(value.name) ?? names[names.length - 1] ?? "",
        path: names,
        status: status as TestStatus,
        line: count(value.line),
        durationMs: count(value.durationMs),
        logRange: rangeOf(value.logRange),
        error: errorOf(value.error),
        reason: text(value.reason),
    };
}

function summaryOf(value: Plain, tests: readonly TestEntry[]): TestSummary {
    const counted = (status: TestStatus): number =>
        count(value[status]) ?? tests.filter((entry) => entry.status === status).length;
    return {
        passed: counted(TestStatus.PASSED),
        failed: counted(TestStatus.FAILED),
        skipped: counted(TestStatus.SKIPPED),
        todo: counted(TestStatus.TODO),
        cancelled: counted(TestStatus.CANCELLED),
        durationMs: count(value.durationMs) ?? 0,
    };
}

export function emptyReport(note: string): TestReport {
    return {
        tests: [],
        summary: { passed: 0, failed: 0, skipped: 0, todo: 0, cancelled: 0, durationMs: 0 },
        logLinesEmitted: 0,
        note,
    };
}

export function isReport(value: unknown): value is Plain {
    return isPlain(value) && Array.isArray(value.tests) && isPlain(value.summary);
}

export function readReport(value: unknown): TestReport {
    if (!isReport(value)) {
        return emptyReport(NO_TESTS_NOTE);
    }
    const raw = value.tests as readonly unknown[];
    const tests = raw.map(entryOf).filter((entry): entry is TestEntry => entry !== undefined);
    const dropped = raw.length - tests.length;
    return {
        tests,
        summary: summaryOf(value.summary as Plain, tests),
        logLinesEmitted: count(value.logLinesEmitted) ?? 0,
        note:
            dropped === 0
                ? undefined
                : `${dropped} malformed report ${dropped === 1 ? "entry was" : "entries were"} ignored`,
    };
}

export function logsFor(entry: TestEntry, logs: readonly string[], logLinesEmitted: number): LogSlice {
    if (entry.logRange === undefined) {
        return { lines: [], truncated: false };
    }
    const offset = Math.max(0, logLinesEmitted - logs.length);
    const [first, end] = entry.logRange;
    return {
        lines: logs.slice(Math.max(0, first - offset), Math.max(0, end - offset)),
        truncated: first < offset,
    };
}

export function unclaimedLogs(
    entries: readonly TestEntry[],
    logs: readonly string[],
    logLinesEmitted: number,
): string[] {
    const offset = Math.max(0, logLinesEmitted - logs.length);
    const claimed = new Set<number>();
    for (const entry of entries) {
        if (entry.logRange !== undefined) {
            const [first, end] = entry.logRange;
            for (let line = Math.max(first, offset); line < end; line += 1) {
                claimed.add(line - offset);
            }
        }
    }
    return logs.filter((_, index) => !claimed.has(index));
}

export function fullName(path: readonly string[]): string {
    return path.join(NAME_SEPARATOR);
}

export function pathKey(path: readonly string[]): string {
    return JSON.stringify(path);
}

function escaped(text: string): string {
    return text.replace(/[.*+?^${}()|[\]\\/]/g, "\\$&");
}

export function namePattern(path: readonly string[], withChildren = false): string {
    return withChildren ? `^${escaped(fullName(path))}(?:${NAME_SEPARATOR}|$)` : `^${escaped(fullName(path))}$`;
}
