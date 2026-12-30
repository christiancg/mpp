import { strict as assert } from "node:assert";
import * as vscode from "vscode";
import { evaluate, resume, settled, sleep, stackFrames, threads, topFrame, until } from "./support/dap.js";
import { suite, suiteSetup, suiteTeardown, teardown, test } from "./support/mocha.js";
import { connect, DebugWorld } from "./support/world.js";

const OTHER = "runs_other";
const world = new DebugWorld({
    connection: "runs",
    projects: ["runs_shop", OTHER],
    sources: ["pricing", "quote", "greet", "entry", "guard", "after", "transfer"],
    collections: ["orders"],
    server: { triggersEnabled: "true", schedulesEnabled: "true", scheduleMinIntervalMs: "500" },
    http: true,
});

async function pausedRunsAreThreads(): Promise<void> {
    const session = await world.start();
    vscode.debug.addBreakpoints([world.at("quote", 4)]);
    await sleep(300);
    const mark = world.log.mark();
    const first = world.call("quote", { n: 1 });
    const second = world.call("quote", { n: 2 });
    await world.log.awaitStops(mark, 2, "both runs to stop");
    const paused = await threads(session);
    assert.equal(paused.length, 2);
    const starts: string[] = [];
    for (const thread of paused) {
        starts.push((await evaluate(session, (await topFrame(session, thread.id)).id, "start")).result);
    }
    assert.deepEqual(starts.sort(), ["1", "2"]);
    const [one, two] = paused;
    assert.ok(one && two);
    await resume(session, one.id);
    await until(
        () => threads(session),
        (left) => left.length === 1,
        "one thread to remain",
    );
    await resume(session, two.id);
    assert.deepEqual([(await first).value, (await second).value].sort(), [3, 5]);
}

async function everyKindOfRun(): Promise<void> {
    const session = await world.start();
    const project = world.client.project(world.project);
    const orders = project.collection("orders");
    await project.entrypoints().save({ name: "entry", method: "GET", path: "/e/{id}", procedureName: "entry" });
    vscode.debug.addBreakpoints([world.at("entry", 2), world.at("guard", 2), world.at("after", 2)]);
    await sleep(400);
    const kinds: string[] = [];
    const resumeNext = async (mark: number): Promise<void> => {
        const stop = await world.log.awaitStop(mark, "a stop");
        kinds.push((await threads(session)).find((t) => t.id === stop.threadId)?.name ?? "?");
        await resume(session, stop.threadId);
    };
    let mark = world.log.mark();
    const http = fetch(`http://localhost:${world.httpPort}/${world.project}/e/o9`).then((r) => r.json());
    await resumeNext(mark);
    assert.deepEqual(await http, { id: "o9" });
    await orders
        .triggers()
        .save({ name: "beforeTrigger", procedureName: "guard", events: ["CREATED"], timing: "BEFORE" });
    mark = world.log.mark();
    const saved = orders.save({ _id: "h1", qty: 2 });
    await resumeNext(mark);
    await saved;
    await orders.triggers().delete("beforeTrigger");
    await orders.triggers().save({ name: "afterTrigger", procedureName: "after", events: ["CREATED"] });
    mark = world.log.mark();
    await orders.save({ _id: "h2", qty: 1 });
    await resumeNext(mark);
    await orders.triggers().delete("afterTrigger");
    await project.schedules().save({ name: "job", procedureName: "after", intervalMs: 500, args: { id: "s" } });
    mark = world.log.mark();
    await resumeNext(mark);
    await project.schedules().delete("job");
    for (const kind of ["entrypoint", "before_trigger", "trigger", "schedule"]) {
        assert.ok(
            kinds.some((name) => name.includes(`(${kind},`)),
            `${kind} among ${kinds.join(" | ")}`,
        );
    }
}

async function warnsOnlyWhileLocksAreHeld(): Promise<void> {
    const session = await world.start();
    const orders = world.client.project(world.project).collection("orders");
    const writer = await connect(world.server.port);
    const otherWrite = (id: string) =>
        settled(writer.project(world.project).collection("orders").save({ _id: id, qty: 1 }), 1500);
    try {
        await orders
            .triggers()
            .save({ name: "lockTrigger", procedureName: "guard", events: ["CREATED"], timing: "BEFORE" });
        vscode.debug.addBreakpoints([world.at("guard", 2)]);
        await sleep(400);
        let mark = world.log.mark();
        const saved = orders.save({ _id: "l1", qty: 2 });
        let stop = await world.log.awaitStop(mark, "the before trigger stop");
        await sleep(300);
        assert.ok(world.log.output(mark).some((line) => line.includes("holds collection locks")));
        assert.equal(await otherWrite("l2"), "pending");
        vscode.debug.removeBreakpoints(vscode.debug.breakpoints);
        await sleep(300);
        await resume(session, stop.threadId);
        await saved;
        await orders.triggers().delete("lockTrigger");

        vscode.debug.removeBreakpoints(vscode.debug.breakpoints);
        vscode.debug.addBreakpoints([world.at("transfer", 3), world.at("transfer", 6)]);
        await sleep(400);
        mark = world.log.mark();
        const transfer = world.call("transfer", { amount: 9 });
        stop = await world.log.awaitStop(mark, "the stop before the transaction");
        await sleep(300);
        assert.ok(!world.log.output(mark).some((line) => line.includes("holds collection locks")));
        mark = world.log.mark();
        await resume(session, stop.threadId);
        stop = await world.log.awaitStop(mark, "the stop inside the transaction");
        await sleep(300);
        assert.ok(world.log.output(mark).some((line) => line.includes("holds collection locks")));
        assert.equal(await otherWrite("t2"), "pending");
        await resume(session, stop.threadId);
        assert.equal((await transfer).value, 9);
    } finally {
        await writer.close();
    }
}

