import { strict as assert } from "node:assert";
import * as vscode from "vscode";
import {
    evaluate,
    failureOf,
    locals,
    named,
    resume,
    sleep,
    stackFrames,
    step,
    topFrame,
    until,
} from "./support/dap.js";
import { suite, suiteSetup, suiteTeardown, teardown, test } from "./support/mocha.js";
import { DebugWorld } from "./support/world.js";

const world = new DebugWorld({
    connection: "stepping",
    projects: ["step_shop"],
    sources: ["pricing", "quote", "remoteLib", "usesRemote", "loop", "thrower", "spin"],
    server: { scriptInstructionBudget: "2000000000" },
});

async function breakIn(name: string, line: number, extra: Parameters<typeof world.at>[2] = {}) {
    const session = await world.start();
    vscode.debug.addBreakpoints([world.at(name, line, extra)]);
    await sleep(300);
    return session;
}

async function inspectAndStepIntoAnotherModule(): Promise<void> {
    const session = await world.start();
    const mark = world.log.mark();
    vscode.debug.addBreakpoints([world.at("quote", 4)]);
    const [placed] = await world.log.awaitPlaced(mark, "the breakpoint to be placed");
    assert.equal(placed?.verified, true);
    const running = world.call("quote", { n: 5 });
    const stop = await world.log.awaitStop(mark, "the stop");
    const frame = await topFrame(session, stop.threadId);
    assert.equal(frame.line, 4);
    assert.equal(frame.source?.path, world.pathOf(world.project, "quote"));
    assert.equal(named(await locals(session, frame.id), "start").value, "5");
    assert.equal((await evaluate(session, frame.id, "start * 10", "hover")).result, "50");
    assert.match(await failureOf(evaluate(session, frame.id, "null.boom", "repl")), /TypeError/);

    const stepMark = world.log.mark();
    await step(session, "stepIn", stop.threadId);
    await world.log.awaitStop(stepMark, "the step into pricing");
    const frames = await stackFrames(session, stop.threadId);
    assert.deepEqual(
        frames.map((f) => `${f.name} ${f.source?.name ?? ""}:${f.line}`),
        ["double pricing.js:2", "main quote.js:4"],
    );
    assert.equal(frames[0]?.source?.path, world.pathOf(world.project, "pricing"));
    await until(
        () => vscode.window.activeTextEditor?.document.uri.fsPath,
        (path) => path === world.pathOf(world.project, "pricing"),
        "the editor to show pricing.js",
    );
    await resume(session, stop.threadId);
    assert.equal((await running).value, 11);
}

async function stepOverAndOut(): Promise<void> {
    const session = await breakIn("quote", 4);
    let mark = world.log.mark();
    const running = world.call("quote", { n: 5 });
    const { threadId } = await world.log.awaitStop(mark, "the stop");
    for (const [command, line] of [
        ["stepIn", 2],
        ["next", 3],
        ["stepOut", 5],
    ] as const) {
        mark = world.log.mark();
        await step(session, command, threadId);
        await world.log.awaitStop(mark, command);
        assert.equal((await topFrame(session, threadId)).line, line, command);
    }
    await resume(session, threadId);
    assert.equal((await running).value, 11);
}

async function pauseButton(): Promise<void> {
    const session = await world.start();
    const spinning = world.call("spin").then(
        () => "finished",
        (error: unknown) => (error instanceof Error ? error.message : String(error)),
    );
    const runs = await until(
        () => world.client.admin().scriptRuns().list(),
        (list) => list.some((run) => run.name === "spin"),
        "the spin run to start",
    );
    const mark = world.log.mark();
    await session.customRequest("pause", { threadId: 0 });
    const stop = await world.log.awaitStop(mark, "the Pause button to stop the loop");
    assert.equal(stop.reason, "pause");
    const run = runs.find((r) => r.name === "spin");
    assert.ok(run);
    await world.client.admin().scriptRuns().cancel(run.runId);
    assert.match(await spinning, /cancelled/i);
    await until(
        () => world.log.exitedThreads(mark),
        (exited) => exited > 0,
        "the thread to exit",
    );
}

