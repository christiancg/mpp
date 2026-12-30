import { beforeAll, describe, expect, test } from "vitest";
import {
    type Project,
    EntrypointMethod,
    MiddlewarePhase,
    MppError,
    TriggerEvent,
    TriggerRunDecision,
    TriggerRunStatus,
    TriggerTiming,
} from "../../src/index.js";
import { eventually, serverIt } from "./server-it.js";

const it = serverIt({ triggersEnabled: "true", triggerMaxAttempts: "1", triggerRetryBackoffMs: "100" });
let shop: Project;

beforeAll(async () => {
    shop = it.client.project("script_it");
    await shop.create();
    await shop.collection("orders").create();
    await shop.collection("audit").create();
});

async function expectTriggerTests(orders: ReturnType<Project["collection"]>): Promise<void> {
    const rejected = await orders.triggers().test("guard", TriggerEvent.CREATED, { _id: "t1" });
    expect(rejected).toMatchObject({ decision: "REJECT", document: undefined });
    expect(rejected.reason).toContain("total missing");
    expect(Array.isArray(rejected.stack)).toBe(true);
    expect(await orders.triggers().test("guard", TriggerEvent.CREATED, { _id: "t2", total: 1 })).toMatchObject({
        decision: "ACCEPT",
        reason: undefined,
        stack: [],
    });
}

