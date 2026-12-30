import { readdirSync } from "node:fs";
import { join } from "node:path";
import { afterEach, beforeAll, describe, expect, test } from "vitest";
import { ItemStatus } from "../../src/core/classify.js";
import { resourceTemplates } from "../../src/core/creation.js";
import { ItemKind, pathOf, type MirrorItem } from "../../src/core/layout.js";
import { removeLocal } from "../../src/core/local.js";
import { pushPlan } from "../../src/core/plans.js";
import { inspect, push } from "../../src/core/sync.js";
import { templateFor } from "../../src/core/templates.js";
import { MirrorHarness, serverIt } from "./support.js";

const it = serverIt();
const PROJECT = "mirror_shop";
let mirror: MirrorHarness;

function tree(root: string, folder = ""): string[] {
    return readdirSync(join(root, folder), { withFileTypes: true })
        .filter((entry) => entry.name !== ".mpp")
        .flatMap((entry) => {
            const path = folder === "" ? entry.name : `${folder}/${entry.name}`;
            return entry.isDirectory() ? tree(root, path) : [path];
        })
        .sort();
}

beforeAll(async () => {
    const project = it.client.project(PROJECT);
    await project.create();
    await project.collection("orders").create();
    await project
        .collection("orders")
        .schema()
        .save({ type: "object", properties: { total: { type: "number" } } });
    await project.procedures().save({ name: "lib", source: "export default 2;" });
    await project.procedures().save({
        name: "getOrder",
        source: 'import two from "procedures/lib";\nimport args from "args";\nreturn { id: args.id, two };',
        description: "reads an order",
    });
    await project
        .entrypoints()
        .save({ name: "getOrder", method: "GET", path: "/orders/{id}", procedureName: "getOrder" });
    await project
        .entrypoints()
        .save({ name: "orderLive", method: "GET", path: "/live/orders", procedureName: "getOrder", live: true });
    await project.middlewares().save({ name: "tag", phase: "EGRESS", procedureName: "getOrder", order: 1 });
    await project
        .schedules()
        .save({ name: "hourly", procedureName: "getOrder", intervalMs: 3_600_000, enabled: false });
    await project
        .collection("orders")
        .triggers()
        .save({ name: "audit", procedureName: "getOrder", events: ["CREATED"] });
    await project.files().write("/public/index.html", "<h1>shop</h1>");
    await project.staticMounts().save({ name: "site", pathPrefix: "/", directory: "/public", indexFile: "index.html" });
});

afterEach(() => {
    mirror.dispose();
});

