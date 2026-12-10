import { strict as assert } from "node:assert";
import { mkdirSync, rmSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import * as vscode from "vscode";
import { TestStatus } from "../../src/core/testing/report.js";
import { verdictOf } from "../../src/core/testing/verdicts.js";
import type { RanFile } from "../../src/vscode/test-explorer.js";
import { until } from "./support/dap.js";
import { suite, suiteSetup, suiteTeardown, test } from "./support/mocha.js";
import { DebugWorld } from "./support/world.js";

const world = new DebugWorld({ connection: "testing", projects: ["testing_shop"], sources: ["pricing"] });
const TEST_SOURCE = [
    'import { describe, it } from "node:test";',
    'import assert from "node:assert/strict";',
    'import { double } from "procedures/pricing";',
    'describe("doubling", () => {',
    '    it("doubles", () => {',
    '        console.log("doubling 2");',
    "        assert.equal(double(2), 4);",
    "    });",
    '    it("is wrong on purpose", () => {',
    "        assert.equal(double(3), 7);",
    "    });",
    "});",
    "",
].join("\n");

function testFile(): string {
    return join(world.rootOf(world.project), "tests", "pricing.test.js");
}

function children(item: vscode.TestItem | undefined): vscode.TestItem[] {
    const found: vscode.TestItem[] = [];
    item?.children.forEach((child) => found.push(child));
    return found;
}

function fileItem(): vscode.TestItem | undefined {
    const root = world.api.testing.controller.items.get(world.rootOf(world.project));
    return children(root).find((item) => item.uri?.fsPath === testFile());
}

function only(ran: readonly RanFile[]): Extract<RanFile, { kind: "report" }> {
    const [file, ...others] = ran;
    assert.deepEqual(others, []);
    assert.ok(file?.kind === "report", file?.kind === "error" ? file.message : "no file ran");
    return file;
}

async function discovers(): Promise<void> {
    mkdirSync(join(world.rootOf(world.project), "tests"), { recursive: true });
    writeFileSync(testFile(), TEST_SOURCE);
    await world.api.testing.refresh();
    const file = await until(fileItem, (item) => item !== undefined, "the test file to be discovered");
    const [suiteItem] = children(file);
    assert.equal(suiteItem?.label, "doubling");
    assert.deepEqual(
        children(suiteItem).map((item) => [item.label, item.range?.start.line]),
        [
            ["doubles", 4],
            ["is wrong on purpose", 8],
        ],
    );
}

async function runsAgainstTheServer(): Promise<void> {
    const ran = only(await world.api.testing.run());
    assert.equal(ran.file, "tests/pricing.test.js");
    assert.deepEqual(ran.report.summary.passed, 1);
    assert.deepEqual(ran.report.summary.failed, 1);
    const failed = ran.report.tests.find((entry) => entry.status === TestStatus.FAILED);
    assert.ok(failed);
    const verdict = verdictOf(failed);
    assert.ok(verdict.kind === "failed");
    assert.equal(verdict.message.expected, "7");
    assert.equal(verdict.message.actual, "6");
    assert.equal(verdict.message.line, 10);
    assert.ok(ran.logs.includes("doubling 2"));
    assert.deepEqual(world.api.testing.lastRun(), [ran]);
}

async function runsOneTest(): Promise<void> {
    const [suiteItem] = children(fileItem());
    const single = children(suiteItem).find((item) => item.label === "doubles");
    assert.ok(single);
    const ran = only(await world.api.testing.run([single]));
    assert.deepEqual(
        ran.report.tests.filter((entry) => entry.status !== TestStatus.SKIPPED).map((entry) => entry.name),
        ["doubles"],
    );
}

async function rediscoversOnEdit(): Promise<void> {
    const document = await vscode.workspace.openTextDocument(testFile());
    await vscode.window.showTextDocument(document);
    const edit = new vscode.WorkspaceEdit();
    edit.insert(document.uri, new vscode.Position(document.lineCount, 0), 'it("added later", () => {});\n');
    await vscode.workspace.applyEdit(edit);
    await until(
        () => children(fileItem()).map((item) => item.label),
        (labels) => labels.includes("added later"),
        "the new test to be discovered",
    );
    await document.save();
    const mirror = world.api.mirrors.all().find((candidate) => candidate.root === world.rootOf(world.project));
    assert.ok(mirror);
    const plan = await world.api.mirrors.planPush(mirror);
    assert.deepEqual(
        plan.writes.map((entry) => entry.path).filter((path) => path.startsWith("tests/")),
        [],
    );
    assert.deepEqual(
        Object.keys(mirror.state.items).filter((path) => path.startsWith("tests/")),
        [],
    );
    assert.equal(only(await world.api.testing.run()).report.tests.length, 3);
}

async function reportsAFileError(): Promise<void> {
    writeFileSync(join(world.rootOf(world.project), "tests", "broken.test.js"), 'it("x", () => {');
    await world.api.testing.refresh();
    const root = world.api.testing.controller.items.get(world.rootOf(world.project));
    const broken = children(root).find((item) => item.uri?.fsPath.endsWith("broken.test.js"));
    assert.ok(broken);
    const [ran] = await world.api.testing.run([broken]);
    assert.equal(ran?.kind, "error");
}

suite("MPP Test Explorer", () => {
    suiteSetup(() => world.setUp());
    suiteTeardown(async () => {
        rmSync(world.rootOf(world.project), { recursive: true, force: true });
        await world.api.mirrors.discover();
        await world.tearDown();
    });

    test("a mirror's tests/*.test.js files and their suites are discovered", discovers);
    test("running the mirror runs each file on its server and reports passes, failures and logs", runsAgainstTheServer);
    test("running one test sends only its name pattern", runsOneTest);
    test("editing a test file rediscovers it, and tests/ is never pushed", rediscoversOnEdit);
    test("a file that does not parse is reported as an error", reportsAFileError);
});