describe("scripting", () => {
    test("runScript returns its value and logs", async () => {
        const result = await shop.runScript(
            'import args from "args";\nconsole.log("hi " + args.name);\nreturn { greeting: "hello " + args.name };',
            { name: "Ana" },
        );
        expect(result.value).toEqual({ greeting: "hello Ana" });
        expect(result.logs[0]).toBe("hi Ana");
        expect((await shop.runScript("return 1 + 1;")).value).toBe(2);
    });

    test("procedures are saved, listed, called and deleted", async () => {
        const version = await shop.procedures().save({
            name: "double_it",
            source: 'import args from "args";\nreturn args.n * 2;',
            description: "doubles",
        });
        expect(version).toBeGreaterThan(0);
        expect((await shop.procedures().list()).some((procedure) => procedure.name === "double_it")).toBe(true);
        const sources = await shop.procedures().list({ includeSource: true });
        expect(sources.find((procedure) => procedure.name === "double_it")?.source).toBeDefined();
        expect((await shop.procedures().call("double_it", { n: 21 })).value).toBe(42);
        await expect(
            shop.procedures().save({ name: "double_it", source: "return 0;", ifVersion: version + 10 }),
        ).rejects.toBeInstanceOf(MppError);
        await shop.procedures().delete("double_it");
        await expect(shop.procedures().call("double_it")).rejects.toBeInstanceOf(MppError);
    });

    test("triggers fire, test, reject and list", async () => {
        await shop.procedures().save({
            name: "audit_write",
            source:
                'import db from "db";\nimport args from "args";\n' +
                'db.save(db.name, "audit", { _id: args.id, event: args.event });\nreturn true;',
        });
        await shop.procedures().save({
            name: "require_total",
            source:
                "export default function (document) {\n" +
                '  if (document.total == null) { throw new Error("total missing"); }\n  return true;\n}',
        });
        const orders = shop.collection("orders");
        const saved = await orders
            .triggers()
            .save({ name: "audit", procedureName: "audit_write", events: [TriggerEvent.CREATED] });
        expect(saved.version).toBeGreaterThan(0);
        await orders.triggers().save({
            name: "guard",
            procedureName: "require_total",
            events: [TriggerEvent.CREATED],
            timing: TriggerTiming.BEFORE,
        });
        expect(await orders.triggers().list()).toHaveLength(2);
        expect((await shop.listTriggers()).map((trigger) => trigger.name)).toEqual(
            expect.arrayContaining(["audit", "guard"]) as string[],
        );
        await expectTriggerTests(orders);
        const refused = orders.save({ _id: "o1" });
        await expect(refused).rejects.toMatchObject({ rawCode: "400-21" });
        await expect(refused).rejects.toThrow(/total missing/);
        await orders.save({ _id: "o2", total: 5 });
        const audit = shop.collection("audit");
        expect(
            await eventually(
                () => audit.findById("o2"),
                (row) => row !== undefined,
            ),
        ).toBeDefined();
        await orders.triggers().delete("audit");
        await orders.triggers().delete("guard");
        expect(await orders.triggers().list()).toEqual([]);
    });

    test("dead-lettered trigger runs are listed and resolved", async () => {
        await shop.procedures().save({ name: "always_fails", source: 'throw new Error("boom");' });
        const notes = shop.collection("notes");
        await notes.create();
        await notes.triggers().save({ name: "failing", procedureName: "always_fails", events: [TriggerEvent.CREATED] });
        await notes.save({ _id: "n1" });
        const runs = it.client.admin().triggerRuns();
        const dead = await eventually(
            () => runs.list(TriggerRunStatus.DEAD_LETTERED),
            (list) => list.length > 0,
        );
        expect(dead.length).toBeGreaterThan(0);
        expect((await runs.list()).length).toBeGreaterThanOrEqual(dead.length);
        expect(await runs.resolve(dead[0]?.triggerRunId ?? "", TriggerRunDecision.DISCARD)).toBe(true);
    });

    test("entrypoints are saved by name and inline, listed, refused on a route conflict and deleted", async () => {
        await shop.procedures().save({ name: "noop", source: "return 0;" });
        const entrypoints = shop.entrypoints();
        const ping = await entrypoints.save({
            name: "ping",
            method: EntrypointMethod.GET,
            path: "/ping",
            procedureName: "noop",
        });
        expect(ping.version).toBe(1);
        const echo = await entrypoints.save({
            name: "echo",
            method: EntrypointMethod.POST,
            path: "/echo",
            procedure: { name: "echo_proc", source: 'import args from "args";\nreturn { body: args.body };' },
        });
        expect(echo.procedureVersion).toBe(1);
        expect((await shop.procedures().list()).some((procedure) => procedure.name === "echo_proc")).toBe(true);
        const listed = await entrypoints.list();
        expect(listed).toHaveLength(2);
        const taken = entrypoints.save({
            name: "echo_two",
            method: EntrypointMethod.POST,
            path: "/echo-two",
            procedure: { name: "echo_proc", source: "return 0;", ifVersion: 0 },
        });
        await expect(taken).rejects.toMatchObject({ rawCode: "409-8" });
        await expect(taken).rejects.toThrow(/echo_proc/);
        expect(listed.find((entrypoint) => entrypoint.name === "ping")?.url).toBe("/script_it/ping");
        const conflict = entrypoints.save({
            name: "ping_again",
            method: EntrypointMethod.GET,
            path: "/ping",
            procedureName: "noop",
        });
        await expect(conflict).rejects.toBeInstanceOf(MppError);
        await expect(conflict).rejects.toMatchObject({ rawCode: "409-19" });
        await entrypoints.delete("ping");
        await entrypoints.delete("echo");
        expect(await entrypoints.list()).toEqual([]);
        expect((await shop.procedures().list()).some((procedure) => procedure.name === "echo_proc")).toBe(true);
    });

    test("middlewares are saved inline and by name, listed in execution order, refused when invalid and deleted", async () => {
        const middlewares = shop.middlewares();
        const cors = await middlewares.save({
            name: "cors",
            phase: MiddlewarePhase.EGRESS,
            procedure: {
                name: "cors_proc",
                source: 'import { next } from "middleware";\nnext({headers: {"access-control-allow-origin": "*"}});',
            },
        });
        expect(cors).toEqual({ version: 1, procedureVersion: 1 });
        await shop.procedures().save({ name: "check_token", source: 'import { next } from "middleware";\nnext({});' });
        await middlewares.save({
            name: "auth",
            phase: MiddlewarePhase.INGRESS,
            order: 10,
            match: { pathPrefix: "/orders", exclude: [{ entrypoints: ["listOrders"] }] },
            procedureName: "check_token",
        });
        const listed = await middlewares.list();
        expect(listed.map((middleware) => middleware.name)).toEqual(["auth", "cors"]);
        expect(listed[0]?.match).toEqual({ pathPrefix: "/orders", exclude: [{ entrypoints: ["listOrders"] }] });
        expect(listed[0]?.order).toBe(10);
        expect(listed[1]?.match).toBeUndefined();
        expect(listed[1]?.procedureName).toBe("cors_proc");
        const invalid = middlewares.save({
            name: "bad",
            phase: MiddlewarePhase.INGRESS,
            procedureName: "check_token",
            match: { exclude: [{}] },
        });
        await expect(invalid).rejects.toMatchObject({ rawCode: "400-49" });
        await middlewares.delete("auth");
        await middlewares.delete("cors");
        expect(await middlewares.list()).toEqual([]);
        expect((await shop.procedures().list()).some((procedure) => procedure.name === "cors_proc")).toBe(true);
    });

    test("a long script is listed and cancelled", async () => {
        const running = shop.runScript("let i = 0;\nwhile (true) { i++; }").catch(() => undefined);
        const scripts = await eventually(
            () => it.client.admin().scriptRuns().list(),
            (list) => list.length > 0,
        );
        expect(scripts.length).toBeGreaterThan(0);
        expect(
            await it.client
                .admin()
                .scriptRuns()
                .cancel(scripts[0]?.runId ?? ""),
        ).toBe(true);
        await running;
    });
});