describe("a mirror of a real project", () => {
    test("pull writes the whole layout, and a second pull changes nothing", async () => {
        mirror = new MirrorHarness(it.client, PROJECT);
        const first = await mirror.pull();
        expect(tree(mirror.root)).toEqual([
            "collections/orders/schema.json",
            "collections/orders/triggers/audit.json",
            "entrypoints/getOrder.json",
            "entrypoints/orderLive.json",
            "files/public/index.html",
            "middlewares/tag.json",
            "mounts/site.json",
            "procedures/getOrder.js",
            "procedures/lib.js",
            "schedules/hourly.json",
        ]);
        expect(first.pulled).toHaveLength(10);
        expect(JSON.parse(mirror.read("entrypoints/getOrder.json"))).toMatchObject({
            method: "GET",
            path: "/orders/{id}",
            procedureName: "getOrder",
        });
        expect(mirror.read("entrypoints/getOrder.json")).not.toContain("definer");
        expect(JSON.parse(mirror.read("entrypoints/orderLive.json"))).toMatchObject({ method: "GET", live: true });
        expect((await mirror.pull()).pulled).toEqual([]);
        expect(
            (await inspect(mirror.root, mirror.state, mirror.gateway)).every(
                (entry) => entry.status === ItemStatus.UNCHANGED,
            ),
        ).toBe(true);
    });

    test("an edit is pushed with its version, keeps the procedure's description, and a server change meanwhile conflicts", async () => {
        mirror = new MirrorHarness(it.client, PROJECT);
        await mirror.pull();
        const before = mirror.state.items["procedures/getOrder.js"]?.version;
        await mirror.write(
            "procedures/getOrder.js",
            'import two from "procedures/lib";\nreturn { two, edited: true };',
        );
        const pushed = await mirror.push();
        expect(pushed.outcomes).toEqual([
            { path: "procedures/getOrder.js", kind: "pushed", version: Number(before) + 1 },
        ]);
        const procedures = await it.client.project(PROJECT).procedures().list({ includeSource: true });
        const saved = procedures.find((procedure) => procedure.name === "getOrder");
        expect(saved?.source).toContain("edited: true");
        expect(saved?.description).toBe("reads an order");

        await mirror.write("procedures/getOrder.js", "return 'mine';");
        await it.client
            .project(PROJECT)
            .procedures()
            .save({ name: "getOrder", source: "return 'theirs';", description: "reads an order" });
        const conflicted = await mirror.push();
        expect(conflicted.outcomes).toEqual([]);
        expect(conflicted.conflicts).toEqual(["procedures/getOrder.js"]);
        expect((await mirror.pull()).conflicts).toEqual(["procedures/getOrder.js"]);
        expect(
            (await it.client.project(PROJECT).procedures().list({ includeSource: true })).find(
                (procedure) => procedure.name === "getOrder",
            )?.source,
        ).toBe("return 'theirs';");
    });

    test("a server change that lands after the check is refused by the server as a conflict", async () => {
        mirror = new MirrorHarness(it.client, PROJECT);
        await mirror.pull();
        await mirror.write(
            "middlewares/tag.json",
            JSON.stringify({ phase: "EGRESS", procedureName: "getOrder", order: 2 }),
        );
        await mirror.write("files/public/index.html", "<h1>mine</h1>");
        const plan = pushPlan(await inspect(mirror.root, mirror.state, mirror.gateway));
        const project = it.client.project(PROJECT);
        await project.middlewares().save({ name: "tag", phase: "EGRESS", procedureName: "getOrder", order: 9 });
        await project.files().write("/public/index.html", "<h1>theirs</h1>");
        const result = await push(mirror.root, mirror.state, mirror.gateway, plan);
        expect(result.outcomes.map((outcome) => [outcome.path, outcome.kind])).toEqual([
            ["middlewares/tag.json", "conflict"],
            ["files/public/index.html", "conflict"],
        ]);
        expect(await project.files().readText("/public/index.html")).toBe("<h1>theirs</h1>");
    });

    test("a definition, a schema and a file round-trip", async () => {
        mirror = new MirrorHarness(it.client, PROJECT);
        await mirror.pull();
        await mirror.write(
            "schedules/hourly.json",
            JSON.stringify({ name: "hourly", procedureName: "getOrder", intervalMs: 7_200_000, enabled: false }),
        );
        await mirror.write("collections/orders/schema.json", JSON.stringify({ type: "object", required: ["total"] }));
        await mirror.write("files/public/index.html", "<h1>shop v2</h1>");
        const outcomes = (await mirror.push()).outcomes;
        expect(outcomes.map((outcome) => [outcome.path, outcome.kind])).toEqual([
            ["collections/orders/schema.json", "pushed"],
            ["schedules/hourly.json", "pushed"],
            ["files/public/index.html", "pushed"],
        ]);
        const project = it.client.project(PROJECT);
        expect((await project.schedules().list()).find((schedule) => schedule.name === "hourly")?.intervalMs).toBe(
            7_200_000,
        );
        expect(await project.collection("orders").schema().get()).toEqual({ type: "object", required: ["total"] });
        expect(await project.files().readText("/public/index.html")).toBe("<h1>shop v2</h1>");
        expect(
            (await inspect(mirror.root, mirror.state, mirror.gateway)).every(
                (entry) => entry.status === ItemStatus.UNCHANGED,
            ),
        ).toBe(true);
    });

    test("a parse error is refused with its line and column, and nothing is stored", async () => {
        mirror = new MirrorHarness(it.client, PROJECT);
        await mirror.pull();
        await mirror.write("procedures/lib.js", "export default (;\n");
        const outcome = (await mirror.push()).outcomes[0];
        expect(outcome).toMatchObject({ path: "procedures/lib.js", kind: "refused", code: "400-13", line: 1 });
        expect(outcome?.kind === "refused" ? outcome.column : undefined).toBeGreaterThan(0);
        expect(
            (await it.client.project(PROJECT).procedures().list({ includeSource: true })).find(
                (procedure) => procedure.name === "lib",
            )?.source,
        ).toBe("export default 2;");
    });

    test("a new library and its importer are pushed together into an empty project, and deleted in the reverse order", async () => {
        await it.client.project("mirror_fresh").create();
        mirror = new MirrorHarness(it.client, "mirror_fresh");
        await mirror.pull();
        await mirror.write("procedures/zeta.js", "export default 40;");
        await mirror.write("procedures/alpha.js", 'import z from "procedures/zeta";\nreturn z + 2;');
        await mirror.write(
            "entrypoints/alpha.json",
            JSON.stringify({ method: "GET", path: "/alpha", procedureName: "alpha" }),
        );
        const created = await mirror.push();
        expect(created.outcomes.map((outcome) => [outcome.path, outcome.kind])).toEqual([
            ["procedures/zeta.js", "pushed"],
            ["procedures/alpha.js", "pushed"],
            ["entrypoints/alpha.json", "pushed"],
        ]);
        expect((await it.client.project("mirror_fresh").procedures().call("alpha")).value).toBe(42);

        await removeLocal(mirror.root, "entrypoints/alpha.json");
        await removeLocal(mirror.root, "procedures/alpha.js");
        expect((await mirror.push()).outcomes).toEqual([]);
        const deleted = await mirror.push(true);
        expect(deleted.outcomes).toEqual([
            { path: "entrypoints/alpha.json", kind: "deleted" },
            { path: "procedures/alpha.js", kind: "deleted" },
        ]);
        expect(
            (await it.client.project("mirror_fresh").entrypoints().list()).map((entrypoint) => entrypoint.name),
        ).toEqual([]);
    });

    test("a fresh mirror's schema, indexes and trigger create their collections on the server", async () => {
        const project = it.client.project("mirror_collections");
        await project.create();
        mirror = new MirrorHarness(it.client, "mirror_collections");
        await mirror.pull();
        await mirror.write("procedures/sendMail.js", "return null;");
        await mirror.write("collections/users/schema.json", '{"type":"object","required":["email"]}');
        await mirror.write("collections/sessions/indexes.json", '["expiresAt", "userId"]');
        await mirror.write(
            "collections/outbox/triggers/sendMail.json",
            JSON.stringify({ name: "sendMail", procedureName: "sendMail", events: ["CREATED"] }),
        );
        const result = await mirror.push();
        expect(result.outcomes.filter((outcome) => outcome.kind !== "pushed")).toEqual([]);
        expect((await project.listCollections()).sort()).toEqual(["outbox", "sessions", "users"]);
        expect(await project.collection("users").schema().get()).toEqual({ type: "object", required: ["email"] });
        expect((await project.collection("outbox").triggers().list()).map((trigger) => trigger.name)).toEqual([
            "sendMail",
        ]);
        const after = await inspect(mirror.root, mirror.state, mirror.gateway);
        expect(after.every((entry) => entry.status === ItemStatus.UNCHANGED)).toBe(true);
    });

    test("deleting a procedure an entrypoint still uses is refused by the server and reported", async () => {
        mirror = new MirrorHarness(it.client, PROJECT);
        await mirror.pull();
        await removeLocal(mirror.root, "procedures/getOrder.js");
        const outcome = (await mirror.push(true)).outcomes[0];
        expect(outcome).toMatchObject({ path: "procedures/getOrder.js", kind: "refused" });
        expect(outcome?.kind === "refused" ? outcome.code : undefined).toMatch(/^400-/);
        expect(mirror.state.items["procedures/getOrder.js"]).toBeDefined();
    });
});

