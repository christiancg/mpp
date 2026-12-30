import { strict as assert } from "node:assert";
import { mkdirSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { ResourceKind } from "mpp-client";
import * as vscode from "vscode";
import { until } from "./support/dap.js";
import { suite, suiteSetup, suiteTeardown, test } from "./support/mocha.js";
import { DebugWorld } from "./support/world.js";

const world = new DebugWorld({ connection: "resources_vs", projects: ["resources_vs_shop"], sources: ["greet"] });
const NAMES_LINE = 'return resources.get("';
const FIELDS_LINE = 'return resources.get("flags").';
const STUB_LINE = 'return resources.get("pgPool").';

function mirrored(path: string): string {
    return join(world.rootOf(world.project), path);
}

async function open(name: string, line: string): Promise<vscode.Uri> {
    const path = mirrored(`procedures/${name}.js`);
    mkdirSync(dirname(path), { recursive: true });
    writeFileSync(path, `import resources from "resources";\n${line}\n`);
    const uri = vscode.Uri.file(path);
    await vscode.window.showTextDocument(await vscode.workspace.openTextDocument(uri));
    return uri;
}

async function offered(uri: vscode.Uri, line: string): Promise<Set<string>> {
    const list = await vscode.commands.executeCommand<vscode.CompletionList>(
        "vscode.executeCompletionItemProvider",
        uri,
        new vscode.Position(1, line.length),
    );
    return new Set(list.items.map((item) => (typeof item.label === "string" ? item.label : item.label.label)));
}

async function offeredOnce(
    uri: vscode.Uri,
    line: string,
    present: readonly string[],
    absent: readonly string[],
    what: string,
): Promise<Set<string>> {
    return until(
        () => offered(uri, line),
        (names) => present.every((name) => names.has(name)) && absent.every((name) => !names.has(name)),
        what,
    );
}

function codeOf(diagnostic: vscode.Diagnostic): string | number | undefined {
    return typeof diagnostic.code === "object" ? diagnostic.code.value : diagnostic.code;
}

async function define(path: string, definition: object): Promise<void> {
    const uri = vscode.Uri.file(mirrored(path));
    const document = await vscode.workspace.openTextDocument(uri);
    const replace = new vscode.WorkspaceEdit();
    replace.replace(uri, new vscode.Range(0, 0, document.lineCount, 0), JSON.stringify(definition));
    await vscode.workspace.applyEdit(replace);
    assert.ok(await document.save(), `${path} saved`);
}

suite("resources.get is typed by the mirror's resources", () => {
    const settings = (): vscode.WorkspaceConfiguration => vscode.workspace.getConfiguration("mpp");
    let pushOnSave: boolean | undefined;
    suiteSetup(async () => {
        await world.setUp();
        pushOnSave = settings().inspect<boolean>("pushOnSave")?.globalValue;
        await settings().update("pushOnSave", false, vscode.ConfigurationTarget.Global);
        const resources = world.client.project(world.project).resources();
        await resources.save({ name: "flags", kind: ResourceKind.CONFIG, value: { beta: true } });
        await resources.save({ name: "apiKey", kind: ResourceKind.SECRET, value: "test-resource-types-value" });
        await resources.save({
            name: "pgPool",
            kind: ResourceKind.SERVICE,
            source: "export async function start() {}\nexport function query(sql) { return [sql]; }\n",
        });
        await vscode.commands.executeCommand("mpp.pull", vscode.Uri.file(world.rootOf(world.project)));
    });
    suiteTeardown(async () => {
        await vscode.commands.executeCommand("workbench.action.closeAllEditors");
        await settings().update("pushOnSave", pushOnSave, vscode.ConfigurationTarget.Global);
        await world.tearDown();
    });

    test("the pulled resources complete inside get", async () => {
        const uri = await open("names_of_resources", NAMES_LINE);
        await offeredOnce(uri, NAMES_LINE, ["flags", "apiKey", "pgPool"], [], "every pulled resource name");
    });

    test("a service offers its exports without its lifecycle hooks", async () => {
        const uri = await open("stub_of_service", STUB_LINE);
        await offeredOnce(uri, STUB_LINE, ["query"], ["start", "stop"], "the service's exports");
    });

    test("saving a config's file in the editor retypes its value", async () => {
        const uri = await open("fields_of_config", FIELDS_LINE);
        await offeredOnce(uri, FIELDS_LINE, ["beta"], ["region"], "the config's pulled fields");
        await define("resources/flags.json", { name: "flags", kind: "CONFIG", value: { beta: true, region: "eu" } });
        await offeredOnce(uri, FIELDS_LINE, ["beta", "region"], [], "the config's fields once its file is saved");
    });

    test("a name only on the server is flagged with a pull that fixes it, and a missing one with a warning", async () => {
        await world.client
            .project(world.project)
            .resources()
            .save({ name: "lateFlags", kind: ResourceKind.CONFIG, value: { late: true } });
        const uri = await open("checks_names", 'return [resources.get("lateFlags"), resources.get("neverSaved")];');
        const flagged = await until(
            () => Promise.resolve(vscode.languages.getDiagnostics(uri)),
            (found) => found.length === 2,
            "a hint for the unpulled name and a warning for the missing one",
        );
        const notPulled = flagged.find((diagnostic) => codeOf(diagnostic) === "resource-not-pulled");
        const willThrow = flagged.find((diagnostic) => codeOf(diagnostic) === "resource-will-throw");
        assert.ok(notPulled && willThrow, "one diagnostic of each kind");
        assert.equal(notPulled.severity, vscode.DiagnosticSeverity.Information);
        assert.match(notPulled.message, /'lateFlags' is on resources_vs_shop but not in this mirror/);
        assert.equal(willThrow.severity, vscode.DiagnosticSeverity.Warning);
        assert.match(willThrow.message, /No resource 'neverSaved'/);

        const actions = await vscode.commands.executeCommand<vscode.CodeAction[]>(
            "vscode.executeCodeActionProvider",
            uri,
            notPulled.range,
        );
        const pull = actions.find((action) => action.title === "Pull resources_vs_shop to type its resources");
        assert.ok(pull?.command, "the pull quick fix");
        await vscode.commands.executeCommand(pull.command.command, ...((pull.command.arguments ?? []) as unknown[]));
        await until(
            () => Promise.resolve(vscode.languages.getDiagnostics(uri)),
            (found) => found.length === 1 && found[0] !== undefined && codeOf(found[0]) === "resource-will-throw",
            "only the missing name once the pull brought lateFlags",
        );
        const typed = await open("checks_typed", 'return resources.get("lateFlags").');
        await offeredOnce(typed, 'return resources.get("lateFlags").', ["late"], [], "the pulled config's fields");
    });

    test("opening the connection again checks an open file without an edit", async () => {
        const uri = await open("checks_on_open", 'return resources.get("missingUntilOpen");');
        const isFlagged = (): boolean =>
            vscode.languages.getDiagnostics(uri).some((diagnostic) => codeOf(diagnostic) === "resource-will-throw");
        await until(() => Promise.resolve(isFlagged()), Boolean, "the missing name flagged while connected");
        const uncheckedWhileClosed = async (): Promise<boolean> => {
            if (world.api.connections.isOpen(world.options.connection)) {
                await world.api.connections.reset(world.options.connection);
            }
            return !isFlagged();
        };
        await until(uncheckedWhileClosed, Boolean, "no server check once the connection is closed");
        await world.api.connections.serverInfo(world.options.connection);
        await until(() => Promise.resolve(isFlagged()), Boolean, "the missing name flagged again once it reopens");
    });
});
