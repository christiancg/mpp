import { describe, expect, test } from "vitest";
import {
    emptyReport,
    fullName,
    logsFor,
    namePattern,
    NO_TESTS_NOTE,
    pathKey,
    readReport,
    unclaimedLogs,
    type TestEntry,
} from "../../../src/core/testing/report.js";

const FAILED = {
    name: "applies the discount",
    path: ["pricing", "applies the discount"],
    status: "failed",
    line: 14,
    durationMs: 3,
    logRange: [2, 5],
    error: {
        name: "AssertionError",
        code: "ERR_ASSERTION",
        operator: "strictEqual",
        message: "Expected values to be strictly equal:\n\n90 !== 95\n",
        actual: "90",
        expected: "95",
        stack: "AssertionError [ERR_ASSERTION]: ...\n    at <anonymous> (main:15:12)",
        extra: 1,
    },
};

const REPORT = {
    tests: [
        { name: "passes", path: ["pricing", "passes"], status: "passed", line: 4, durationMs: 1, logRange: [0, 2] },
        FAILED,
        { name: "later", path: ["later"], status: "todo", reason: "not written" },
    ],
    summary: { passed: 1, failed: 1, skipped: 0, todo: 1, cancelled: 0, durationMs: 41 },
    logLinesEmitted: 7,
};

describe("the test report", () => {
    test("a well-formed report is decoded field by field", () => {
        const report = readReport(REPORT);
        expect(report.note).toBeUndefined();
        expect(report.logLinesEmitted).toBe(7);
        expect(report.summary).toEqual({ passed: 1, failed: 1, skipped: 0, todo: 1, cancelled: 0, durationMs: 41 });
        expect(report.tests[1]).toEqual({
            name: "applies the discount",
            path: ["pricing", "applies the discount"],
            status: "failed",
            line: 14,
            durationMs: 3,
            logRange: [2, 5],
            error: {
                name: "AssertionError",
                code: "ERR_ASSERTION",
                operator: "strictEqual",
                message: "Expected values to be strictly equal:\n\n90 !== 95\n",
                actual: "90",
                expected: "95",
                stack: "AssertionError [ERR_ASSERTION]: ...\n    at <anonymous> (main:15:12)",
            },
            reason: undefined,
        });
        expect(report.tests[2]).toMatchObject({
            status: "todo",
            reason: "not written",
            line: undefined,
            logRange: undefined,
        });
    });

    test("a result that is not a report becomes an empty report with a note", () => {
        for (const value of [1, undefined, null, "text", [], { tests: [] }, { tests: {}, summary: {} }]) {
            expect(readReport(value)).toEqual(emptyReport(NO_TESTS_NOTE));
        }
    });

    test("malformed entries are dropped with a note and missing counts are derived", () => {
        const report = readReport({
            tests: [
                { path: ["ok"], status: "passed", line: -1, durationMs: "x", logRange: [3, 1], error: "boom" },
                { path: [], status: "passed" },
                { path: ["x", 1], status: "passed" },
                { path: ["x"], status: "exploded" },
                "nope",
            ],
            summary: { passed: "many" },
        });
        expect(report.tests).toEqual([
            {
                name: "ok",
                path: ["ok"],
                status: "passed",
                line: undefined,
                durationMs: undefined,
                logRange: undefined,
                error: undefined,
                reason: undefined,
            },
        ]);
        expect(report.summary).toEqual({ passed: 1, failed: 0, skipped: 0, todo: 0, cancelled: 0, durationMs: 0 });
        expect(report.logLinesEmitted).toBe(0);
        expect(report.note).toBe("4 malformed report entries were ignored");
        expect(readReport({ tests: [1], summary: {} }).note).toBe("1 malformed report entry was ignored");
        expect(
            readReport({ tests: [{ path: ["a"], status: "passed", logRange: [1] }], summary: {} }).tests[0]?.logRange,
        ).toBe(undefined);
    });

    test("a test's logs are sliced from the kept window, and a range that fell off is truncated", () => {
        const [passes, failed] = readReport(REPORT).tests as [TestEntry, TestEntry];
        const all = ["a", "b", "c", "d", "e", "f", "g"];
        expect(logsFor(failed, all, 7)).toEqual({ lines: ["c", "d", "e"], truncated: false });
        const kept = ["d", "e", "f", "g"];
        expect(logsFor(failed, kept, 7)).toEqual({ lines: ["d", "e"], truncated: true });
        expect(logsFor(passes, kept, 7)).toEqual({ lines: [], truncated: true });
        expect(logsFor({ ...passes, logRange: undefined }, kept, 7)).toEqual({ lines: [], truncated: false });
        expect(logsFor(failed, all, 3)).toEqual({ lines: ["c", "d", "e"], truncated: false });
    });

    test("only the lines no test printed are left for the file, so no line is shown twice", () => {
        const entries = readReport({
            tests: [
                { path: ["a"], status: "passed", logRange: [1, 3] },
                { path: ["b"], status: "passed", logRange: [4, 5] },
                { path: ["c"], status: "skipped" },
            ],
            summary: {},
            logLinesEmitted: 6,
        }).tests;
        const all = ["before", "a1", "a2", "between", "b1", "after"];
        expect(unclaimedLogs(entries, all, 6)).toEqual(["before", "between", "after"]);
        expect(unclaimedLogs(entries, ["a2", "between", "b1", "after"], 6)).toEqual(["between", "after"]);
        expect(unclaimedLogs(entries, [...all, "late"], 6)).toEqual(["before", "between", "after", "late"]);
        expect(unclaimedLogs([], all, 6)).toEqual(all);
    });

    test("names join with ' > ' and patterns escape every regex character", () => {
        expect(fullName(["pricing", "applies"])).toBe("pricing > applies");
        expect(pathKey(["a", "b"])).toBe('["a","b"]');
        expect(namePattern(["pricing", "applies the discount"])).toBe("^pricing > applies the discount$");
        const tricky = ["a.b*c", "(x)+[y]?{z}|^$\\/ > d"];
        const pattern = new RegExp(namePattern(tricky));
        expect(pattern.test(fullName(tricky))).toBe(true);
        expect(pattern.test("aXb*c > (x)+[y]?{z}|^$\\/ > d")).toBe(false);
        const suite = new RegExp(namePattern(["pricing"], true));
        expect(["pricing", "pricing > a", "pricing > a > b"].every((name) => suite.test(name))).toBe(true);
        expect(suite.test("pricings > a")).toBe(false);
    });
});
