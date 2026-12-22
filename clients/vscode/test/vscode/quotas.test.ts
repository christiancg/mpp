import { strict as assert } from "node:assert";
import * as vscode from "vscode";
import type { TreeNode } from "../../src/vscode/server-tree.js";
import { suite, suiteSetup, suiteTeardown, test } from "./support/mocha.js";
import { DebugWorld } from "./support/world.js";

const world = new DebugWorld({ connection: "quotas", projects: ["quota_shop"], sources: [], collections: ["orders"] });
const OWNER = "quota_owner";
const OWNER_PASSWORD = "Owner-Pass-4kQ9";
const READER = "quota_reader";
const READER_PASSWORD = "Reader-Pass-8mW3";
const OWNED = "quota_owned";

type QuotaNode = Extract<TreeNode, { type: "quota" }>;
type Dialog = "showInputBox" | "showQuickPick" | "showErrorMessage" | "showInformationMessage";

interface Seen {
    readonly inputs: vscode.InputBoxOptions[];
    readonly picks: unknown[];
    readonly errors: string[];
    readonly infos: string[];
}

async function withAnswers(answers: unknown[], body: () => Thenable<unknown>): Promise<Seen> {
    const window = vscode.window as unknown as Record<Dialog, (...args: unknown[]) => Thenable<unknown>>;
    const { showInputBox, showQuickPick, showErrorMessage, showInformationMessage } = window;
    const seen: Seen = { inputs: [], picks: [], errors: [], infos: [] };
    const next = () => Promise.resolve(answers.shift());
    window.showInputBox = (options: unknown) => {
        seen.inputs.push(options as vscode.InputBoxOptions);
        return next();
    };
    window.showQuickPick = (items: unknown) => {
        seen.picks.push(items);
        return next();
    };
    window.showErrorMessage = (message: unknown) => {
        seen.errors.push(String(message));
        return Promise.resolve(undefined);
    };
    window.showInformationMessage = (message: unknown) => {
        seen.infos.push(String(message));
        return Promise.resolve(undefined);
    };
    try {
        await body();
    } finally {
        Object.assign(window, { showInputBox, showQuickPick, showErrorMessage, showInformationMessage });
    }
    return seen;
}

async function groupsOf(connection: string, project: string): Promise<string[]> {
    const children = await world.api.tree.getChildren({ type: "project", connection, project });
    return children.flatMap((child) => (child.type === "group" ? [child.group] : []));
}

async function quotaRows(connection: string, project: string): Promise<Map<string, QuotaNode>> {
    const children = await world.api.tree.getChildren({ type: "project", connection, project });
    const group = children.find((child) => child.type === "group" && child.group === "quotas");
    assert.ok(group, `${project} shows Quotas to ${connection}`);
    const rows = await world.api.tree.getChildren(group);
    return new Map(rows.flatMap((row) => (row.type === "quota" ? [[row.row.name, row] as const] : [])));
}

async function quotaRow(connection: string, project: string, name: string): Promise<QuotaNode> {
    const row = (await quotaRows(connection, project)).get(name);
    assert.ok(row, `${name} is listed`);
    return row;
}

function firstInput(seen: Seen): vscode.InputBoxOptions {
    const [box] = seen.inputs;
    assert.ok(box, "an input box was shown");
    return box;
}

function shown(node: QuotaNode): { description: unknown; contextValue: unknown } {
    const item = world.api.tree.getTreeItem(node);
    return { description: item.description, contextValue: item.contextValue };
}

