import { strict as assert } from "node:assert";
import { rmSync } from "node:fs";
import { join } from "node:path";
import { EntrypointMethod, MiddlewarePhase, ResourceKind, TriggerEvent } from "mpp-client";
import * as vscode from "vscode";
import { docOf } from "../../src/core/json-schemas.js";
import { type SchemaAssociation, schemaUrl } from "../../src/core/schema-settings.js";
import { until } from "./support/dap.js";
import { withAnswers } from "./support/dialogs.js";
import { suite, suiteSetup, suiteTeardown, teardown, test } from "./support/mocha.js";
import { PROCEDURE_NAMES } from "./support/sources.js";
import { DebugWorld } from "./support/world.js";

const world = new DebugWorld({
    connection: "guide_vs",
    projects: ["guide_vs_shop"],
    sources: ["greet"],
    collections: ["orders"],
});
const PROCEDURE = PROCEDURE_NAMES.greet;
const DANA = "guide_vs_dana";
const TRIGGER = "collections/orders/triggers/guard.json";
const ADD = "mpp.addListValue";
const REMOVE = "mpp.removeListValue";
const SLOW_LANGUAGE_SERVER_MS = 30_000;

const BROKEN: Readonly<Record<string, string>> = {
    "entrypoints/hello.json": `{"method": "GET", "path": "/hello", "procedureName": "${PROCEDURE}", "colour": 1}`,
    "middlewares/audit.json": `{"phase": "INGRESS", "procedureName": "${PROCEDURE}", "colour": 1}`,
    "mounts/site.json": '{"pathPrefix": "/", "directory": "/public", "colour": 1}',
    "schedules/nightly.json": `{"procedureName": "${PROCEDURE}", "intervalMs": 1000, "colour": 1}`,
    [TRIGGER]: `{"procedureName": "${PROCEDURE}", "events": ["CREATED"], "colour": 1}`,
    "resources/flags.json": '{"kind": "CONFIG", "value": true, "colour": 1}',
    "collections/orders/indexes.json": '[{"field": "sku", "colour": 1}]',
};

function mirrored(path: string): vscode.Uri {
    return vscode.Uri.file(join(world.rootOf(world.project), path));
}

function remote(path: string): vscode.Uri {
    return vscode.Uri.from({ scheme: "mpp-remote", path: `/${world.options.connection}/${world.project}/${path}` });
}

function permissions(username: string): vscode.Uri {
    return vscode.Uri.from({ scheme: "mpp-user", path: `/${world.options.connection}/${username}.json` });
}

function mirrorRoot(): string {
    return vscode.Uri.file(world.rootOf(world.project)).path;
}

function associated(root: string): [string, string][] {
    const settings = vscode.workspace.getConfiguration("json").inspect<SchemaAssociation[]>("schemas");
    return (settings?.globalValue ?? []).flatMap((entry) =>
        entry.fileMatch
            .filter((pattern) => pattern.startsWith(`${root}/`))
            .map((pattern): [string, string] => [pattern, entry.url]),
    );
}

async function show(uri: vscode.Uri): Promise<vscode.TextEditor> {
    return vscode.window.showTextDocument(await vscode.workspace.openTextDocument(uri));
}

async function replaceText(editor: vscode.TextEditor, text: string): Promise<void> {
    const whole = new vscode.Range(0, 0, editor.document.lineCount, 0);
    assert.ok(
        await editor.edit((edit) => {
            edit.replace(whole, text);
        }),
    );
}

async function revert(): Promise<void> {
    await vscode.commands.executeCommand("workbench.action.revertAndCloseActiveEditor");
}

async function revertAll(): Promise<void> {
    for (const editor of [...vscode.window.visibleTextEditors]) {
        await vscode.window.showTextDocument(editor.document);
        await revert();
    }
}

async function diagnosticsOf(uri: vscode.Uri, expected: string): Promise<string[]> {
    const messages = () => vscode.languages.getDiagnostics(uri).map((diagnostic) => diagnostic.message);
    return until(
        messages,
        (found) => found.some((message) => message.includes(expected)),
        expected,
        SLOW_LANGUAGE_SERVER_MS,
    );
}

