import { strict as assert } from "node:assert";
import { existsSync, rmSync, symlinkSync } from "node:fs";
import { join } from "node:path";
import type { Document } from "mpp-client";
import * as vscode from "vscode";
import {
    evaluate,
    failureOf,
    locals,
    named,
    resume,
    sleep,
    topFrame,
    until,
    variables,
    type PlacedBreakpoint,
} from "./support/dap.js";
import { suite, suiteSetup, suiteTeardown, teardown, test } from "./support/mocha.js";
import { SOURCES } from "./support/sources.js";
import { DebugWorld } from "./support/world.js";

const OTHER = "inspect_other";
const world = new DebugWorld({
    connection: "inspecting",
    projects: ["inspect_shop", OTHER],
    sources: ["pricing", "quote", "greet", "shapes"],
});

async function replaceText(uri: vscode.Uri, text: string): Promise<void> {
    const document = await vscode.workspace.openTextDocument(uri);
    await vscode.window.showTextDocument(document);
    const edit = new vscode.WorkspaceEdit();
    edit.replace(uri, new vscode.Range(0, 0, document.lineCount, 0), text);
    await vscode.workspace.applyEdit(edit);
    await document.save();
}

async function pausedAt(name: string, line: number, args: Document = {}) {
    const session = await world.start();
    vscode.debug.addBreakpoints([world.at(name, line)]);
    await sleep(300);
    const mark = world.log.mark();
    const running = world.call(name, args);
    const stop = await world.log.awaitStop(mark, `${name} to stop`);
    const frame = await topFrame(session, stop.threadId);
    return { session, running, threadId: stop.threadId, frameId: frame.id };
}

async function nestedChunkedAndCollections(): Promise<void> {
    const { session, running, threadId, frameId } = await pausedAt("shapes", 5);
    const scope = await locals(session, frameId);
    const nested = named(scope, "nested");
    const a = named(await variables(session, nested.variablesReference), "a");
    const b = named(await variables(session, a.variablesReference), "b");
    const third = named(await variables(session, b.variablesReference), "2");
    assert.equal(named(await variables(session, third.variablesReference), "c").value, '"deep"');
    const many = named(scope, "many");
    assert.equal(many.indexedVariables, 150);
    const chunk = await variables(session, many.variablesReference, { filter: "indexed", start: 100, count: 50 });
    assert.equal(chunk.length, 50);
    assert.equal(chunk[0]?.value, "100");
    const map = await variables(session, named(scope, "map").variablesReference);
    assert.ok(map.length > 0);
    const set = await variables(session, named(scope, "set").variablesReference, {
        filter: "indexed",
        start: 0,
        count: 10,
    });
    assert.deepEqual(
        set.map((v) => v.value),
        ['"x"', '"y"'],
    );
    const watch = await evaluate(session, frameId, "nested.a");
    assert.ok((await variables(session, watch.variablesReference)).some((v) => v.name === "b"));
    await resume(session, threadId);
    assert.equal((await running).value, 150);
}

async function debugConsole(): Promise<void> {
    const { session, running, threadId, frameId } = await pausedAt("greet", 3, { name: "ann" });
    assert.equal((await evaluate(session, frameId, "who.toUpperCase()", "repl")).result, '"ANN"');
    assert.match(await failureOf(evaluate(session, frameId, "who.nope()", "repl")), /TypeError/);
    assert.match(await failureOf(evaluate(session, frameId, "who +", "repl")), /SyntaxError/);
    assert.match(await failureOf(evaluate(session, frameId, "missing + 1", "watch")), /ReferenceError/);
    assert.equal((await evaluate(session, frameId, "who", "hover")).result, '"ann"');
    const args = await evaluate(session, frameId, "args", "repl");
    assert.equal(named(await variables(session, args.variablesReference), "name").value, '"ann"');
    await resume(session, threadId);
    assert.equal((await running).value, "hi ann");
    assert.match(
        await failureOf(session.customRequest("evaluate", { expression: "1 + 1", context: "repl" })),
        /pause a run/,
    );
}

async function placedFor(content: string | undefined): Promise<PlacedBreakpoint | undefined> {
    if (content !== undefined) {
        await vscode.workspace.fs.writeFile(world.file("greet"), Buffer.from(content));
    }
    vscode.debug.removeBreakpoints(vscode.debug.breakpoints);
    await sleep(300);
    const mark = world.log.mark();
    vscode.debug.addBreakpoints([world.at("greet", 3)]);
    return (await world.log.awaitPlaced(mark, "setBreakpoints"))[0];
}