describe("what the server tree creates", () => {
    test("the template of every kind the tree creates pushes cleanly and runs on the server", async () => {
        const project = it.client.project("mirror_templates");
        await project.create();
        await project.files().write("/public/index.html", "<h1>new</h1>");
        mirror = new MirrorHarness(it.client, "mirror_templates");
        await mirror.pull();
        const items: MirrorItem[] = [
            { kind: ItemKind.PROCEDURE, name: "work" },
            { kind: ItemKind.ENTRYPOINT, name: "hello" },
            { kind: ItemKind.MIDDLEWARE, name: "audit" },
            { kind: ItemKind.STATIC_MOUNT, name: "site" },
            { kind: ItemKind.SCHEDULE, name: "nightly" },
            { kind: ItemKind.TRIGGER, name: "guard", collection: "orders" },
        ];
        for (const item of items) {
            await mirror.write(pathOf(item), templateFor(item, "work"));
        }
        for (const [item, content] of [
            ...resourceTemplates("flags", "CONFIG"),
            ...resourceTemplates("pool", "SERVICE"),
        ]) {
            await mirror.write(pathOf(item), content);
        }
        const result = await mirror.push();
        expect(result.outcomes.filter((outcome) => outcome.kind !== "pushed")).toEqual([]);
        expect((await project.entrypoints().list()).map((entrypoint) => entrypoint.name)).toEqual(["hello"]);
        expect((await project.middlewares().list()).map((middleware) => middleware.name)).toEqual(["audit"]);
        expect((await project.staticMounts().list()).map((mount) => mount.name)).toEqual(["site"]);
        expect((await project.schedules().list()).map((schedule) => schedule.name)).toEqual(["nightly"]);
        expect((await project.collection("orders").triggers().list()).map((trigger) => trigger.name)).toEqual([
            "guard",
        ]);
        const value = await project.runScript(
            'import resources from "resources";\nreturn [resources.get("flags"), await resources.get("pool").ping()];',
        );
        expect(value.value).toEqual([{}, "pong"]);
        expect((await project.procedures().call("work")).value).toMatchObject({ project: "mirror_templates" });
    });
});

