import { strict as assert } from "node:assert";
import { existsSync, readdirSync, readFileSync, rmSync } from "node:fs";
import { join } from "node:path";
import type { MppClient, Transaction } from "mpp-client";
import * as vscode from "vscode";
import type { ActivityNode } from "../../src/vscode/activity-view.js";
import { startCluster } from "./support/cluster.js";
import { until } from "./support/dap.js";
import { withAnswers } from "./support/dialogs.js";
import { suite, suiteSetup, suiteTeardown, test } from "./support/mocha.js";
import { ADMIN, connect, DebugWorld, PASSWORD, type ServerProcess } from "./support/world.js";

const world = new DebugWorld({ connection: "tx_vs", projects: ["tx_vs_shop"], sources: [] });
const CLUSTER_CONNECTION = "tx_vs_cluster";
const PROJECT = "tx_vs_stuck";
const SLICES_PER_TRANSACTION = 24;
const STUCK_SECTION = "In-doubt transactions";

type TransactionNode = Extract<ActivityNode, { type: "transaction" }>;

function slices(prefix: string): string[] {
    return Array.from({ length: SLICES_PER_TRANSACTION }, (_, index) => `${prefix}${index}`);
}

const COMMITTED = slices("kept");
const ABORTED = slices("dropped");

async function sectionLabels(): Promise<string[]> {
    const roots = await world.api.activity.getChildren();
    return roots.flatMap((node) => (node.type === "section" ? [node.label] : []));
}

async function stuckNodes(): Promise<TransactionNode[]> {
    const roots = await world.api.activity.getChildren();
    const section = roots.find((node) => node.type === "section" && node.label.startsWith(STUCK_SECTION));
    return section?.type === "section"
        ? section.nodes.filter((node): node is TransactionNode => node.type === "transaction")
        : [];
}

function stuckNode(nodes: readonly TransactionNode[], transactionId: string): TransactionNode {
    const found = nodes.find((node) => node.transaction.transactionId === transactionId);
    assert.ok(found, `${transactionId} is listed as stuck`);
    return found;
}

function holdsPreparedMarker(node: ServerProcess, transactionId: string): boolean {
    const folder = join(node.workDir, "db", "admin", "transactions");
    return (
        existsSync(folder) &&
        readdirSync(folder).some(
            (name) =>
                name.endsWith(".dat") && readFileSync(join(folder, name), "utf8").includes(`${transactionId}|part`),
        )
    );
}

async function createSlices(client: MppClient): Promise<void> {
    const created = async (): Promise<boolean> => {
        try {
            await client
                .project(PROJECT)
                .create()
                .catch(() => undefined);
            for (const name of [...COMMITTED, ...ABORTED]) {
                await client.project(PROJECT).collection(name).create();
            }
            return true;
        } catch {
            return false;
        }
    };
    await until(created, (done) => done, "the cluster to create every slice", 90_000);
}

async function buffered(client: MppClient, names: readonly string[], id: string): Promise<Transaction> {
    const transaction = await client.beginTransaction();
    for (const name of names) {
        await transaction.collection(PROJECT, name).save({ _id: id, v: 1 });
    }
    return transaction;
}

async function stuckBehindALostCoordinator(nodes: readonly ServerProcess[]): Promise<[string, string]> {
    const [coordinator, watched, frozen] = nodes;
    assert.ok(coordinator && watched && frozen);
    const client = await connect(coordinator.port);
    await createSlices(client);
    const kept = await buffered(client, COMMITTED, "kept");
    const dropped = await buffered(client, ABORTED, "dropped");
    frozen.suspend();
    try {
        const commits = [kept.commit().catch(() => undefined), dropped.commit().catch(() => undefined)];
        await until(
            () => Promise.resolve([kept.id, dropped.id].every((id) => holdsPreparedMarker(watched, id))),
            (prepared) => prepared,
            "both transactions to prepare on node-1",
            30_000,
        );
        coordinator.kill();
        await Promise.all(commits);
    } finally {
        frozen.resume();
        await client.close().catch(() => undefined);
    }
    return [kept.id, dropped.id];
}

