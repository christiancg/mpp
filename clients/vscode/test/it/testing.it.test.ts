import { beforeAll, describe, expect, test } from "vitest";
import { logsFor, TestStatus } from "../../src/core/testing/report.js";
import { runTestFile, type FileReport } from "../../src/core/testing/runner.js";
import { verdictOf } from "../../src/core/testing/verdicts.js";
import { serverIt } from "./support.js";

const it = serverIt();
const PROJECT = "testing_shop";
const PRICING = "export function quote(amount) {\n    return amount * 0.9;\n}\n";
const TEST_FILE = [
    'import { describe, it } from "node:test";',
    'import assert from "node:assert/strict";',
    'import { quote } from "procedures/pricing";',
    'describe("pricing", () => {',
    '    it("applies the discount", () => {',
    '        console.log("quoting 100");',
    "        assert.equal(quote(100), 90);",
    "    });",
    '    it("rounds (a > b)", () => {',
    '        console.log("quoting 50");',
    "        assert.equal(quote(50), 46);",
    "    });",
    "});",
    'it.skip("later", () => {});',
    "",
].join("\n");

function report(outcome: Awaited<ReturnType<typeof runTestFile>>): FileReport {
    if (outcome.kind !== "report") {
        throw new Error(`the run failed: ${outcome.message}`);
    }
    return outcome;
}

beforeAll(async () => {
    const project = it.client.project(PROJECT);
    await project.create();
    await project.procedures().save({ name: "pricing", script: PRICING });
});

describe("running test files against a server", () => {
    test("a file's report has every test, the assertion's diff fields and each test's logs", async () => {
        const outcome = report(await runTestFile(it.client.project(PROJECT), TEST_FILE, undefined));
        const byName = new Map(outcome.report.tests.map((entry) => [entry.name, entry]));
        expect(outcome.report.summary).toMatchObject({ passed: 1, failed: 1, skipped: 1, todo: 0, cancelled: 0 });
        expect(byName.get("applies the discount")).toMatchObject({
            path: ["pricing", "applies the discount"],
            status: TestStatus.PASSED,
            line: 5,
        });
        const failed = byName.get("rounds (a > b)");
        expect(failed?.status).toBe(TestStatus.FAILED);
        expect(failed?.error).toMatchObject({ code: "ERR_ASSERTION", actual: "45", expected: "46" });
        const verdict = failed === undefined ? undefined : verdictOf(failed);
        expect(verdict).toMatchObject({ kind: "failed", message: { expected: "46", actual: "45", line: 11 } });
        expect(failed === undefined ? [] : logsFor(failed, outcome.logs, outcome.report.logLinesEmitted).lines).toEqual(
            ["quoting 50"],
        );
        expect(byName.get("later")?.status).toBe(TestStatus.SKIPPED);
    });

    test("a selection runs only the named test, even with regex characters in its name", async () => {
        const outcome = report(
            await runTestFile(it.client.project(PROJECT), TEST_FILE, [
                { path: ["pricing", "rounds (a > b)"], withChildren: false },
            ]),
        );
        expect(
            outcome.report.tests.filter((entry) => entry.status !== TestStatus.SKIPPED).map((entry) => entry.name),
        ).toEqual(["rounds (a > b)"]);
        const suite = report(
            await runTestFile(it.client.project(PROJECT), TEST_FILE, [{ path: ["pricing"], withChildren: true }]),
        );
        expect(suite.report.summary).toMatchObject({ passed: 1, failed: 1 });
    });

    test("a file that does not parse is a file error, and one without tests keeps its own result", async () => {
        const broken = await runTestFile(it.client.project(PROJECT), 'it("x", () => {', undefined);
        expect(broken.kind).toBe("error");
        const plain = report(await runTestFile(it.client.project(PROJECT), "export default 1;", undefined));
        expect(plain.report.tests).toEqual([]);
        expect(plain.report.note).toBeDefined();
    });
});
