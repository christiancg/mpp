import { strict as assert } from "node:assert";
import { mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import * as vscode from "vscode";
import { until } from "./support/dap.js";
import { suite, suiteSetup, suiteTeardown, test } from "./support/mocha.js";
import { DebugWorld } from "./support/world.js";

const world = new DebugWorld({
    connection: "args_vs",
    projects: ["args_vs_shop"],
    sources: ["greet"],
    collections: ["orders"],
});
const SOURCE = 'import args from "args";\nreturn args.x;\n';
const HTTP_ONLY = ["path", "query", "remoteAddress"];
const TRIGGER_ONLY = ["event", "collection", "actingUser"];
const MIDDLEWARE_ONLY = ["middleware", "target"];

function mirrored(path: string): string {
    return join(world.rootOf(world.project), path);
}

function put(path: string, content: string): void {
    mkdirSync(dirname(mirrored(path)), { recursive: true });
    writeFileSync(mirrored(path), content);
}

async function define(path: string, definition: object): Promise<void> {
    const uri = vscode.Uri.file(mirrored(path));
    const edit = new vscode.WorkspaceEdit();
    edit.createFile(uri, { ignoreIfExists: true });
    await vscode.workspace.applyEdit(edit);
    const document = await vscode.workspace.openTextDocument(uri);
    const replace = new vscode.WorkspaceEdit();
    replace.replace(uri, new vscode.Range(0, 0, document.lineCount, 0), JSON.stringify(definition));
    await vscode.workspace.applyEdit(replace);
    assert.ok(await document.save(), `${path} saved`);
}

async function undefine(path: string): Promise<void> {
    const edit = new vscode.WorkspaceEdit();
    edit.deleteFile(vscode.Uri.file(mirrored(path)));
    assert.ok(await vscode.workspace.applyEdit(edit), `${path} deleted`);
}

async function open(name: string): Promise<vscode.Uri> {
    put(`procedures/${name}.js`, SOURCE);
    const uri = vscode.Uri.file(mirrored(`procedures/${name}.js`));
    await vscode.window.showTextDocument(await vscode.workspace.openTextDocument(uri));
    return uri;
}

async function offered(uri: vscode.Uri): Promise<Set<string>> {
    const list = await vscode.commands.executeCommand<vscode.CompletionList>(
        "vscode.executeCompletionItemProvider",
        uri,
        new vscode.Position(1, "return args.".length),
    );
    return new Set(list.items.map((item) => (typeof item.label === "string" ? item.label : item.label.label)));
}

async function offeredOnce(
    uri: vscode.Uri,
    present: readonly string[],
    absent: readonly string[],
    what: string,
): Promise<Set<string>> {
    return until(
        () => offered(uri),
        (names) => present.every((name) => names.has(name)) && absent.every((name) => !names.has(name)),
        what,
    );
}

suite("args hints in a procedure follow what binds it", () => {
    const settings = (): vscode.WorkspaceConfiguration => vscode.workspace.getConfiguration("mpp");
    let pushOnSave: boolean | undefined;
    suiteSetup(async () => {
        await world.setUp();
        pushOnSave = settings().inspect<boolean>("pushOnSave")?.globalValue;
        await settings().update("pushOnSave", false, vscode.ConfigurationTarget.Global);
    });
    suiteTeardown(async () => {
        await vscode.commands.executeCommand("workbench.action.closeAllEditors");
        await settings().update("pushOnSave", pushOnSave, vscode.ConfigurationTarget.Global);
        await world.tearDown();
    });

    test("an unbound procedure is offered every shape, and an entrypoint added later narrows it to EntrypointArgs", async () => {
        const uri = await open("free_args");
        await offeredOnce(
            uri,
            [...HTTP_ONLY, ...TRIGGER_ONLY, ...MIDDLEWARE_ONLY],
            [],
            "every args shape on an unbound procedure",
        );
        await define("entrypoints/free_get.json", {
            name: "free_get",
            method: "GET",
            path: "/free",
            procedureName: "free_args",
        });
        await offeredOnce(
            uri,
            HTTP_ONLY,
            [...TRIGGER_ONLY, ...MIDDLEWARE_ONLY],
            "EntrypointArgs once an entrypoint binds it",
        );
        await undefine("entrypoints/free_get.json");
        await offeredOnce(uri, [...HTTP_ONLY, ...TRIGGER_ONLY], [], "every shape again once the entrypoint is gone");
    });

    test("an after trigger offers TriggerArgs, and a before trigger binds nothing", async () => {
        const uri = await open("audit_args");
        await define("collections/orders/triggers/audit_args.json", {
            name: "audit_args",
            procedureName: "audit_args",
        });
        await offeredOnce(uri, TRIGGER_ONLY, [...HTTP_ONLY, ...MIDDLEWARE_ONLY], "TriggerArgs for an after trigger");
        await define("collections/orders/triggers/audit_args.json", {
            name: "audit_args",
            procedureName: "audit_args",
            timing: "BEFORE",
        });
        await offeredOnce(uri, [...HTTP_ONLY, ...TRIGGER_ONLY], [], "every shape for a before trigger");
    });

    test("a schedule saved on the server is pulled with its args, and they type its procedure", async () => {
        const project = world.client.project(world.project);
        await project.procedures().save({ name: "weekly_args", source: SOURCE });
        await project.schedules().save({
            name: "weekly_args",
            procedureName: "weekly_args",
            intervalMs: 3_600_000,
            args: { batch: 50, tenant: "acme" },
        });
        await vscode.commands.executeCommand("mpp.pull", vscode.Uri.file(world.rootOf(world.project)));
        const pulled = JSON.parse(readFileSync(mirrored("schedules/weekly_args.json"), "utf8")) as { args?: unknown };
        assert.deepEqual(pulled.args, { batch: 50, tenant: "acme" });
        const uri = vscode.Uri.file(mirrored("procedures/weekly_args.js"));
        await vscode.window.showTextDocument(await vscode.workspace.openTextDocument(uri));
        await offeredOnce(uri, ["batch", "tenant"], [...HTTP_ONLY, ...TRIGGER_ONLY], "the pulled schedule's args");
    });

    test("a middleware offers MiddlewareArgs and a schedule offers its own args", async () => {
        const hook = await open("hook_args");
        await define("middlewares/hook_args.json", { name: "hook_args", phase: "INGRESS", procedureName: "hook_args" });
        await offeredOnce(hook, [...MIDDLEWARE_ONLY, "path"], TRIGGER_ONLY, "MiddlewareArgs for a middleware");
        const nightly = await open("nightly_args");
        await define("schedules/nightly_args.json", {
            name: "nightly_args",
            procedureName: "nightly_args",
            intervalMs: 60_000,
            args: { days: 7, region: "eu" },
        });
        const names = await offeredOnce(
            nightly,
            ["days", "region"],
            [...HTTP_ONLY, ...TRIGGER_ONLY],
            "the schedule's args",
        );
        assert.ok(!names.has("middleware"));
    });
});
