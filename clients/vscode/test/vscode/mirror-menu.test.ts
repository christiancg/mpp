import { strict as assert } from "node:assert";
import { mkdirSync, rmSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import * as vscode from "vscode";
import { until } from "./support/dap.js";
import { withAnswers } from "./support/dialogs.js";
import { suite, suiteSetup, suiteTeardown, test } from "./support/mocha.js";
import { DebugWorld } from "./support/world.js";

const PROJECT = "menu_vs_shop";
const world = new DebugWorld({ connection: "menu_vs", projects: [PROJECT], sources: ["greet"] });

function inMirror(...segments: string[]): string {
    return vscode.Uri.file(join(world.rootOf(PROJECT), ...segments)).fsPath;
}

function offeredOn(path: string): boolean {
    return world.api.directories.known().has(dirname(path));
}

async function offered(path: string, expected: boolean): Promise<void> {
    await until(
        () => offeredOn(path),
        (known) => known === expected,
        `${path} ${expected ? "in" : "out of"} the mirror's directories`,
    );
}

suite("The Explorer menu of a mirror's files", () => {
    suiteSetup(() => world.setUp());

    suiteTeardown(async () => {
        await vscode.commands.executeCommand("workbench.action.closeAllEditors");
        await world.tearDown();
    });

    test("its directories are known, the ones created later included, and no others", async () => {
        await offered(inMirror("procedures", "greet.js"), true);
        assert.equal(offeredOn(inMirror(".mpp", "state.json")), false);
        assert.equal(offeredOn(vscode.Uri.file(dirname(world.rootOf(PROJECT))).fsPath), false);
        const later = inMirror("files", "docs", "guides", "start.md");
        assert.equal(offeredOn(later), false);
        mkdirSync(dirname(later), { recursive: true });
        writeFileSync(later, "# Start\n");
        await offered(later, true);
        rmSync(inMirror("files", "docs"), { recursive: true });
        await offered(later, false);
    });

    test("Push This File and Compare with Server act on the clicked file with no editor open", async () => {
        await vscode.commands.executeCommand("workbench.action.closeAllEditors");
        const clicked = vscode.Uri.file(inMirror("files", "clicked.txt"));
        mkdirSync(dirname(clicked.fsPath), { recursive: true });
        writeFileSync(clicked.fsPath, "from the Explorer");
        const files = world.client.project(PROJECT).files();
        const pushed = await withAnswers([], () => vscode.commands.executeCommand("mpp.pushFile", clicked, [clicked]));
        assert.deepEqual(pushed.errors, []);
        assert.equal(await files.readText("/clicked.txt"), "from the Explorer");
        const compared = await withAnswers([], () =>
            vscode.commands.executeCommand("mpp.compareWithServer", clicked, [clicked]),
        );
        assert.deepEqual(compared.errors, []);
        const input = vscode.window.tabGroups.activeTabGroup.activeTab?.input;
        assert.ok(input instanceof vscode.TabInputTextDiff);
        assert.ok([input.original, input.modified].some((side) => side.fsPath === clicked.fsPath));
    });

    test("a failure is shown under the command's title", async () => {
        const outside = vscode.Uri.file(join(dirname(world.rootOf(PROJECT)), "outside.txt"));
        const seen = await withAnswers([], () => vscode.commands.executeCommand("mpp.pushFile", outside));
        assert.deepEqual(seen.errors, ["Push This File: this file is not inside an MPP mirror"]);
    });
});
