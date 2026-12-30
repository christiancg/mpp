import { MppError, type Document, type ScriptResult } from "mpp-client";
import { describe, expect, test } from "vitest";
import { NO_TESTS_NOTE } from "../../../src/core/testing/report.js";
import {
    argumentsFor,
    describeOutcome,
    failureOutcome,
    patternsOf,
    runTestFile,
    type ScriptRunner,
} from "../../../src/core/testing/runner.js";

const SOURCE = 'import { it } from "node:test";\nit("works", () => {});\n';

const REPORT = {
    tests: [
        { name: "works", path: ["pricing", "works"], status: "passed", durationMs: 2 },
        {
            name: "breaks",
            path: ["pricing", "breaks"],
            status: "failed",
            durationMs: 1,
            error: { message: "Expected values to be strictly equal:\n\n1 !== 2\n" },
        },
        { name: "hook", path: ["pricing", "hook"], status: "cancelled", reason: "before failed" },
        { name: "silent", path: ["silent"], status: "cancelled" },
        { name: "later", path: ["later"], status: "skipped", reason: "flaky" },
        { name: "plain skip", path: ["plain skip"], status: "skipped" },
        { name: "todo", path: ["todo"], status: "todo" },
    ],
    summary: { passed: 1, failed: 1, skipped: 2, todo: 1, cancelled: 2, durationMs: 9 },
    logLinesEmitted: 2,
};

class FakeProject implements ScriptRunner {
    readonly calls: { source: string; args: Document | undefined; arity: number }[] = [];
    answer: ScriptResult | Error = { value: REPORT, logs: ["one", "two"], logsTruncated: false, runId: "r1" };

    runScript(source: string, ...rest: [Document?]): Promise<ScriptResult> {
        this.calls.push({ source, args: rest[0], arity: rest.length });
        return this.answer instanceof Error ? Promise.reject(this.answer) : Promise.resolve(this.answer);
    }
}

function clock(...times: number[]): () => number {
    return () => times.shift() ?? 0;
}

describe("running a test file", () => {
    test("the whole file runs without arguments and its report comes back with the logs", async () => {
        const project = new FakeProject();
        const outcome = await runTestFile(project, SOURCE, undefined, clock(100, 142));
        expect(project.calls).toEqual([{ source: SOURCE, args: undefined, arity: 0 }]);
        expect(outcome).toMatchObject({ kind: "report", logs: ["one", "two"], runId: "r1", durationMs: 42 });
        expect(outcome.kind === "report" ? outcome.report.tests : []).toHaveLength(7);
    });

    test("a selection becomes escaped name patterns, suites matching their children", async () => {
        const project = new FakeProject();
        await runTestFile(project, SOURCE, [
            { path: ["pricing", "a.b"], withChildren: false },
            { path: ["vat"], withChildren: true },
        ]);
        expect(project.calls[0]?.args).toEqual({ testNamePatterns: ["^pricing > a\\.b$", "^vat(?: > |$)"] });
        expect(patternsOf([])).toBeUndefined();
        expect(argumentsFor([])).toBeUndefined();
        expect(argumentsFor(undefined)).toBeUndefined();
    });

    test("a refused run is a file error with the server's message", async () => {
        const project = new FakeProject();
        project.answer = new MppError("Script execution timed out (408-1)", { rawCode: "408-1" });
        expect(await runTestFile(project, SOURCE, undefined, clock(0, 5))).toEqual({
            kind: "error",
            message: "Script execution timed out (408-1)",
            durationMs: 5,
        });
        expect(failureOutcome("plain", 1)).toEqual({ kind: "error", message: "plain", durationMs: 1 });
    });

    test("a script that registered no tests is an empty report with a note", async () => {
        const project = new FakeProject();
        project.answer = { value: 1, logs: [], logsTruncated: true, runId: undefined };
        const outcome = await runTestFile(project, SOURCE, undefined);
        expect(outcome).toMatchObject({
            kind: "report",
            logsTruncated: true,
            report: { tests: [], note: NO_TESTS_NOTE },
        });
        expect(describeOutcome(outcome, "tests/x.test.js")).toBe(
            [
                `tests/x.test.js: ${NO_TESTS_NOTE}`,
                "tests 0, passed 0, failed 0, skipped 0, todo 0, cancelled 0, 0 ms",
            ].join("\n"),
        );
    });

    test("an outcome is described one line per test, with failures' messages indented", async () => {
        const outcome = await runTestFile(new FakeProject(), SOURCE, undefined);
        expect(describeOutcome(outcome, "tests/pricing.test.js")).toBe(
            [
                "PASS pricing > works (2 ms)",
                "FAIL pricing > breaks (1 ms)",
                "    Expected values to be strictly equal:",
                "    ",
                "    1 !== 2",
                "CANCELLED pricing > hook",
                "    before failed",
                "CANCELLED silent",
                "SKIP later: flaky",
                "SKIP plain skip",
                "TODO todo",
                "tests 7, passed 1, failed 1, skipped 2, todo 1, cancelled 2, 9 ms",
            ].join("\n"),
        );
        expect(describeOutcome(failureOutcome(new Error("400-9 bad"), 1), "tests/a.test.js")).toBe(
            "ERROR tests/a.test.js: 400-9 bad",
        );
    });
});
