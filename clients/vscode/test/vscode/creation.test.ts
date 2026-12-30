import { strict as assert } from "node:assert";
import { existsSync, mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import * as vscode from "vscode";
import { until } from "./support/dap.js";
import { firstInput, withAnswers } from "./support/dialogs.js";
import { suite, suiteSetup, suiteTeardown, teardown, test } from "./support/mocha.js";
import { PROCEDURE_NAMES } from "./support/sources.js";
import { DebugWorld } from "./support/world.js";

const OTHER = "make_vs_other";
const TARGET = "make_vs_target";
const BARE = "make_vs_bare";
const world = new DebugWorld({
    connection: "make_vs",
    projects: [OTHER, TARGET],
    sources: ["greet"],
    collections: ["orders"],
});
const PROCEDURE = PROCEDURE_NAMES.greet;
const PULL_FIRST = "Pull Project into Directory...";

type Group =
    | "procedures"
    | "sharedModules"
    | "resources"
    | "entrypoints"
    | "middlewares"
    | "staticMounts"
    | "schedules"
    | "files";

function group(name: Group, project = TARGET): object {
    return { type: "group", connection: world.options.connection, project, group: name };
}

function directory(path: string): object {
    return { type: "directory", connection: world.options.connection, project: TARGET, path };
}

function inMirror(project: string, path: string): string {
    return join(world.rootOf(project), ...path.split("/"));
}

function activePath(): string {
    return vscode.window.activeTextEditor?.document.uri.fsPath ?? "";
}

async function run(command: string, node: object | undefined, answers: unknown[]): ReturnType<typeof withAnswers> {
    return withAnswers(answers, () => vscode.commands.executeCommand(command, node));
}

function target(): ReturnType<typeof world.client.project> {
    return world.client.project(TARGET);
}

async function withPicked(files: vscode.Uri[], body: () => Promise<void>): Promise<void> {
    const window = vscode.window as unknown as { showOpenDialog: () => Thenable<vscode.Uri[] | undefined> };
    const saved = window.showOpenDialog;
    window.showOpenDialog = () => Promise.resolve(files);
    try {
        await body();
    } finally {
        window.showOpenDialog = saved;
    }
}

async function serverText(path: string): Promise<string> {
    return new TextDecoder().decode(await target().files().read(path));
}

suite("Creating definitions from the server tree", () => {
    suiteSetup(async () => {
        await world.setUp();
        await target().files().write("/public/index.html", "<h1>made</h1>");
    });

    suiteTeardown(async () => {
        await vscode.commands.executeCommand("workbench.action.closeAllEditors");
        for (const project of [OTHER, TARGET, BARE]) {
            rmSync(world.rootOf(project), { recursive: true, force: true });
        }
        await world.api.mirrors.discover();
        await world.tearDown();
    });

    teardown(async () => {
        await vscode.commands.executeCommand("workbench.action.closeAllEditors");
    });

    test("every New command run from a group writes into that group's project, not the active or first mirror", async () => {
        await vscode.window.showTextDocument(vscode.Uri.file(inMirror(OTHER, `procedures/${PROCEDURE}.js`)));
        const made: [string, Group, unknown[], string][] = [
            ["mpp.newProcedure", "procedures", ["made_proc"], "procedures/made_proc.js"],
            ["mpp.newEntrypoint", "entrypoints", ["made_ep", PROCEDURE], "entrypoints/made_ep.json"],
            ["mpp.newMiddleware", "middlewares", ["made_mw", PROCEDURE], "middlewares/made_mw.json"],
            ["mpp.newStaticMount", "staticMounts", ["made_mount"], "mounts/made_mount.json"],
            ["mpp.newSchedule", "schedules", ["made_sched", PROCEDURE], "schedules/made_sched.json"],
        ];
        for (const [command, name, answers, path] of made) {
            const seen = await run(command, group(name), answers);
            assert.deepEqual(seen.errors, [], command);
            assert.ok(existsSync(inMirror(TARGET, path)), `${command} wrote ${path} in ${TARGET}`);
            assert.ok(!existsSync(inMirror(OTHER, path)), `${command} left ${OTHER} alone`);
            assert.equal(activePath(), inMirror(TARGET, path));
        }
        assert.match(readFileSync(inMirror(TARGET, "entrypoints/made_ep.json"), "utf8"), new RegExp(PROCEDURE));
    });

    test("New Trigger from a collection's Triggers node takes the collection from the node", async () => {
        const node = { type: "triggers", connection: world.options.connection, project: TARGET, collection: "orders" };
        const seen = await run("mpp.newTrigger", node, ["made_trig", PROCEDURE]);
        assert.equal(seen.inputs.length, 1);
        assert.ok(existsSync(inMirror(TARGET, "collections/orders/triggers/made_trig.json")));
    });

    test("the created files push cleanly and land on the server", async () => {
        await vscode.commands.executeCommand("mpp.push", vscode.Uri.file(world.rootOf(TARGET)));
        const listed = async (): Promise<string[]> => [
            ...(await target().procedures().list()).map((item) => item.name),
            ...(await target().entrypoints().list()).map((item) => item.name),
            ...(await target().middlewares().list()).map((item) => item.name),
            ...(await target().staticMounts().list()).map((item) => item.name),
            ...(await target().schedules().list()).map((item) => item.name),
            ...(await target().collection("orders").triggers().list()).map((item) => item.name),
        ];
        const names = await until(listed, (all) => all.includes("made_trig"), "the pushed definitions");
        for (const name of ["made_proc", "made_ep", "made_mw", "made_mount", "made_sched", "made_trig"]) {
            assert.ok(names.includes(name), name);
        }
    });

    test("a name already in the mirror opens that file and writes nothing", async () => {
        const path = inMirror(TARGET, "procedures/made_proc.js");
        writeFileSync(path, "return 1;\n");
        const seen = await run("mpp.newProcedure", group("procedures"), ["made_proc"]);
        assert.ok(
            seen.errors.some((error) => error.includes("already exists")),
            seen.errors.join(),
        );
        assert.equal(readFileSync(path, "utf8"), "return 1;\n");
        assert.equal(activePath(), path);
    });

    test("a project without a mirror creates nothing when the pull is declined, and pulls first when accepted", async () => {
        await world.client.project(BARE).create();
        const declined = await run("mpp.newProcedure", group("procedures", BARE), [undefined]);
        assert.equal(declined.warnings.length, 1);
        assert.ok(!existsSync(world.rootOf(BARE)));
        const root = world.rootOf(BARE);
        await run("mpp.newProcedure", group("procedures", BARE), [PULL_FIRST, { label: "Into", root }, "late_proc"]);
        assert.ok(existsSync(join(root, ".mpp")), "the project was pulled");
        assert.ok(existsSync(inMirror(BARE, "procedures/late_proc.js")));
    });

    test("cancelling the name writes nothing", async () => {
        const before = readdirSync(inMirror(TARGET, "schedules")).sort();
        await run("mpp.newSchedule", group("schedules"), [undefined]);
        await run("mpp.newResource", group("resources"), ["CONFIG", undefined]);
        assert.deepEqual(readdirSync(inMirror(TARGET, "schedules")).sort(), before);
        assert.ok(!existsSync(inMirror(TARGET, "resources")));
    });
});

suite("Creating resources, collections, shared modules and files from the server tree", () => {
    suiteSetup(async () => {
        await world.setUp();
    });

    suiteTeardown(async () => {
        await vscode.commands.executeCommand("workbench.action.closeAllEditors");
        for (const project of [OTHER, TARGET]) {
            rmSync(world.rootOf(project), { recursive: true, force: true });
        }
        await world.api.mirrors.discover();
        await world.tearDown();
    });

    test("New Resource writes a config, a service with its source, or sets a secret on the server", async () => {
        await run("mpp.newResource", group("resources"), ["CONFIG", "made_cfg"]);
        assert.match(readFileSync(inMirror(TARGET, "resources/made_cfg.json"), "utf8"), /"kind": "CONFIG"/);
        await run("mpp.newResource", group("resources"), ["SERVICE", "made_svc"]);
        assert.ok(existsSync(inMirror(TARGET, "resources/made_svc.json")));
        assert.equal(activePath(), inMirror(TARGET, "resources/made_svc.js"));
        await run("mpp.newResource", group("resources"), ["SECRET", "made_secret", "s3cret-value-9q"]);
        const secret = (await target().resources().list()).find((resource) => resource.name === "made_secret");
        assert.equal(secret?.kind, "SECRET");
        assert.ok(!existsSync(inMirror(TARGET, "resources/made_secret.json")));
    });

    test("New Collection creates it on the server and refuses a name taken in another case", async () => {
        const seen = await run("mpp.newCollection", group("procedures"), ["made_coll"]);
        assert.equal(firstInput(seen).validateInput?.("ORDERS"), "orders already exists");
        assert.ok((await target().listCollections()).includes("made_coll"));
    });

    test("New Shared Module from a group saves it on the server and opens it in that project's mirror", async () => {
        await run("mpp.newSharedModule", group("sharedModules"), ["made_shared", `Only ${TARGET}`]);
        assert.ok((await world.client.sharedModules().list()).some((module) => module.name === "made_shared"));
        assert.ok(activePath().startsWith(world.rootOf(TARGET)), activePath());
    });

    test("New Directory, then Upload Files into it, with Skip and Replace for a name already there", async () => {
        await run("mpp.newDirectory", group("files"), ["docs"]);
        const local = mkdtempSync(join(tmpdir(), "mpp-upload-"));
        const file = join(local, "Guide.txt");
        writeFileSync(file, "first");
        await withPicked([vscode.Uri.file(file)], async () => {
            const fresh = await run("mpp.uploadFiles", directory("/docs"), []);
            assert.deepEqual(fresh.warnings, []);
            assert.equal(await serverText("/docs/Guide.txt"), "first");
            assert.equal(readFileSync(inMirror(TARGET, "files/docs/Guide.txt"), "utf8"), "first");
            writeFileSync(file, "second");
            const skipped = await run("mpp.uploadFiles", directory("/docs"), ["Skip"]);
            assert.match(skipped.warnings[0] ?? "", /\/docs\/Guide\.txt/);
            assert.equal(await serverText("/docs/Guide.txt"), "first");
            await run("mpp.uploadFiles", directory("/docs"), ["Replace"]);
            assert.equal(await serverText("/docs/Guide.txt"), "second");
        });
        rmSync(local, { recursive: true, force: true });
    });

    test("New File lands in the mirror and is pushed to the server", async () => {
        const seen = await run("mpp.newFile", directory("/docs"), ["note.txt"]);
        assert.equal(firstInput(seen).validateInput?.("a/b"), 'printable ASCII without / \\ : * ? " < > | % #');
        assert.equal(activePath(), inMirror(TARGET, "files/docs/note.txt"));
        await until(
            () =>
                target()
                    .files()
                    .stat("/docs/note.txt")
                    .then(
                        () => true,
                        () => false,
                    ),
            (found) => found,
            "the new file on the server",
        );
    });
});
