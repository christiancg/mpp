import { strict as assert } from "node:assert";
import { renameSync, rmSync } from "node:fs";
import { join } from "node:path";
import { TriggerEvent } from "mpp-client";
import * as vscode from "vscode";
import type { ActivityNode, DeadLetteredNode } from "../../src/vscode/activity-view.js";
import { until } from "./support/dap.js";
import { withAnswers } from "./support/dialogs.js";
import { suite, suiteSetup, suiteTeardown, test } from "./support/mocha.js";
import { DebugWorld } from "./support/world.js";

const world = new DebugWorld({
    connection: "activity_vs",
    projects: ["activity_shop"],
    sources: [],
    collections: ["orders"],
    server: { triggerMaxAttempts: "1" },
});
const TRIGGER = "always_fails";
const SLOW = "slow";
const DEAD_LETTERED = "Dead-lettered trigger runs";
const RUNNING = "Running scripts";

type SectionNode = Extract<ActivityNode, { type: "section" }>;
type RunningNode = Extract<ActivityNode, { type: "running" }>;

async function sections(): Promise<SectionNode[]> {
    const roots = await world.api.activity.getChildren();
    return roots.filter((node): node is SectionNode => node.type === "section");
}

async function section(label: string): Promise<SectionNode | undefined> {
    return (await sections()).find((node) => node.label.startsWith(label));
}

async function deadLettered(): Promise<DeadLetteredNode[]> {
    const nodes = (await section(DEAD_LETTERED))?.nodes ?? [];
    return nodes.filter((node): node is DeadLetteredNode => node.type === "deadLettered");
}

async function failOnce(id: string): Promise<DeadLetteredNode> {
    await world.client.project(world.project).collection("orders").save({ _id: id });
    const [run] = await until(deadLettered, (runs) => runs.length === 1, "the run to be dead-lettered");
    assert.ok(run);
    return run;
}

suite("MPP activity view", () => {
    suiteSetup(async () => {
        await world.setUp();
        const project = world.client.project(world.project);
        await project.procedures().save({ name: TRIGGER, source: "throw new Error('nope');\n" });
        await project
            .procedures()
            .save({ name: SLOW, source: "await new Promise((done) => setTimeout(done, 60000));\n" });
        await project
            .collection("orders")
            .triggers()
            .save({ name: TRIGGER, events: [TriggerEvent.CREATED], procedureName: TRIGGER });
        await world.api.activity.watch(world.options.connection, world.project);
    });

    suiteTeardown(async () => {
        rmSync(world.rootOf(world.project), { recursive: true, force: true });
        await world.api.mirrors.discover();
        await world.tearDown();
    });

    test("trigger runs that can't be read show their error and leave the other sections", async () => {
        const run = await failOnce("unreadable");
        const page = join(world.server.workDir, "db", "admin", "trigger_runs", "trigger_runs-0.dat");
        renameSync(page, `${page}.aside`);
        try {
            const broken = await section(DEAD_LETTERED);
            assert.equal(broken?.label, DEAD_LETTERED);
            assert.deepEqual(broken.nodes, [{ type: "message", text: "Error listing the trigger runs (500-64)" }]);
            assert.equal((await section(RUNNING))?.label, `${RUNNING} (0)`);
        } finally {
            renameSync(`${page}.aside`, page);
        }
        assert.equal((await section(DEAD_LETTERED))?.label, `${DEAD_LETTERED} (1)`);
        const seen = await withAnswers([], () => vscode.commands.executeCommand("mpp.discardTriggerRun", run));
        assert.deepEqual([seen.warnings, seen.errors], [[], []]);
        assert.deepEqual(await deadLettered(), []);
    });

    test("discarding or replaying a run that is already gone says that nothing was done", async () => {
        const run = await failOnce("gone");
        await vscode.commands.executeCommand("mpp.discardTriggerRun", run);
        const why = "it was already resolved, or the server node that holds it can't be reached.";
        const discarded = await withAnswers([], () => vscode.commands.executeCommand("mpp.discardTriggerRun", run));
        assert.deepEqual(discarded.warnings, [`The run of ${TRIGGER} was not discarded: ${why}`]);
        const replayed = await withAnswers([], () => vscode.commands.executeCommand("mpp.replayTriggerRun", run));
        assert.deepEqual(replayed.warnings, [`The run of ${TRIGGER} was not replayed: ${why}`]);
    });

    test("cancelling a script says so only when it had already ended", async () => {
        const call = world.call(SLOW).catch(() => undefined);
        const listed = await until(
            async () => (await section(RUNNING))?.nodes ?? [],
            (nodes) => nodes.length === 1,
            "the slow script to be listed",
        );
        const [running] = listed.filter((node): node is RunningNode => node.type === "running");
        assert.ok(running);
        const first = await withAnswers([], () => vscode.commands.executeCommand("mpp.cancelScriptRun", running));
        assert.deepEqual(first.infos, []);
        await call;
        const second = await withAnswers([], () => vscode.commands.executeCommand("mpp.cancelScriptRun", running));
        assert.deepEqual(second.infos, [
            `CALL_PROCEDURE ${SLOW} was not cancelled: it already ended, or the server node running it can't be reached.`,
        ]);
    });
});