describe("schedules", () => {
    test("schedules are saved, listed and deleted", async () => {
        await shop.procedures().save({ name: "noop", source: "return 0;" });
        expect(
            await shop.schedules().save({ name: "hourly", procedureName: "noop", cron: "0 * * * *", args: { a: 1 } }),
        ).toBeGreaterThan(0);
        await shop.schedules().save({ name: "poll", procedureName: "noop", intervalMs: 300_000 });
        expect(await shop.schedules().list()).toHaveLength(2);
        const scheduled = await shop.schedules().list({ includeArgs: true });
        expect(scheduled.map(({ raw }) => raw.args)).toContainEqual({ a: 1 });
        await shop.schedules().delete("hourly");
        await shop.schedules().delete("poll");
        expect(await shop.schedules().list()).toEqual([]);
    });
});

describe("live entrypoints", () => {
    test("a live entrypoint is saved and listed, refused on POST, and its streams close and show in the stats", async () => {
        const entrypoints = shop.entrypoints();
        await entrypoints.save({
            name: "orders_live",
            method: EntrypointMethod.GET,
            path: "/orders/live",
            procedure: {
                name: "orders_live_proc",
                source: 'import { stream } from "live";\nstream({ collection: "orders", pipeline: [] });',
            },
            live: true,
        });
        const listed = await entrypoints.list();
        expect(listed.find((entrypoint) => entrypoint.name === "orders_live")?.live).toBe(true);
        expect(listed.find((entrypoint) => entrypoint.name === "orders_live")?.raw.live).toBe(true);
        const post = entrypoints.save({
            name: "orders_live_post",
            method: EntrypointMethod.POST,
            path: "/orders/live",
            procedureName: "orders_live_proc",
            live: true,
        });
        await expect(post).rejects.toMatchObject({ rawCode: "400-46" });
        expect(await entrypoints.closeLiveStreams("orders_live")).toBe(0);
        expect(await entrypoints.closeLiveStreams()).toBe(0);
        expect(await it.client.admin().scriptRuns().closeLiveStreams()).toBe(0);
        await expect(it.client.project("no_such_live").entrypoints().closeLiveStreams()).rejects.toMatchObject({
            rawCode: "404-4",
        });
        const stats = await it.client.projectStats();
        expect(stats.liveStreams).toMatchObject({ open: 0, refused: 0 });
        const projects = stats.projects as { name: string; liveStreams?: { open: number; entrypoints: unknown[] } }[];
        const project = projects.find((candidate) => candidate.name === "script_it");
        expect(project?.liveStreams?.open).toBe(0);
        expect(Array.isArray(project?.liveStreams?.entrypoints)).toBe(true);
        await entrypoints.delete("orders_live");
        expect((await entrypoints.list()).some((entrypoint) => entrypoint.name === "orders_live")).toBe(false);
    });
});
