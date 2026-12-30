import { strict as assert } from "node:assert";
import * as vscode from "vscode";
import { resume, sleep, topFrame, until, evaluate } from "./support/dap.js";
import { suite, suiteSetup, suiteTeardown, teardown, test } from "./support/mocha.js";
import { DebugWorld, PASSWORD } from "./support/world.js";

const world = new DebugWorld({
    connection: "launching",
    projects: ["launch_shop"],
    sources: ["pricing", "quote", "greet", "thrower"],
});

async function open(name: string): Promise<void> {
    await vscode.window.showTextDocument(await vscode.workspace.openTextDocument(world.file(name)));
}

async function debugProcedureCommand(): Promise<void> {
    await open("greet");
    vscode.debug.addBreakpoints([world.at("greet", 3)]);
    const mark = world.log.mark();
    const command = vscode.commands.executeCommand("mpp.debugProcedure", world.file("greet"));
    await sleep(700);
    await vscode.commands.executeCommand("workbench.action.acceptSelectedQuickOpenItem");
    await command;
    const stop = await world.log.awaitStop(mark, "the launched greet to stop");
    const [launch] = world.log.requests(mark, "launch");
    assert.equal(launch?.procedureName, "greet");
    const [session] = [...world.live];
    assert.ok(session);
    await resume(session, stop.threadId);
    await world.awaitEnded("the launch to end");
    assert.ok(world.log.output(mark).some((line) => line.includes("hi world")));
}

async function attachFromTheServerTree(): Promise<void> {
    const mark = world.log.mark();
    await vscode.commands.executeCommand("mpp.attachDebugger", {
        connection: world.options.connection,
        project: world.project,
    });
    await until(
        () => world.live.size,
        (size) => size > 0,
        "the attach from the tree",
    );
    assert.equal(world.log.responses(mark, "attach")[0]?.success, true);
}

async function attachFilledFromTheMirror(): Promise<void> {
    await open("greet");
    const mark = world.log.mark();
    const started = await vscode.debug.startDebugging(vscode.workspace.workspaceFolders?.[0], {
        type: "mpp",
        request: "attach",
        name: "bare attach",
    });
    assert.ok(started);
    const [attach] = await until(
        () => world.log.requests(mark, "attach"),
        (found) => found.length > 0,
        "the attach request",
    );
    assert.ok(attach);
    assert.equal(attach.connection, world.options.connection);
    assert.equal(attach.project, world.project);
}

async function pressF5(): Promise<void> {
    await open("greet");
    const mark = world.log.mark();
    const pressed = vscode.commands.executeCommand("workbench.action.debug.start");
    const launched = () => world.log.requests(mark, "launch").length > 0;
    await sleep(1500);
    if (!launched()) {
        await vscode.commands.executeCommand("workbench.action.acceptSelectedQuickOpenItem");
        await sleep(1000);
    }
    if (!launched()) {
        await vscode.commands.executeCommand("workbench.action.quickOpenSelectNext");
        await sleep(300);
        await vscode.commands.executeCommand("workbench.action.acceptSelectedQuickOpenItem");
    }
    await pressed;
    const [launch] = await until(
        () => world.log.requests(mark, "launch"),
        (found) => found.length > 0,
        "the F5 launch",
        15_000,
    );
    assert.equal(launch?.procedureName, "greet");
    await world.awaitEnded("the F5 launch to end");
    assert.ok(world.log.output(mark).some((line) => line.includes("hi world")));
}

async function launchWithArgs(): Promise<void> {
    vscode.debug.addBreakpoints([world.at("quote", 5)]);
    const mark = world.log.mark();
    const session = await world.start({
        request: "launch",
        name: "launch quote",
        procedureName: "quote",
        args: { n: 20 },
    });
    const stop = await world.log.awaitStop(mark, "the launched run to pause");
    const frame = await topFrame(session, stop.threadId);
    assert.equal((await evaluate(session, frame.id, "value")).result, "40");
    await resume(session, stop.threadId);
    await world.awaitEnded("the launch session to end");
    assert.ok(world.log.output(mark).some((line) => line.includes("41")));
    assert.equal(world.log.events(mark, "terminated").length, 1);
}

async function failingLaunch(): Promise<void> {
    const mark = world.log.mark();
    await world.start({ request: "launch", name: "fail", procedureName: "thrower", args: {} });
    await until(
        () => world.log.events(mark, "terminated"),
        (found) => found.length > 0,
        "the failed launch to end",
    );
    assert.ok(world.log.stderr(mark).some((line) => /thrower failed: .*bad value 1/.test(line)));
}

async function refusedConfigurations(): Promise<void> {
    let mark = world.log.mark();
    assert.match(await world.refused({ name: "wrong", connection: "nope" }), /no MPP connection named "nope"/);
    assert.equal(world.log.responses(mark, "attach")[0]?.success, false);
    await world.stopAll();

    await world.api.connections.forgetPassword(world.options.connection);
    try {
        mark = world.log.mark();
        const pending = world.refused({ name: "no password" });
        await sleep(800);
        await vscode.commands.executeCommand("workbench.action.closeQuickOpen");
        assert.match(await pending, /no password given/);
        assert.equal(world.log.responses(mark, "attach")[0]?.success, false);
    } finally {
        await world.api.connections.rememberPassword(world.options.connection, PASSWORD);
    }
    await world.stopAll();

    mark = world.log.mark();
    const started = await vscode.debug.startDebugging(vscode.workspace.workspaceFolders?.[0], {
        type: "mpp",
        request: "launch",
        name: "bad args",
        connection: world.options.connection,
        project: world.project,
        procedureName: "greet",
        args: "[1, 2]",
    });
    assert.equal(started, false);
    assert.equal(world.log.mark(), mark);
}

suite("MPP debugger: launching and attaching", () => {
    suiteSetup(() => world.setUp());
    teardown(() => world.cleanUp());
    suiteTeardown(() => world.tearDown());

    test("Debug Procedure prompts for args and launches the open procedure", debugProcedureCommand);
    test("Attach Debugger on a server tree project attaches", attachFromTheServerTree);
    test("an attach configuration without connection or project is filled from the mirror", attachFilledFromTheMirror);
    test("F5 with no launch.json launches the open procedure", pressF5);
    test("a launch with args stops at a breakpoint, prints the result and ends", launchWithArgs);
    test("a launch of a procedure that fails reports the error and ends", failingLaunch);
    test("a wrong connection, a missing password and args that are not an object are refused", refusedConfigurations);
});