describe("a live entrypoint in a mirror", () => {
    test("a live entrypoint keeps live when its definition is edited and pushed", async () => {
        mirror = new MirrorHarness(it.client, PROJECT);
        await mirror.pull();
        const definition = JSON.parse(mirror.read("entrypoints/orderLive.json")) as Record<string, unknown>;
        await mirror.write("entrypoints/orderLive.json", JSON.stringify({ ...definition, description: "order feed" }));
        const outcomes = (await mirror.push()).outcomes;
        expect(outcomes.map((outcome) => [outcome.path, outcome.kind])).toEqual([
            ["entrypoints/orderLive.json", "pushed"],
        ]);
        const saved = (await it.client.project(PROJECT).entrypoints().list()).find(
            (entrypoint) => entrypoint.name === "orderLive",
        );
        expect(saved).toMatchObject({ live: true, description: "order feed" });
        await mirror.write("entrypoints/orderLive.json", JSON.stringify({ ...definition, live: false }));
        await mirror.push();
        expect(
            (await it.client.project(PROJECT).entrypoints().list()).find(
                (entrypoint) => entrypoint.name === "orderLive",
            )?.live,
        ).toBe(false);
        expect(
            (await inspect(mirror.root, mirror.state, mirror.gateway)).every(
                (entry) => entry.status === ItemStatus.UNCHANGED,
            ),
        ).toBe(true);
    });
});
