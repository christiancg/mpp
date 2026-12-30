import { afterEach, describe, expect, test } from "vitest";
import { connectWith, MppClient } from "../../src/client.js";
import {
    AuthenticationError,
    ConnectionLostError,
    field,
    MppError,
    UnknownOutcomeError,
    Update,
} from "../../src/index.js";
import type { JsonObject } from "../../src/internal/values-codec.js";
import { FakeServer, type Responder } from "../support/fake-server.js";
import { error, ok } from "../support/recording-channel.js";

let server: FakeServer | undefined;
let client: MppClient | undefined;

async function start(
    replies: Record<string, (request: JsonObject) => JsonObject> = {},
    credentials = true,
): Promise<MppClient> {
    const responder: Responder = (request, session) => {
        const reply = replies[request.type as string];
        session.send(reply === undefined ? ok(request) : reply(request));
    };
    server = await FakeServer.start(responder);
    client = await connectWith(
        {
            hosts: server.hosts,
            poolSize: 2,
            ...(credentials ? { credentials: { username: "alice", password: "pw" } } : {}),
        },
        { backoff: () => Promise.resolve() },
    );
    return client;
}

afterEach(async () => {
    await client?.close();
    await server?.close();
    client = undefined;
    server = undefined;
});

describe("MppClient", () => {
    test("connect opens and authenticates one connection", async () => {
        const started = await start();
        expect(server?.requestsOfType("AUTHENTICATE")).toEqual([
            { type: "AUTHENTICATE", username: "alice", password: "pw" },
        ]);
        expect(started.settings.poolSize).toBe(2);
    });

    test("connect fails and cleans up when the login is refused", async () => {
        server = await FakeServer.start((request, session) => {
            session.send(error(request, "UNAUTHENTICATED", "401-1"));
        });
        await expect(
            MppClient.connect({ hosts: server.hosts, credentials: { username: "a", password: "b" } }),
        ).rejects.toBeInstanceOf(AuthenticationError);
    });

    test("reads the server-level information", async () => {
        const started = await start({
            LIST_PROJECTS: (request) => ok(request, { projects: ["shop", "crm"] }),
            SERVER_INFO: (request) => ok(request, { server: { state: "READY", version: "1.2", node: "n1" } }),
            GET_PROJECT_STATS: (request) => ok(request, { stats: { projects: 2 } }),
        });
        expect(await started.listProjects()).toEqual(["shop", "crm"]);
        expect(await started.serverInfo()).toEqual({
            state: "READY",
            version: "1.2",
            raw: { state: "READY", version: "1.2", node: "n1" },
        });
        expect(await started.projectStats()).toEqual({ projects: 2 });
        await started.changePassword("pw", "pw2");
        expect(server?.requestsOfType("SET_PASSWORD")).toEqual([
            { type: "SET_PASSWORD", username: "alice", currentPassword: "pw", newPassword: "pw2" },
        ]);
        expect(started.admin()).toBeDefined();
    });

    test("missing replies fall back to empty values", async () => {
        const started = await start();
        expect(await started.serverInfo()).toEqual({ state: undefined, version: undefined, raw: {} });
        expect(await started.projectStats()).toEqual({});
    });

    test("changePassword needs credentials", async () => {
        const started = await start({}, false);
        await expect(started.changePassword("a", "b")).rejects.toThrow(/no credentials/);
    });

    test("transaction commits when the body resolves", async () => {
        const started = await start({ START_TRANSACTION: (request) => ok(request, { transactionId: "tx-1" }) });
        const id = await started.transaction(async (tx) => {
            await tx.collection("shop", "orders").save({ _id: "o-1" });
            return tx.id;
        });
        expect(id).toBe("tx-1");
        const types = server?.sessions.at(-1)?.requests.map((request) => request.type);
        expect(types?.slice(-3)).toEqual(["START_TRANSACTION", "SAVE", "COMMIT_TRANSACTION"]);
    });

    test("transaction rolls back and rethrows the body's error, ignoring a failed rollback", async () => {
        const started = await start({ ROLLBACK_TRANSACTION: (request) => error(request, "ERROR", "409-4") });
        const failure = new Error("body failed");
        await expect(
            started.transaction(() => {
                throw failure;
            }),
        ).rejects.toBe(failure);
        expect(server?.requestsOfType("ROLLBACK_TRANSACTION")).toHaveLength(1);
        expect(server?.requestsOfType("COMMIT_TRANSACTION")).toHaveLength(0);
    });

    test("transaction does not commit what the body already ended", async () => {
        const started = await start();
        await started.transaction(async (tx) => {
            await tx.rollback();
        });
        await expect(
            started.transaction(async (tx) => {
                await tx.commit();
                throw new Error("after commit");
            }),
        ).rejects.toThrow(/after commit/);
        expect(server?.requestsOfType("COMMIT_TRANSACTION")).toHaveLength(1);
        expect(server?.requestsOfType("ROLLBACK_TRANSACTION")).toHaveLength(1);
    });

    test("a failed START_TRANSACTION returns the connection", async () => {
        const started = await start({ START_TRANSACTION: (request) => error(request, "ERROR", "409-3") });
        await expect(started.beginTransaction()).rejects.toThrow(/409-3/);
        await expect(started.listProjects()).resolves.toEqual([]);
    });

    test("an unknown commit outcome discards the connection without a rollback", async () => {
        const started = await start({ COMMIT_TRANSACTION: (request) => error(request, "ERROR", "500-33") });
        const transaction = await started.beginTransaction();
        await expect(transaction.commit()).rejects.toBeInstanceOf(UnknownOutcomeError);
        expect(transaction.isOpen).toBe(false);
        await transaction.close();
        expect(server?.requestsOfType("ROLLBACK_TRANSACTION")).toHaveLength(0);
        expect(() => transaction.collection("shop", "orders")).toThrow(/already committed or rolled back/);
        await expect(transaction.commit()).rejects.toBeInstanceOf(MppError);
    });

    test("await using rolls back an open transaction", async () => {
        const started = await start();
        {
            await using transaction = await started.beginTransaction();
            expect(transaction.isOpen).toBe(true);
        }
        expect(server?.requestsOfType("ROLLBACK_TRANSACTION")).toHaveLength(1);
    });

    test("a transaction collection reads and writes through the pinned connection", async () => {
        const started = await start({
            FIND_BY_ID: (request) => ok(request, { document: { _id: "o-1", total: 1 } }),
            AGGREGATE: (request) => ok(request, { results: [{ _id: "o-1" }] }),
            BULK_SAVE: (request) => ok(request, { insertedIds: ["a"], updatedIds: [] }),
        });
        const transaction = await started.beginTransaction();
        const orders = transaction.collection("shop", "orders", {
            encode: (order: { id: string }) => ({ _id: order.id }),
            decode: (document) => ({ id: document._id as string }),
        });
        expect([orders.projectName, orders.name]).toEqual(["shop", "orders"]);
        await orders.save({ id: "o-1" });
        expect(await orders.bulkSave([{ id: "a" }])).toEqual({ insertedIds: ["a"], updatedIds: [] });
        expect(await orders.findById("o-1")).toEqual({ id: "o-1" });
        expect(await orders.query().toArray()).toEqual([{ id: "o-1" }]);
        await orders.delete("o-1");
        await orders.deleteWhere(field("status").eq("closed"));
        await orders.updateWhere(field("status").eq("open"), { status: "closed" });
        await orders.update(field("status").eq("open"), Update.unset("note"));
        await orders.updateById("o-1", Update.increment("views", 1));
        await orders.insert({ id: "o-2" });
        await transaction.commit();
        const session = server?.sessions.find((candidate) =>
            candidate.requests.some((request) => request.type === "START_TRANSACTION"),
        );
        expect(session?.requests.map((request) => request.type).slice(-12)).toEqual([
            "START_TRANSACTION",
            "SAVE",
            "BULK_SAVE",
            "FIND_BY_ID",
            "AGGREGATE",
            "DELETE",
            "DELETE",
            "SAVE",
            "SAVE",
            "SAVE",
            "SAVE",
            "COMMIT_TRANSACTION",
        ]);
        expect(session?.requests.at(-2)).toMatchObject({ type: "SAVE", failOnUpdate: true, document: { _id: "o-2" } });
    });

    test("a lost connection during a transaction discards it", async () => {
        const started = await start();
        const transaction = await started.beginTransaction();
        server?.sessions.forEach((session) => {
            session.close();
        });
        await expect(transaction.commit()).rejects.toBeInstanceOf(ConnectionLostError);
    });

    test("requests after close fail fast", async () => {
        const started = await start();
        await started.close();
        await expect(started.listProjects()).rejects.toThrow(/the client is closed/);
    });
});