async function completionsAt(uri: vscode.Uri, position: vscode.Position, expected: string): Promise<string[]> {
    const labels = async () => {
        const list = await vscode.commands.executeCommand<vscode.CompletionList>(
            "vscode.executeCompletionItemProvider",
            uri,
            position,
        );
        return list.items.map((item) =>
            (typeof item.label === "string" ? item.label : item.label.label).replaceAll('"', ""),
        );
    };
    return until(labels, (found) => found.includes(expected), `completion ${expected}`, SLOW_LANGUAGE_SERVER_MS);
}

async function hoverAt(uri: vscode.Uri, word: string, expected: string): Promise<void> {
    const document = await vscode.workspace.openTextDocument(uri);
    const position = document.positionAt(document.getText().indexOf(`"${word}"`) + 1);
    const text = async () => {
        const hovers = await vscode.commands.executeCommand<vscode.Hover[]>(
            "vscode.executeHoverProvider",
            uri,
            position,
        );
        return hovers
            .flatMap((hover) => hover.contents)
            .filter((content) => content instanceof vscode.MarkdownString)
            .map((content) => content.value.replaceAll("\\", ""))
            .join("\n");
    };
    await until(text, (found) => found.includes(expected), `hover on ${word}`, SLOW_LANGUAGE_SERVER_MS);
}

async function lenses(uri: vscode.Uri): Promise<vscode.Command[]> {
    const found = await vscode.commands.executeCommand<vscode.CodeLens[]>("vscode.executeCodeLensProvider", uri);
    return found
        .flatMap((lens) => (lens.command === undefined ? [] : [lens.command]))
        .filter((command) => [ADD, REMOVE].includes(command.command));
}

function titles(commands: readonly vscode.Command[]): string[] {
    return commands.map((command) => command.title);
}

async function seedDefinitions(): Promise<void> {
    const project = world.client.project(world.project);
    const orders = project.collection("orders");
    await orders.triggers().save({ name: "guard", procedureName: PROCEDURE, events: [TriggerEvent.CREATED] });
    await orders.indexes().create("sku");
    await project.schedules().save({ name: "nightly", procedureName: PROCEDURE, intervalMs: 3_600_000 });
    await project
        .entrypoints()
        .save({ name: "hello", method: EntrypointMethod.GET, path: "/hello", procedureName: PROCEDURE });
    await project.middlewares().save({
        name: "audit",
        phase: MiddlewarePhase.INGRESS,
        procedureName: PROCEDURE,
        match: { methods: [EntrypointMethod.GET] },
    });
    await project.staticMounts().save({ name: "site", pathPrefix: "/", directory: "/public" });
    await project.resources().save({ name: "flags", kind: ResourceKind.CONFIG, value: { beta: true } });
    await vscode.commands.executeCommand("mpp.pull", vscode.Uri.file(world.rootOf(world.project)));
}

async function serverEvents(): Promise<string[]> {
    const triggers = await world.client.project(world.project).collection("orders").triggers().list();
    return [...(triggers.find((trigger) => trigger.name === "guard")?.events ?? [])];
}

async function danaGrants() {
    const users = await world.client.admin().users().list();
    return users.find((user) => user.username === DANA);
}

