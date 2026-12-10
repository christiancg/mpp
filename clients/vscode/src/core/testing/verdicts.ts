import { pathKey, TestStatus, type TestEntry } from "./report.js";

export const MAIN_MODULE = "main";

export interface FrameRef {
    readonly label: string;
    readonly module: string;
    readonly line: number;
    readonly column: number;
}

export interface FailureMessage {
    readonly text: string;
    readonly expected: string | undefined;
    readonly actual: string | undefined;
    readonly line: number | undefined;
    readonly frames: readonly FrameRef[];
}

export type Verdict =
    | { readonly kind: "passed" }
    | { readonly kind: "failed"; readonly message: FailureMessage }
    | { readonly kind: "errored"; readonly message: FailureMessage }
    | { readonly kind: "skipped"; readonly note: string | undefined };

const NAMED_FRAME = /^\s*at (.+?) \((.+):(\d+):(\d+)\)\s*$/;
const BARE_FRAME = /^\s*at (.+):(\d+):(\d+)\s*$/;

const SEVERITY: Readonly<Record<TestStatus, number>> = {
    failed: 4,
    cancelled: 3,
    passed: 2,
    todo: 1,
    skipped: 0,
};

export function framesOf(stack: string | undefined): FrameRef[] {
    const frames: FrameRef[] = [];
    for (const line of (stack ?? "").split("\n")) {
        const named = NAMED_FRAME.exec(line);
        const bare = named === null ? BARE_FRAME.exec(line) : null;
        const [label, module, row, column] =
            named === null
                ? bare === null
                    ? []
                    : ["<anonymous>", bare[1], bare[2], bare[3]]
                : [named[1], named[2], named[3], named[4]];
        if (label !== undefined && module !== undefined) {
            frames.push({ label, module, line: Number(row), column: Number(column) });
        }
    }
    return frames;
}

function failureOf(entry: TestEntry, fallback: string): FailureMessage {
    const error = entry.error;
    const frames = framesOf(error?.stack);
    const where = frames.find((frame) => frame.module === MAIN_MODULE)?.line ?? entry.line;
    const headline = error?.message ?? entry.reason ?? fallback;
    return {
        text: error?.name === undefined || error.message === undefined ? headline : `${error.name}: ${headline}`,
        expected: error?.expected,
        actual: error?.actual,
        line: where,
        frames,
    };
}

export function verdictOf(entry: TestEntry): Verdict {
    switch (entry.status) {
        case TestStatus.PASSED:
            return { kind: "passed" };
        case TestStatus.FAILED:
            return { kind: "failed", message: failureOf(entry, "the test failed") };
        case TestStatus.CANCELLED:
            return { kind: "errored", message: failureOf(entry, "the test was cancelled") };
        case TestStatus.TODO:
            return { kind: "skipped", note: entry.reason === undefined ? "todo" : `todo: ${entry.reason}` };
        default:
            return { kind: "skipped", note: entry.reason };
    }
}

export function onePerPath(entries: readonly TestEntry[]): TestEntry[] {
    const chosen = new Map<string, TestEntry>();
    for (const entry of entries) {
        const key = pathKey(entry.path);
        const known = chosen.get(key);
        if (known === undefined || SEVERITY[entry.status] > SEVERITY[known.status]) {
            chosen.set(key, entry);
        }
    }
    return [...chosen.values()];
}