suite("project quotas", () => {
    suiteSetup(async () => {
        await world.setUp();
        const users = world.client.admin().users();
        await users.create(OWNER, OWNER_PASSWORD, { global: ["CREATE_PROJECT"] });
        await users.create(READER, READER_PASSWORD, { projects: { [world.project]: "READ" } });
        for (const [name, password] of [
            [OWNER, OWNER_PASSWORD],
            [READER, READER_PASSWORD],
        ] as const) {
            await world.addConnection({ name, host: "localhost", port: world.server.port, username: name }, password);
        }
    });

    suiteTeardown(() => world.tearDown());

    test("an admin sees every quota with its use and limit, sets one, and resets it", async () => {
        const rows = await quotaRows(world.options.connection, world.project);
        assert.equal(rows.size, 15);
        const collections = rows.get("collections");
        assert.ok(collections);
        assert.deepEqual(shown(collections), { description: "1 of 1,000", contextValue: "quota" });
        const tooltip = world.api.tree.getTreeItem(collections).tooltip as vscode.MarkdownString;
        assert.match(tooltip.value, /the server default/);

        const set = await withAnswers(["2"], () => vscode.commands.executeCommand("mpp.setQuota", collections));
        assert.equal(firstInput(set).value, "1000");
        assert.equal(firstInput(set).validateInput?.("two"), "enter a whole number");
        assert.equal(firstInput(set).validateInput?.("2"), undefined);
        assert.deepEqual(set.errors, []);
        const overridden = await quotaRow(world.options.connection, world.project, "collections");
        assert.deepEqual(shown(overridden), { description: "1 of 2, override", contextValue: "quota.overridden" });

        await world.client.project(world.project).collection("lines").create();
        const refused = await world.client
            .project(world.project)
            .collection("third")
            .create()
            .then(
                () => "created",
                (failure: unknown) => (failure as Error).message,
            );
        assert.match(refused, /400-40|collections/);

        await withAnswers([], () => vscode.commands.executeCommand("mpp.resetQuota", overridden));
        const reset = await quotaRow(world.options.connection, world.project, "collections");
        assert.deepEqual(shown(reset), { description: "2 of 1,000", contextValue: "quota" });
    });

    test("byte quotas take a unit and read back in binary units", async () => {
        const data = await quotaRow(world.options.connection, world.project, "dataBytes");
        assert.match(String(shown(data).description), /of unlimited$/);
        const set = await withAnswers(["1.5 MiB"], () => vscode.commands.executeCommand("mpp.setQuota", data));
        assert.equal(firstInput(set).value, "0");
        assert.match(firstInput(set).prompt ?? "", /512MiB or 2GiB; 0 is unlimited/);
        const limited = await quotaRow(world.options.connection, world.project, "dataBytes");
        assert.equal(limited.row.limit, 1.5 * 1024 * 1024);
        assert.match(String(shown(limited).description), /of 1\.5 MiB, override$/);
        await world.client.project(world.project).setQuotas({ dataBytes: null });
    });

    test("an owner creates a project with its own quotas, and cannot go above the server default", async () => {
        const created = await withAnswers([OWNED, "Set quotas now...", ["services", "fileEntries"], "500", "3"], () =>
            vscode.commands.executeCommand("mpp.newProject", { type: "connection", connection: OWNER }),
        );
        assert.equal(firstInput(created).validateInput?.("ab"), "3 to 64 letters, digits, _ and -");
        assert.deepEqual(created.errors, []);
        assert.deepEqual(created.infos, [`Created ${OWNED} on ${OWNER}.`]);
        const rows = await quotaRows(OWNER, OWNED);
        const services = await quotaRow(OWNER, OWNED, "services");
        assert.equal(shown(services).contextValue, "quota.overridden");
        assert.equal(services.row.limit, 3);
        assert.equal(rows.get("fileEntries")?.row.limit, 500);
        assert.equal(rows.get("collections")?.row.overridden, false);

        const above = await withAnswers(["17"], () => vscode.commands.executeCommand("mpp.setQuota", services));
        assert.equal(above.errors.length, 1);
        assert.match(above.errors[0] ?? "", /mpp\.setQuota: .*above/i);
        assert.equal((await quotaRow(OWNER, OWNED, "services")).row.limit, 3);

        await withAnswers(["16"], () => vscode.commands.executeCommand("mpp.setQuota", services));
        assert.equal((await quotaRow(OWNER, OWNED, "services")).row.limit, 16);
    });

    test("an owner's new project above the default is refused and not created", async () => {
        const refused = await withAnswers(["quota_greedy", "Set quotas now...", ["services"], "17"], () =>
            vscode.commands.executeCommand("mpp.newProject", { type: "connection", connection: OWNER }),
        );
        assert.equal(refused.errors.length, 1);
        assert.match(refused.errors[0] ?? "", /mpp\.newProject: .*above/i);
        assert.equal((await world.client.listProjects()).includes("quota_greedy"), false);
    });

    test("a new project with the server defaults carries no overrides, and cancelling creates nothing", async () => {
        await withAnswers(["quota_plain", "Use the server defaults"], () =>
            vscode.commands.executeCommand("mpp.newProject", { type: "connection", connection: OWNER }),
        );
        const rows = await quotaRows(OWNER, "quota_plain");
        assert.equal(
            [...rows.values()].some((row) => row.row.overridden),
            false,
        );
        await withAnswers(["quota_never", undefined], () =>
            vscode.commands.executeCommand("mpp.newProject", { type: "connection", connection: OWNER }),
        );
        await withAnswers(["quota_never", "Set quotas now...", ["services"], undefined], () =>
            vscode.commands.executeCommand("mpp.newProject", { type: "connection", connection: OWNER }),
        );
        assert.equal((await world.client.listProjects()).includes("quota_never"), false);
    });

    test("a user who isn't an owner or admin sees no Quotas group", async () => {
        assert.equal((await groupsOf(READER, world.project)).includes("quotas"), false);
        assert.equal((await groupsOf(world.options.connection, world.project)).includes("quotas"), true);
    });
});