suite("JSON guidance", () => {
    suiteSetup(async () => {
        await world.setUp();
        await seedDefinitions();
        await world.client.admin().users().create(DANA, "Guide-Dana-9xQ2mV");
        await world.client
            .admin()
            .users()
            .changePermissions(DANA, { scriptPermissions: { [world.project]: "RUN" } });
        await world.api.schemas.update();
    });

    teardown(revertAll);

    suiteTeardown(async () => {
        await vscode.commands.executeCommand("workbench.action.closeAllEditors");
        rmSync(world.rootOf(world.project), { recursive: true, force: true });
        await world.api.mirrors.discover();
        await world.api.schemas.update();
        await world.tearDown();
    });

    test("the mirror's root is associated with every schema in the user settings", async () => {
        await world.api.schemas.update();
        const root = mirrorRoot();
        assert.deepEqual(associated(root), [
            [`${root}/entrypoints/*.json`, schemaUrl("entrypoint")],
            [`${root}/middlewares/*.json`, schemaUrl("middleware")],
            [`${root}/mounts/*.json`, schemaUrl("staticMount")],
            [`${root}/schedules/*.json`, schemaUrl("schedule")],
            [`${root}/resources/*.json`, schemaUrl("resource")],
            [`${root}/collections/*/triggers/*.json`, schemaUrl("trigger")],
            [`${root}/collections/*/indexes.json`, schemaUrl("indexes")],
            [`${root}/collections/*/schema.json`, schemaUrl("collectionSchema")],
        ]);
    });

    test("an unknown field is flagged in every kind of mirror file before a push", async () => {
        for (const [path, text] of Object.entries(BROKEN)) {
            const editor = await show(mirrored(path));
            await replaceText(editor, text);
            const found = await diagnosticsOf(editor.document.uri, "colour");
            assert.ok(found.length > 0, path);
            await revert();
        }
    });

    test("a wrong type and a missing procedure are flagged in a trigger", async () => {
        const editor = await show(mirrored(TRIGGER));
        await replaceText(editor, '{"events": "CREATED"}');
        await diagnosticsOf(editor.document.uri, "procedureName");
        await diagnosticsOf(editor.document.uri, "array");
    });

    test("completion offers a trigger's events and a schedule's fields", async () => {
        const trigger = await show(mirrored(TRIGGER));
        await replaceText(trigger, `{"procedureName": "${PROCEDURE}", "events": [ ]}`);
        const inside = trigger.document.positionAt(trigger.document.getText().indexOf("[ ") + 1);
        const events = await completionsAt(trigger.document.uri, inside, "DELETED");
        assert.ok(
            ["CREATED", "UPDATED", "DELETED"].every((event) => events.includes(event)),
            events.join(),
        );
        await revert();

        const schedule = await show(mirrored("schedules/nightly.json"));
        await replaceText(schedule, "{\n    \n}");
        const fields = await completionsAt(schedule.document.uri, new vscode.Position(1, 4), "cron");
        assert.ok(
            ["cron", "intervalMs", "args", "procedureName"].every((field) => fields.includes(field)),
            fields.join(),
        );
    });

    test("hover describes a field, in the mirror and in a trigger opened from the server", async () => {
        const description = docOf("trigger", "timing") ?? "";
        const editor = await show(mirrored(TRIGGER));
        await replaceText(editor, `{"procedureName": "${PROCEDURE}", "events": ["CREATED"], "timing": "AFTER"}`);
        await hoverAt(editor.document.uri, "timing", description);
        await revert();
        await show(remote(TRIGGER));
        await hoverAt(remote(TRIGGER), "procedureName", docOf("trigger", "procedureName") ?? "");
    });

    test("a document opened from the server gets no lenses", async () => {
        await show(remote(TRIGGER));
        assert.deepEqual(await lenses(remote(TRIGGER)), []);
    });

    test("a trigger's events are added and removed through lenses, unsaved until saved, and the save pushes", async () => {
        const editor = await show(mirrored(TRIGGER));
        const uri = editor.document.uri;
        const shown = await lenses(uri);
        assert.deepEqual(titles(shown), ["$(add) Add event", "$(remove) Remove CREATED"]);

        const seen = await withAnswers(["DELETED"], () => vscode.commands.executeCommand(ADD, uri, "trigger.events"));
        assert.deepEqual(seen.picks, [["UPDATED", "DELETED"]]);
        await withAnswers([], () => vscode.commands.executeCommand(REMOVE, uri, "trigger.events", "CREATED"));
        assert.deepEqual((JSON.parse(editor.document.getText()) as { events: string[] }).events, ["DELETED"]);
        assert.ok(editor.document.isDirty);
        assert.deepEqual(await serverEvents(), [TriggerEvent.CREATED]);

        assert.ok(await editor.document.save());
        await until(serverEvents, (events) => events.join() === TriggerEvent.DELETED, "the pushed events");
    });

    test("cancelling a pick changes nothing, and a full or mistyped list gets no Add lens", async () => {
        const editor = await show(mirrored(TRIGGER));
        const before = editor.document.getText();
        await withAnswers([undefined], () =>
            vscode.commands.executeCommand(ADD, editor.document.uri, "trigger.events"),
        );
        assert.equal(editor.document.getText(), before);

        await replaceText(editor, `{"procedureName": "${PROCEDURE}", "events": ["CREATED", "UPDATED", "DELETED"]}`);
        assert.deepEqual(titles(await lenses(editor.document.uri)), [
            "$(remove) Remove CREATED",
            "$(remove) Remove UPDATED",
            "$(remove) Remove DELETED",
        ]);
        await replaceText(editor, `{"procedureName": "${PROCEDURE}", "events": "CREATED"}`);
        assert.deepEqual(await lenses(editor.document.uri), []);
        await replaceText(editor, `{"procedureName": "${PROCEDURE}", "events": [`);
        assert.deepEqual(await lenses(editor.document.uri), []);
    });

    test("a middleware's match methods get lenses", async () => {
        const editor = await show(mirrored("middlewares/audit.json"));
        assert.deepEqual(titles(await lenses(editor.document.uri)), ["$(add) Add method", "$(remove) Remove GET"]);
        await withAnswers(["POST"], () =>
            vscode.commands.executeCommand(ADD, editor.document.uri, "middleware.methods"),
        );
        assert.deepEqual((JSON.parse(editor.document.getText()) as { match: unknown }).match, {
            methods: ["GET", "POST"],
        });
    });

    test("the permissions document is checked and edited through lenses with pickers from the server", async () => {
        const editor = await show(permissions(DANA));
        const uri = editor.document.uri;
        const original = editor.document.getText();
        await replaceText(editor, '{"globalPermissions": ["FLY"]}');
        await diagnosticsOf(uri, "CREATE_PROJECT");
        await replaceText(editor, original);
        assert.deepEqual(titles(await lenses(uri)), [
            "$(add) Add global permission",
            "$(add) Add project grant",
            "$(add) Add collection grant",
            "$(add) Add script grant",
            `$(remove) Remove ${world.project}`,
        ]);

        await withAnswers(["CREATE_PROJECT"], () =>
            vscode.commands.executeCommand(ADD, uri, "permissions.globalPermissions"),
        );
        const projects = await world.client.listProjects();
        const project = await withAnswers([world.project, "READ"], () =>
            vscode.commands.executeCommand(ADD, uri, "permissions.projectPermissions"),
        );
        assert.deepEqual(project.picks, [projects, ["READ", "READ_WRITE"]]);
        const collection = await withAnswers([world.project, "orders", "READ_WRITE"], () =>
            vscode.commands.executeCommand(ADD, uri, "permissions.collectionPermissions"),
        );
        assert.deepEqual(collection.picks[1], ["orders"]);
        await withAnswers([], () =>
            vscode.commands.executeCommand(REMOVE, uri, "permissions.scriptPermissions", world.project),
        );
        const again = await withAnswers([world.project], () =>
            vscode.commands.executeCommand(ADD, uri, "permissions.collectionPermissions"),
        );
        assert.deepEqual(again.infos, [`${world.project} has no collection left to grant.`]);

        assert.ok(await editor.document.save());
        const saved = await danaGrants();
        assert.ok(saved);
        assert.deepEqual(saved.globalPermissions, ["CREATE_PROJECT"]);
        assert.deepEqual(saved.projectPermissions, { [world.project]: "READ" });
        assert.deepEqual(saved.collectionPermissions, { [`${world.project}|orders`]: "READ_WRITE" });
        assert.deepEqual(saved.scriptPermissions, {});
    });

    test("a project already granted is not offered again", async () => {
        assert.deepEqual(await world.client.listProjects(), [world.project]);
        const editor = await show(permissions(DANA));
        const seen = await withAnswers([], () =>
            vscode.commands.executeCommand(ADD, editor.document.uri, "permissions.projectPermissions"),
        );
        assert.deepEqual(seen.picks, []);
        assert.deepEqual(seen.infos, ["Every project already has a project grant."]);
    });

    test("removing the mirror removes its schema associations", async () => {
        rmSync(world.rootOf(world.project), { recursive: true, force: true });
        await world.api.mirrors.discover();
        await world.api.schemas.update();
        assert.deepEqual(associated(mirrorRoot()), []);
    });
});