async function found(client: MppClient, names: readonly string[], id: string): Promise<number> {
    let count = 0;
    for (const name of names) {
        const document = await client
            .project(PROJECT)
            .collection(name)
            .findById(id)
            .catch(() => undefined);
        count += document === undefined ? 0 : 1;
    }
    return count;
}

async function resolveFromTheActivityView(kept: string, dropped: string): Promise<void> {
    const listed = await until(
        stuckNodes,
        (nodes) =>
            [kept, dropped].every((id) =>
                nodes.some((node) => node.transaction.transactionId === id && !node.transaction.coordinatorReachable),
            ),
        "both transactions to be listed with an unreachable coordinator",
        60_000,
    );
    assert.ok((await sectionLabels()).includes(`${STUCK_SECTION} (2)`));
    const item = world.api.activity.getTreeItem(stuckNode(listed, kept));
    assert.equal(item.label, kept);
    assert.equal(item.contextValue, "inDoubtTransaction");
    assert.match(String(item.description), /\(unreachable\) · \d+ s$/);
    assert.ok(typeof item.tooltip === "string");
    assert.match(item.tooltip, /^participants: .*127\.0\.0\.1/);

    const declined = await withAnswers([undefined], () =>
        vscode.commands.executeCommand("mpp.commitTransaction", stuckNode(listed, kept)),
    );
    assert.deepEqual(declined.warnings, [`Commit the distributed transaction ${kept}?`]);
    assert.equal((await stuckNodes()).length, 2);

    await withAnswers(["Commit"], () =>
        vscode.commands.executeCommand("mpp.commitTransaction", stuckNode(listed, kept)),
    );
    const aborted = await withAnswers(["Abort"], () =>
        vscode.commands.executeCommand("mpp.abortTransaction", stuckNode(listed, dropped)),
    );
    assert.deepEqual(aborted.warnings, [`Abort the distributed transaction ${dropped}?`]);
    await until(stuckNodes, (nodes) => nodes.length === 0, "the resolved transactions to leave the list", 60_000);
    assert.ok(!(await sectionLabels()).some((label) => label.startsWith(STUCK_SECTION)));
}

async function aLostCoordinatorLeavesTransactionsToResolve(): Promise<void> {
    const nodes = await startCluster();
    const [coordinator, watched] = nodes;
    assert.ok(coordinator && watched);
    const survivor = await connect(watched.port);
    try {
        const [kept, dropped] = await stuckBehindALostCoordinator(nodes);
        await world.addConnection(
            { name: CLUSTER_CONNECTION, host: "localhost", port: watched.port, username: ADMIN },
            PASSWORD,
        );
        await world.api.activity.watch(CLUSTER_CONNECTION, PROJECT);
        await resolveFromTheActivityView(kept, dropped);
        nodes[0] = await coordinator.restartKilled();
        await until(
            () => found(survivor, COMMITTED, "kept"),
            (count) => count === SLICES_PER_TRANSACTION,
            "every committed slice, the restarted coordinator's included, to be readable on node-1",
            60_000,
        );
        assert.equal(await found(survivor, ABORTED, "dropped"), 0);
    } finally {
        await survivor.close().catch(() => undefined);
        for (const node of nodes) {
            node.resume();
            await node.stop();
        }
    }
}

suite("MPP in-doubt distributed transactions", () => {
    suiteSetup(() => world.setUp());
    suiteTeardown(async () => {
        rmSync(world.rootOf(world.project), { recursive: true, force: true });
        await world.api.mirrors.discover();
        await world.tearDown();
    });

    test("a single server shows no In-doubt transactions group", async () => {
        await world.api.activity.watch(world.options.connection, world.project);
        const labels = await sectionLabels();
        assert.ok(labels.includes(`Recent runs of ${world.project}`), labels.join(", "));
        assert.ok(
            labels.some((label) => label.startsWith("Running scripts")),
            labels.join(", "),
        );
        assert.ok(!labels.some((label) => label.startsWith(STUCK_SECTION)), labels.join(", "));
    });

    const signalsCanFreezeANode = process.platform !== "win32";
    (signalsCanFreezeANode ? test : test.skip)(
        "a coordinator lost mid-commit leaves stuck transactions that Commit and Abort resolve",
        aLostCoordinatorLeavesTransactionsToResolve,
    );
});
