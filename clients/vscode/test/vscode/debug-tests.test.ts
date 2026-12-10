import { strict as assert } from "node:assert";
import { mkdirSync, rmSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import * as vscode from "vscode";
import type { RanFile } from "../../src/vscode/test-explorer.js";
import { resume, topFrame, until } from "./support/dap.js";
import { suite, suiteSetup, suiteTeardown, teardown, test } from "./support/mocha.js";
import { DebugWorld } from "./support/world.js";

const world = new DebugWorld({ connection: "debug-testing", projects: ["debug_test_shop"], sources: ["pricing"] });
const TEST_SOURCE = [
    'import { describe, it } from "node:test";',
    'import assert from "node:assert/strict";',
    'import { double } from "procedures/pricing";',
    'describe("doubling", () => {',
    '    it("doubles", () => {',
    "        const input = 2;",
    "        assert.equal(double(input), 4);",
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

function fileItem(): vscode.TestItem | undefined {
    let found: vscode.TestItem | undefined;
    world.api.testing.controller.items.get(world.rootOf(world.project))?.children.forEach((item) => {
        if (item.uri?.fsPath === testFile()) {
            found = item;
        }
    });
    return found;
}

function statuses(ran: readonly RanFile[]): string[] {
    return ran.flatMap((file) =>
        file.kind === "report" ? file.report.tests.map((entry) => `${entry.name}:${entry.status}`).sort() : [],
    );
}

async function pausesInTheTestAndTheProcedure(): Promise<void> {
    const file = await until(fileItem, (item) => item !== undefined, "the test file to be discovered");
    assert.ok(file);
    vscode.debug.addBreakpoints([
        new vscode.SourceBreakpoint(new vscode.Location(vscode.Uri.file(testFile()), new vscode.Position(6, 0))),
        world.at("pricing", 2),
    ]);
    const mark = world.log.mark();
    const debugging = world.api.testing.run([file], true);

    const [first] = await world.log.awaitStops(mark, 1, "the stop in the test file");
    assert.ok(first);
    const session = await until(
        () => [...world.live][0],
        (found) => found !== undefined,
        "the debug session",
    );
    assert.ok(session);
    const inTest = await topFrame(session, first.threadId);
    assert.equal(inTest.source?.path, testFile());
    assert.equal(inTest.line, 7);
    await resume(session, first.threadId);

    const second = (await world.log.awaitStops(mark, 2, "the stop in the procedure"))[1];
    assert.ok(second);
    const inProcedure = await topFrame(session, second.threadId);
    assert.equal(inProcedure.source?.path, world.pathOf(world.project, "pricing"));
    assert.equal(inProcedure.line, 2);
    await resume(session, second.threadId);

    const third = (await world.log.awaitStops(mark, 3, "the second test's stop in the procedure"))[2];
    assert.ok(third);
    await resume(session, third.threadId);

    const debugged = await debugging;
    await world.awaitEnded("the test file's debug session to end");
    assert.deepEqual(statuses(debugged), ["doubles:passed", "is wrong on purpose:failed"]);
    assert.ok(world.log.output(mark).some((line) => line.includes("tests 2, passed 1, failed 1")));
    vscode.debug.removeBreakpoints(vscode.debug.breakpoints);
    assert.deepEqual(statuses(await world.api.testing.run([file])), statuses(debugged));
}

async function debugsOneTest(): Promise<void> {
    const file = fileItem();
    let single: vscode.TestItem | undefined;
    file?.children.forEach((suiteItem) => {
        suiteItem.children.forEach((item) => {
            if (item.label === "doubles") {
                single = item;
            }
        });
    });
    assert.ok(single);
    const mark = world.log.mark();
    const debugged = await world.api.testing.run([single], true);
    const [launch] = world.log.requests(mark, "launch");
    assert.deepEqual(launch?.testNamePatterns, ["^doubling > doubles$"]);
    assert.deepEqual(
        statuses(debugged).filter((entry) => !entry.endsWith(":skipped")),
        ["doubles:passed"],
    );
}

suite("MPP debugger: test files", () => {
    suiteSetup(async () => {
        await world.setUp();
        mkdirSync(join(world.rootOf(world.project), "tests"), { recursive: true });
        writeFileSync(testFile(), TEST_SOURCE);
        await world.api.testing.refresh();
    });
    teardown(() => world.cleanUp());
    suiteTeardown(async () => {
        await world.stopAll().catch(() => undefined);
        rmSync(world.rootOf(world.project), { recursive: true, force: true });
        await world.api.mirrors.discover();
        await world.tearDown();
    });

    test("the Debug profile pauses in the test file and the procedure it imports", pausesInTheTestAndTheProcedure);
    test("debugging one test sends its name pattern", debugsOneTest);
});
