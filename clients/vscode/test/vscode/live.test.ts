import { strict as assert } from "node:assert";
import { get, type ClientRequest } from "node:http";
import * as vscode from "vscode";
import type { TreeNode } from "../../src/vscode/server-tree.js";
import { until } from "./support/dap.js";
import { suite, suiteSetup, suiteTeardown, teardown, test } from "./support/mocha.js";
import { DebugWorld } from "./support/world.js";

const world = new DebugWorld({
    connection: "live",
    projects: ["live_shop"],
    sources: [],
    collections: ["orders"],
    http: true,
});
const READER = "live_reader";
const READER_PASSWORD = "Reader-Pass-7xK2";
const STREAM_SOURCE = 'import { stream } from "live";\nstream({ collection: "orders", pipeline: [] });\n';

interface Stream {
    readonly request: ClientRequest;
    readonly ended: Promise<void>;
    hasEnded(): boolean;
}

function openStream(path: string): Promise<Stream> {
    return new Promise((resolve, reject) => {
        let ended = false;
        let finish: () => void = () => undefined;
        const endedPromise = new Promise<void>((done) => {
            finish = () => {
                ended = true;
                done();
            };
        });
        const request = get(
            `http://127.0.0.1:${String(world.httpPort)}/${world.project}${path}`,
            { headers: { accept: "text/event-stream" } },
            (response) => {
                let text = "";
                response.setEncoding("utf8");
                response.on("data", (chunk: string) => {
                    text += chunk;
                    if (text.includes("data:")) {
                        resolve({ request, ended: endedPromise, hasEnded: () => ended });
                    }
                });
                response.on("end", finish);
                response.on("close", finish);
                response.on("error", finish);
                if (response.statusCode !== 200) {
                    reject(new Error(`the stream answered ${String(response.statusCode)}`));
                }
            },
        );
        request.on("error", (failure) => {
            finish();
            reject(failure);
        });
    });
}

type Window = Record<"showWarningMessage" | "showInformationMessage", (...args: unknown[]) => Thenable<unknown>>;

async function withDialogs<V>(answer: string | undefined, body: () => Thenable<V>): Promise<{ shown: string[] }> {
    const window = vscode.window as unknown as Window;
    const { showWarningMessage, showInformationMessage } = window;
    const shown: string[] = [];
    window.showWarningMessage = (message: unknown, options: unknown) => {
        assert.deepEqual(options, { modal: true });
        shown.push(String(message));
        return Promise.resolve(answer);
    };
    window.showInformationMessage = (message: unknown) => {
        shown.push(String(message));
        return Promise.resolve(undefined);
    };
    try {
        await body();
    } finally {
        window.showWarningMessage = showWarningMessage;
        window.showInformationMessage = showInformationMessage;
    }
    return { shown };
}

async function entrypointsGroup(connection: string): Promise<Extract<TreeNode, { type: "group" }>> {
    const children = await world.api.tree.getChildren({ type: "project", connection, project: world.project });
    const group = children.find((child) => child.type === "group" && child.group === "entrypoints");
    assert.ok(group?.type === "group");
    return group;
}

async function entrypointItems(connection: string): Promise<Map<string, Extract<TreeNode, { type: "item" }>>> {
    const nodes = await world.api.tree.getChildren(await entrypointsGroup(connection));
    return new Map(nodes.flatMap((node) => (node.type === "item" ? [[node.item.name, node] as const] : [])));
}

async function described(name: string, wanted: string): Promise<Extract<TreeNode, { type: "item" }>> {
    const read = async () => (await entrypointItems(world.options.connection)).get(name);
    const node = await until(
        read,
        (found) => found !== undefined && world.api.tree.getTreeItem(found).description === wanted,
        `${name} to show "${wanted}"`,
    );
    assert.ok(node);
    return node;
}

suite("live entrypoints", () => {
    const streams: Stream[] = [];

    async function opened(path: string): Promise<Stream> {
        const stream = await openStream(path);
        streams.push(stream);
        return stream;
    }

    suiteSetup(async () => {
        await world.setUp();
        const project = world.client.project(world.project);
        await project.procedures().save({ name: "feed", source: STREAM_SOURCE });
        await project.procedures().save({ name: "plain", source: "return 'plain';" });
        const entrypoints = project.entrypoints();
        await entrypoints.save({
            name: "orderLive",
            method: "GET",
            path: "/orders/live",
            procedureName: "feed",
            live: true,
        });
        await entrypoints.save({
            name: "cartLive",
            method: "GET",
            path: "/cart/live",
            procedureName: "feed",
            live: true,
        });
        await entrypoints.save({ name: "plain", method: "GET", path: "/plain", procedureName: "plain" });
        await world.client
            .admin()
            .users()
            .create(READER, READER_PASSWORD, { projectPermissions: { [world.project]: "READ" } });
        await world.addConnection(
            { name: READER, host: "localhost", port: world.server.port, username: READER },
            READER_PASSWORD,
        );
    });

    teardown(async () => {
        streams.splice(0).forEach((stream) => stream.request.destroy());
        await Promise.resolve();
    });

    suiteTeardown(() => world.tearDown());

    test("a manager sees live entrypoints with their open streams and can close them", async () => {
        const group = await entrypointsGroup(world.options.connection);
        assert.equal(world.api.tree.getTreeItem(group).contextValue, "group.entrypoints.live");
        const before = await entrypointItems(world.options.connection);
        const plain = before.get("plain");
        assert.ok(plain);
        assert.equal(world.api.tree.getTreeItem(plain).description, undefined);
        assert.equal(world.api.tree.getTreeItem(plain).contextValue, "item.entrypoint");

        const order = await opened("/orders/live");
        const carts = [await opened("/cart/live"), await opened("/cart/live")];
        const orderNode = await described("orderLive", "live, 1 open");
        await described("cartLive", "live, 2 open");
        assert.equal(world.api.tree.getTreeItem(orderNode).contextValue, "item.entrypoint.live");

        const declined = await withDialogs(undefined, () =>
            vscode.commands.executeCommand("mpp.closeLiveStreams", orderNode),
        );
        assert.equal(declined.shown.length, 1);
        assert.equal(order.hasEnded(), false);

        const closedOne = await withDialogs("Close", () =>
            vscode.commands.executeCommand("mpp.closeLiveStreams", orderNode),
        );
        assert.match(closedOne.shown[0] ?? "", /the live streams of orderLive on live_shop@live/);
        assert.equal(closedOne.shown[1], "Closed 1 live stream.");
        await order.ended;
        assert.equal(
            carts.some((cart) => cart.hasEnded()),
            false,
        );
        await described("orderLive", "live, 0 open");

        const closedAll = await withDialogs("Close", () =>
            vscode.commands.executeCommand("mpp.closeAllLiveStreams", group),
        );
        assert.match(closedAll.shown[0] ?? "", /every live stream on live_shop@live/);
        assert.equal(closedAll.shown[1], "Closed 2 live streams.");
        await Promise.all(carts.map((cart) => cart.ended));
        await described("cartLive", "live, 0 open");
    });

    test("a user without script MANAGE sees no counts and no close commands", async () => {
        const group = await entrypointsGroup(READER);
        assert.equal(world.api.tree.getTreeItem(group).contextValue, "group.entrypoints");
        const order = (await entrypointItems(READER)).get("orderLive");
        assert.ok(order);
        const item = world.api.tree.getTreeItem(order);
        assert.equal(item.description, "live");
        assert.equal(item.contextValue, "item.entrypoint");
    });
});
