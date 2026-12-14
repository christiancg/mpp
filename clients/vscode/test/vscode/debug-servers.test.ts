import { strict as assert } from "node:assert";
import { randomBytes } from "node:crypto";
import { mkdtempSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { MppClient } from "mpp-client";
import * as vscode from "vscode";
import { evaluate, locals, resume, settled, sleep, step, topFrame, until } from "./support/dap.js";
import { suite, suiteSetup, suiteTeardown, teardown, test } from "./support/mocha.js";
import { SOURCES } from "./support/sources.js";
import { ADMIN, connect, DebugWorld, freePort, PASSWORD, ServerProcess } from "./support/world.js";

const LOCKED = "servers_locked";
const DEV = "debugdev";
const DEV_PASSWORD = "Dbg-Dev-Pass-7xQ";
const SECRET = "vscode-suite-cluster-secret-of-32-plus-chars";
const world = new DebugWorld({
    connection: "servers",
    projects: ["servers_shop", LOCKED],
    sources: ["greet", "calc"],
});

async function withServer(
    name: string,
    overrides: Record<string, string>,
    body: (server: ServerProcess, client: MppClient) => Promise<void>,
    tls = false,
): Promise<void> {
    const server = await ServerProcess.start(overrides);
    let client: MppClient | undefined;
    try {
        client = await MppClient.connect({
            hosts: [{ host: "localhost", port: server.port }],
            credentials: { username: ADMIN, password: PASSWORD },
            ...(tls ? { tls: { insecure: true } } : {}),
        });
        await world.seed(client, world.project);
        await world.addConnection(
            { name, host: "localhost", port: server.port, username: ADMIN, ...(tls ? { tls, insecure: true } : {}) },
            PASSWORD,
        );
        await body(server, client);
    } finally {
        await world.stopAll().catch(() => undefined);
        await client?.close().catch(() => undefined);
        await server.stop();
    }
}

async function pauseLimit(): Promise<void> {
    await withServer("limited", { scriptDebugMaxPauseMs: "1000" }, async (_server, client) => {
        await world.start({ connection: "limited" });
        vscode.debug.addBreakpoints([world.at("greet", 3)]);
        await sleep(400);
        const mark = world.log.mark();
        const running = client.project(world.project).procedures().call("greet", { name: "limit" });
        await world.log.awaitStop(mark, "the stop on the limited server");
        assert.equal((await running).value, "hi limit");
        assert.ok(world.log.output(mark).some((line) => line.includes("released the run (pauseLimit)")));
        assert.ok(world.log.exitedThreads(mark) > 0);
    });
}

async function serverShutdownAndCrash(): Promise<void> {
    for (const ending of ["shutdown", "crash"] as const) {
        await withServer(ending, {}, async (server) => {
            await world.start({ connection: ending });
            const mark = world.log.mark();
            if (ending === "crash") {
                server.kill();
            } else {
                await server.stop();
            }
            await world.awaitEnded(`the session to end on a ${ending}`);
            assert.equal(world.log.events(mark, "terminated").length, 1, ending);
            assert.ok(
                world.log.output(mark).some((line) => line.includes("debug session ended")),
                ending,
            );
        });
    }
}

async function sessionLimit(): Promise<void> {
    await withServer("single", { scriptDebugMaxSessions: "1" }, async () => {
        const first = await world.start({ connection: "single", name: "single one" });
        const mark = world.log.mark();
        assert.match(await world.refused({ connection: "single", name: "single two" }), /503-23/);
        assert.equal(world.log.responses(mark, "attach")[0]?.success, false);
        await vscode.debug.stopDebugging(first);
        await world.awaitEnded("the first session to end");
        await world.start({ connection: "single", name: "single three" });
    });
}

async function overTls(): Promise<void> {
    await withServer(
        "secure",
        { tlsEnabled: "true" },
        async (_server, client) => {
            const session = await world.start({ connection: "secure" });
            vscode.debug.addBreakpoints([world.at("greet", 3)]);
            await sleep(400);
            const mark = world.log.mark();
            const running = client.project(world.project).procedures().call("greet", { name: "tls" });
            const stop = await world.log.awaitStop(mark, "the stop over TLS");
            const frame = await topFrame(session, stop.threadId);
            assert.equal((await evaluate(session, frame.id, "who")).result, '"tls"');
            await resume(session, stop.threadId);
            assert.equal((await running).value, "hi tls");
        },
        true,
    );
}

async function aDeveloperWhoIsNotAnAdmin(): Promise<void> {
    await world.client
        .admin()
        .users()
        .create(DEV, DEV_PASSWORD, {
            projects: { [world.project]: "READ_WRITE" },
            scripts: { [world.project]: "MANAGE" },
        });
    const developer = await connect(world.server.port, DEV, DEV_PASSWORD);
    try {
        await world.addConnection(
            { name: "developer", host: "localhost", port: world.server.port, username: DEV },
            DEV_PASSWORD,
        );
        const session = await world.start({ connection: "developer" });
        vscode.debug.addBreakpoints([world.at("greet", 3)]);
        await sleep(400);
        let mark = world.log.mark();
        const own = developer.project(world.project).procedures().call("greet", { name: "dev" });
        const stop = await world.log.awaitStop(mark, "the developer's own run to stop");
        await resume(session, stop.threadId);
        assert.equal((await own).value, "hi dev");
        mark = world.log.mark();
        const admins = await settled(world.call("greet", { name: "admin" }), 5000);
        assert.ok(typeof admins === "object" && "value" in admins && admins.value.value === "hi admin");
        assert.equal(world.log.stops(mark).length, 0);
        await world.stopAll();
        mark = world.log.mark();
        assert.match(await world.refused({ connection: "developer", project: LOCKED }), /403-1/);
        assert.equal(world.log.responses(mark, "attach")[0]?.success, false);
    } finally {
        await developer.close();
        await world.client.admin().users().delete(DEV);
    }
}

async function startCluster(): Promise<ServerProcess[]> {
    const ports = [await freePort(), await freePort(), await freePort()];
    const resourceKeyPath = join(mkdtempSync(join(tmpdir(), "mpp-cluster-key-")), "resources.key");
    writeFileSync(resourceKeyPath, `${randomBytes(32).toString("base64")}\n`, { mode: 0o600 });
    const node = (index: number): Record<string, string> => ({
        clusterEnabled: "true",
        clusterPort: String(ports[index]),
        clusterBindAddress: "127.0.0.1",
        clusterAdvertisedAddress: "127.0.0.1",
        clusterSeeds: index === 0 ? "" : `127.0.0.1:${ports[0] ?? 0}`,
        clusterExpectedSize: "3",
        clusterSecret: SECRET,
        resourceKeyPath,
        gossipIntervalMs: "500",
        suspectTimeoutMs: "2000",
        deadTimeoutMs: "4000",
        deadProbeIntervalMs: "1000",
        scriptRoutingEnabled: index === 2 ? "false" : "true",
        maxMemory: "96mb",
    });
    const first = await ServerProcess.start(node(0));
    return [first, ...(await Promise.all([ServerProcess.start(node(1)), ServerProcess.start(node(2))]))];
}

async function aClusterForwardsDebugging(): Promise<void> {
    const project = "cluster_shop";
    const nodes = await startCluster();
    const clients: MppClient[] = [];
    try {
        for (const node of nodes) {
            clients.push(await connect(node.port));
        }
        const [zero, , two] = clients;
        assert.ok(zero && two);
        const saved = async (): Promise<boolean> => {
            await zero
                .project(project)
                .create()
                .catch(() => undefined);
            return zero
                .project(project)
                .procedures()
                .save({ name: "calc", script: SOURCES.calc })
                .then(
                    () => true,
                    () => false,
                );
        };
        await until(saved, (ok) => ok, "the cluster to accept the procedure", 90_000);
        await until(
            () =>
                two
                    .project(project)
                    .procedures()
                    .list()
                    .then(
                        (list) => list.some((p) => p.name === "calc"),
                        () => false,
                    ),
            (seen) => seen,
            "node-2 to see the procedure",
            60_000,
        );
        await world.addConnection(
            { name: "cluster", host: "localhost", port: nodes[0]?.port ?? 0, username: ADMIN },
            PASSWORD,
        );
        await world.mirror("cluster", project);
        const session = await world.start({ connection: "cluster", project, root: world.rootOf(project) });
        vscode.debug.addBreakpoints([world.at("calc", 3, { project })]);
        await sleep(2000);
        let mark = world.log.mark();
        const call = two.project(project).procedures().call("calc", { n: 7 });
        const { threadId } = await world.log.awaitStop(mark, "the stop of a run on node-2");
        assert.equal((await two.admin().scripts().list()).length, 1);
        const frame = await topFrame(session, threadId);
        assert.equal(frame.line, 3);
        assert.ok((await locals(session, frame.id)).some((v) => v.name === "v" && v.value === "7"));
        assert.equal((await evaluate(session, frame.id, "v + 1", "repl")).result, "8");
        mark = world.log.mark();
        await step(session, "next", threadId);
        await world.log.awaitStop(mark, "the forwarded step");
        assert.equal((await evaluate(session, (await topFrame(session, threadId)).id, "doubled")).result, "14");
        await resume(session, threadId);
        assert.equal((await call).value, 21);
        mark = world.log.mark();
        const held = two.project(project).procedures().call("calc", { n: 2 });
        await world.log.awaitStop(mark, "the second stop on node-2");
        nodes[0]?.kill();
        await world.awaitEnded("the editor session to end with node-0");
        assert.equal((await held).value, 6);
    } finally {
        await world.stopAll().catch(() => undefined);
        for (const client of clients) {
            await client.close().catch(() => undefined);
        }
        for (const node of nodes) {
            await node.stop();
        }
    }
}

suite("MPP debugger: limits, failures, users, TLS and clusters", () => {
    suiteSetup(() => world.setUp());
    teardown(() => world.cleanUp());
    suiteTeardown(() => world.tearDown());

    test("the pause limit releases a run and the editor says so", pauseLimit);
    test("a server shutdown or crash ends the session", serverShutdownAndCrash);
    test("a second session over the limit is refused until the first ends", sessionLimit);
    test("debugging over TLS", overTls);
    test("a developer who is not an admin debugs only their own runs", aDeveloperWhoIsNotAnAdmin);
    test(
        "a run on another cluster node stops in the editor, and the debugger's node dying frees it",
        aClusterForwardsDebugging,
    );
});