async function staleLocalFiles(): Promise<void> {
    const settings = vscode.workspace.getConfiguration("mpp");
    await settings.update("pushOnSave", false, vscode.ConfigurationTarget.Global);
    const original = await vscode.workspace.fs.readFile(world.file("greet"));
    try {
        await world.start();
        for (const content of [`// local only\n${SOURCES.greet}`, SOURCES.greet.replace(/\n/g, "\r\n")]) {
            const placed = await placedFor(content);
            assert.ok(placed);
            assert.equal(placed.verified, false);
            assert.match(placed.message ?? "", /differs from the server's version/);
        }
        await vscode.workspace.fs.writeFile(world.file("greet"), original);
        assert.equal((await placedFor(undefined))?.verified, true);
    } finally {
        await vscode.workspace.fs.writeFile(world.file("greet"), original);
        await settings.update("pushOnSave", undefined, vscode.ConfigurationTarget.Global);
    }
}

async function pathsOfTheSameFile(): Promise<void> {
    const link = `${world.rootOf(world.project)}-link`;
    symlinkSync(world.rootOf(world.project), link, "junction");
    try {
        const session = await world.start({ root: link });
        const local = world.pathOf(world.project, "greet");
        const variants = [local, local.replace(/\\/g, "/")];
        const shouted = join(world.rootOf(world.project), "PROCEDURES", "GREET.JS");
        if (existsSync(shouted)) {
            variants.push(shouted);
        }
        for (const path of variants) {
            const answer = (await session.customRequest("setBreakpoints", {
                source: { name: "greet.js", path },
                breakpoints: [{ line: 3 }],
            })) as { breakpoints: PlacedBreakpoint[] };
            assert.equal(answer.breakpoints[0]?.verified, true, path);
        }
        const outside = (await session.customRequest("setBreakpoints", {
            source: { name: "greet.js", path: world.pathOf(OTHER, "greet") },
            breakpoints: [{ line: 2 }],
        })) as { breakpoints: PlacedBreakpoint[] };
        assert.equal(outside.breakpoints[0]?.verified, false);
        const mark = world.log.mark();
        const running = world.call("greet", { name: "link" });
        const stop = await world.log.awaitStop(mark, "the stop through the link");
        await resume(session, stop.threadId);
        assert.equal((await running).value, "hi link");
    } finally {
        await world.stopAll();
        rmSync(link, { force: true });
    }
}

async function pushed(name: string, source: string): Promise<void> {
    await replaceText(world.file(name), source);
    await until(
        async () =>
            (await world.client.project(world.project).procedures().list({ includeSource: true })).find(
                (p) => p.name === name,
            )?.source,
        (onServer) => onServer === source,
        `the push of ${name} to reach the server`,
    );
}

async function breakpointsChangedAndAPushWhilePaused(): Promise<void> {
    const session = await world.start();
    let mark = world.log.mark();
    assert.equal((await world.call("quote", { n: 1 })).value, 3);
    assert.equal(world.log.stops(mark).length, 0);
    vscode.debug.addBreakpoints([world.at("quote", 4)]);
    await sleep(300);
    mark = world.log.mark();
    const running = world.call("quote", { n: 2 });
    const { threadId } = await world.log.awaitStop(mark, "the added breakpoint");
    const edited = SOURCES.quote.replace("return value + 1;", "return value + 100;");
    try {
        await pushed("quote", edited);
        await resume(session, threadId);
        assert.equal((await running).value, 5);
        vscode.debug.removeBreakpoints(vscode.debug.breakpoints);
        await sleep(300);
        mark = world.log.mark();
        assert.equal((await world.call("quote", { n: 2 })).value, 104);
        assert.equal(world.log.stops(mark).length, 0);
    } finally {
        await pushed("quote", SOURCES.quote);
    }
}

async function stoppingDetaches(): Promise<void> {
    await world.start();
    vscode.debug.addBreakpoints([world.at("quote", 4)]);
    await sleep(300);
    await vscode.debug.stopDebugging();
    await world.awaitEnded("the session to end");
    vscode.debug.addBreakpoints([world.at("quote", 4)]);
    assert.equal((await world.call("quote", { n: 1 })).value, 3);
}

suite("MPP debugger: inspecting and mapping files", () => {
    suiteSetup(() => world.setUp());
    teardown(() => world.cleanUp());
    suiteTeardown(() => world.tearDown());

    test("nested objects, chunked arrays, maps, sets and an expanded watch", nestedChunkedAndCollections);
    test("the Debug Console shows values, errors and expandable results, and hover works", debugConsole);
    test("a local file edited or converted to CRLF and not pushed marks its breakpoints unverified", staleLocalFiles);
    test("a link to the mirror, slashes and letter case all reach the same procedure", pathsOfTheSameFile);
    test(
        "breakpoints added mid-session stop runs, and a push while paused keeps the paused version",
        breakpointsChangedAndAPushWhilePaused,
    );
    test("stopping the debugger detaches, so breakpoints no longer pause runs", stoppingDetaches);
});