async function conditionsHitCountsAndThrownErrors(): Promise<void> {
    const session = await breakIn("loop", 3, { condition: "i === 3" });
    let mark = world.log.mark();
    let running = world.call("loop");
    let stop = await world.log.awaitStop(mark, "the conditional stop");
    assert.equal((await evaluate(session, (await topFrame(session, stop.threadId)).id, "i")).result, "3");
    await resume(session, stop.threadId);
    await running;
    assert.equal(world.log.stops(mark).length, 1);

    vscode.debug.removeBreakpoints(vscode.debug.breakpoints);
    vscode.debug.addBreakpoints([world.at("loop", 3, { hit: "4" })]);
    await sleep(300);
    mark = world.log.mark();
    running = world.call("loop");
    const hits: string[] = [];
    for (let n = 1; n <= 2; n++) {
        const stops = await world.log.awaitStops(mark, n, `hit ${n}`);
        stop = stops[n - 1] ?? stop;
        hits.push((await evaluate(session, (await topFrame(session, stop.threadId)).id, "i")).result);
        await resume(session, stop.threadId);
    }
    await running;
    assert.deepEqual(hits, ["3", "4"]);

    vscode.debug.removeBreakpoints(vscode.debug.breakpoints);
    await session.customRequest("setExceptionBreakpoints", { filters: ["thrown"] });
    mark = world.log.mark();
    const failing = failureOf(world.call("thrower"));
    stop = await world.log.awaitStop(mark, "the thrown-error stop");
    assert.equal(stop.reason, "exception");
    await resume(session, stop.threadId);
    assert.match(await failing, /bad value 1/);
}

async function logpoint(): Promise<void> {
    await breakIn("quote", 4, { log: "start is {start}" });
    const mark = world.log.mark();
    assert.equal((await world.call("quote", { n: 7 })).value, 15);
    await until(
        () => world.log.output(mark).filter((line) => line.includes("start is 7")),
        (found) => found.length > 0,
        "the logpoint output",
    );
    assert.equal(world.log.stops(mark).length, 0);
}

async function servedLibrary(): Promise<void> {
    const session = await breakIn("uses_remote", 2);
    let mark = world.log.mark();
    const running = world.call("uses_remote");
    const { threadId } = await world.log.awaitStop(mark, "uses_remote to stop");
    mark = world.log.mark();
    await step(session, "stepIn", threadId);
    await world.log.awaitStop(mark, "the step into remote_lib");
    const frame = await topFrame(session, threadId);
    assert.equal(frame.source?.path, undefined);
    assert.ok((frame.source?.sourceReference ?? 0) > 0);
    const served = (await session.customRequest("source", {
        sourceReference: frame.source?.sourceReference,
        source: frame.source,
    })) as { content: string };
    assert.match(served.content, /unused/);
    await resume(session, threadId);
    assert.equal((await running).value, 6);
}

suite("MPP debugger: stepping and breakpoints", () => {
    suiteSetup(async () => {
        await world.setUp();
        await world.client.project(world.project).procedures().save({
            name: "remote_lib",
            source: "export function triple(x) {\n    const t = x * 3;\n    const unused = 0;\n    return t;\n}\n",
        });
    });
    teardown(() => world.cleanUp());
    suiteTeardown(() => world.tearDown());

    test(
        "a breakpoint stops a call, inspection works, and stepping in opens the other module",
        inspectAndStepIntoAnotherModule,
    );
    test("step over and step out", stepOverAndOut);
    test("the Pause button stops a running loop", pauseButton);
    test("conditional and hit-count breakpoints, and the Thrown errors filter", conditionsHitCountsAndThrownErrors);
    test("a logpoint prints in the debug console and never pauses", logpoint);
    test("a library that differs from the mirror is served from the server", servedLibrary);
});
