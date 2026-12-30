import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, test } from "vitest";
import { writeLocal } from "../../../src/core/local.js";
import type { TestEntry } from "../../../src/core/testing/report.js";
import { sha256 } from "../../../src/core/state.js";
import { isTestFile, isUnderTests, listTestFiles, sourceHash } from "../../../src/core/testing/test-files.js";
import { framesOf, onePerPath, verdictOf } from "../../../src/core/testing/verdicts.js";

function entry(overrides: Partial<TestEntry>): TestEntry {
    return {
        name: "t",
        path: ["s", "t"],
        status: "passed",
        line: 3,
        durationMs: 1,
        logRange: undefined,
        error: undefined,
        reason: undefined,
        ...overrides,
    };
}

const STACK = [
    "AssertionError [ERR_ASSERTION]: Expected values to be strictly equal:",
    "    at quote (procedures/pricing:4:9)",
    "    at <anonymous> (main:15:12)",
    "    at main:20:1",
    "    not a frame",
].join("\n");

let root: string;

beforeEach(() => {
    root = mkdtempSync(join(tmpdir(), "mpp-vscode-testing-"));
});

afterEach(() => {
    rmSync(root, { recursive: true, force: true });
});

describe("test verdicts", () => {
    test("stack frames are read in order, named or bare", () => {
        expect(framesOf(STACK)).toEqual([
            { label: "quote", module: "procedures/pricing", line: 4, column: 9 },
            { label: "<anonymous>", module: "main", line: 15, column: 12 },
            { label: "<anonymous>", module: "main", line: 20, column: 1 },
        ]);
        expect(framesOf(undefined)).toEqual([]);
    });

    test("a failure carries the diff, sits at the test file's first frame and falls back to the test's line", () => {
        const failed = verdictOf(
            entry({
                status: "failed",
                error: { name: "AssertionError", message: "not equal", actual: "90", expected: "95", stack: STACK },
            }),
        );
        expect(failed).toEqual({
            kind: "failed",
            message: {
                text: "AssertionError: not equal",
                expected: "95",
                actual: "90",
                line: 15,
                frames: framesOf(STACK),
            },
        });
        expect(verdictOf(entry({ status: "failed", error: { message: "boom" } }))).toMatchObject({
            kind: "failed",
            message: { text: "boom", line: 3, expected: undefined },
        });
        expect(verdictOf(entry({ status: "failed" }))).toMatchObject({ message: { text: "the test failed" } });
    });

    test("passed, cancelled, skipped and todo map onto the editor's states", () => {
        expect(verdictOf(entry({}))).toEqual({ kind: "passed" });
        expect(verdictOf(entry({ status: "cancelled", reason: "before hook failed" }))).toMatchObject({
            kind: "errored",
            message: { text: "before hook failed" },
        });
        expect(verdictOf(entry({ status: "cancelled" }))).toMatchObject({
            message: { text: "the test was cancelled" },
        });
        expect(verdictOf(entry({ status: "skipped", reason: "slow" }))).toEqual({ kind: "skipped", note: "slow" });
        expect(verdictOf(entry({ status: "todo", reason: "write it" }))).toEqual({
            kind: "skipped",
            note: "todo: write it",
        });
        expect(verdictOf(entry({ status: "todo" }))).toEqual({ kind: "skipped", note: "todo" });
    });

    test("two tests with the same name keep the most severe outcome", () => {
        const kept = onePerPath([
            entry({ status: "passed" }),
            entry({ status: "failed", line: 9 }),
            entry({ status: "skipped" }),
            entry({ path: ["other"], status: "todo" }),
        ]);
        expect(kept.map((chosen) => [chosen.path.join("/"), chosen.status, chosen.line])).toEqual([
            ["s/t", "failed", 9],
            ["other", "todo", 3],
        ]);
    });
});

describe("test files", () => {
    test("only .test.js files under tests/ are test files", () => {
        expect(isTestFile("tests/pricing.test.js")).toBe(true);
        expect(isTestFile("tests\\nested\\vat.test.js")).toBe(true);
        expect(isTestFile("tests/helper.js")).toBe(false);
        expect(isTestFile("procedures/pricing.test.js")).toBe(false);
        expect(isUnderTests("tests/helper.js")).toBe(true);
        expect(isUnderTests("tests")).toBe(false);
        expect(isUnderTests("tests/../procedures/x.js")).toBe(false);
    });

    test("a mirror's test files are listed sorted, and none when it has no tests folder", async () => {
        expect(await listTestFiles(root)).toEqual([]);
        for (const path of ["tests/b.test.js", "tests/nested/a.test.js", "tests/helper.js", "procedures/x.js"]) {
            await writeLocal(root, path, new TextEncoder().encode("x"));
        }
        expect(await listTestFiles(root)).toEqual(["tests/b.test.js", "tests/nested/a.test.js"]);
    });

    test("a script's hash is the sha-256 of its UTF-8 bytes", () => {
        expect(sourceHash("é")).toBe(sha256(new TextEncoder().encode("é")));
    });
});