async function twoProjectsAtOnce(): Promise<void> {
    const shop = await world.start({ name: "shop" });
    const other = await world.start({ name: "other", project: OTHER, root: world.rootOf(OTHER) });
    vscode.debug.addBreakpoints([world.at("greet", 3), world.at("greet", 2, { project: OTHER })]);
    await sleep(500);
    assert.deepEqual(
        world.log
            .placedBy("shop")
            .flat()
            .map((b) => `${b.line}:${b.verified}`)
            .sort(),
        ["2:false", "3:true"],
    );
    assert.deepEqual(
        world.log
            .placedBy("other")
            .flat()
            .map((b) => `${b.line}:${b.verified}`)
            .sort(),
        ["2:true", "3:false"],
    );
    let mark = world.log.mark();
    const shopCall = world.call("greet", { name: "s" });
    const shopStop = await world.log.awaitStop(mark, "the shop stop", "shop");
    mark = world.log.mark();
    const otherCall = world.call("greet", { name: "o" }, OTHER);
    const otherStop = await world.log.awaitStop(mark, "the other stop", "other");
    assert.equal(world.log.stops(mark, "shop").length, 0);
    const [otherFrame] = await stackFrames(other, otherStop.threadId);
    assert.equal(otherFrame?.source?.path, world.pathOf(OTHER, "greet"));
    await resume(other, otherStop.threadId);
    await resume(shop, shopStop.threadId);
    assert.equal((await shopCall).value, "hi s");
    assert.equal((await otherCall).value, "hi o");
}

async function twoSessionsOnOneProject(): Promise<void> {
    const one = await world.start({ name: "twin one" });
    const two = await world.start({ name: "twin two" });
    vscode.debug.addBreakpoints([world.at("greet", 3)]);
    await sleep(500);
    let mark = world.log.mark();
    const call = world.call("greet", { name: "t" });
    await world.log.awaitStop(mark, "a twin stop");
    await sleep(1000);
    const byOne = world.log.stops(mark, "twin one");
    const byTwo = world.log.stops(mark, "twin two");
    assert.equal(byOne.length + byTwo.length, 1);
    const [owner, survivor, stop] = byOne[0] !== undefined ? [one, two, byOne[0]] : [two, one, byTwo[0]];
    assert.ok(stop);
    await resume(owner, stop.threadId);
    assert.equal((await call).value, "hi t");
    await vscode.debug.stopDebugging(owner);
    await sleep(500);
    mark = world.log.mark();
    const next = world.call("greet", { name: "u" });
    const taken = await world.log.awaitStop(mark, "the remaining twin to take the next run", survivor.name);
    await resume(survivor, taken.threadId);
    assert.equal((await next).value, "hi u");
}

async function restartAPausedLaunch(): Promise<void> {
    vscode.debug.addBreakpoints([world.at("greet", 3)]);
    await sleep(300);
    let mark = world.log.mark();
    await world.start({ request: "launch", name: "restartable", procedure: "greet", args: { name: "r" } });
    await world.log.awaitStop(mark, "the first launch to stop");
    mark = world.log.mark();
    await vscode.commands.executeCommand("workbench.action.debug.restart");
    const stop = await world.log.awaitStop(mark, "the relaunch to stop");
    const commands = world.log.commands(mark);
    assert.ok(commands.includes("disconnect") && commands.includes("launch"), commands.join(","));
    assert.equal((await world.client.admin().scriptRuns().list()).length, 1);
    const [session] = [...world.live];
    assert.ok(session);
    await resume(session, stop.threadId);
    await world.awaitEnded("the relaunch to end");
    assert.ok(world.log.output(mark).some((line) => line.includes("hi r")));
}

suite("MPP debugger: kinds of runs and several sessions", () => {
    suiteSetup(() => world.setUp());
    teardown(() => world.cleanUp());
    suiteTeardown(() => world.tearDown());

    test("several paused runs show as threads and resume independently", pausedRunsAreThreads);
    test("entrypoints, before triggers, after triggers and schedules pause in the editor", everyKindOfRun);
    test("the locks warning shows only while a paused run holds locks", warnsOnlyWhileLocksAreHeld);
    test("two sessions on two projects stop only their own runs", twoProjectsAtOnce);
    test("two sessions on one project: one takes a run, the other takes over when it ends", twoSessionsOnOneProject);
    test("Restart on a paused launch ends the old run and launches again", restartAPausedLaunch);
});
