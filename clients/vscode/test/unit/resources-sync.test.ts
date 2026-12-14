import { existsSync, mkdtempSync, readdirSync, readFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, test } from "vitest";
import { ClientGateway } from "../../src/core/catalogue.js";
import { ItemStatus } from "../../src/core/classify.js";
import { readLocalIfPresent, removeLocal, writeLocal } from "../../src/core/local.js";
import { pullPlan, pushPlan } from "../../src/core/plans.js";
import { NEW_SECRET_REFUSAL } from "../../src/core/resources.js";
import type { MirrorState } from "../../src/core/state.js";
import { inspect, inspectOne, pull, push } from "../../src/core/sync.js";
import { FakeProject } from "./support/fake-project.js";

const SOURCE = "export async function query(sql) { return sql; }\n";

let root: string;
let remote: FakeProject;
let gateway: ClientGateway;
let state: MirrorState;

function local(path: string): string {
    return readFileSync(join(root, path), "utf8");
}

async function edit(path: string, text: string): Promise<void> {
    await writeLocal(root, path, new TextEncoder().encode(text));
}

async function pullAll(): Promise<string[]> {
    const result = await pull(root, state, gateway, pullPlan(await inspect(root, state, gateway)));
    state = result.state;
    return [...result.pulled];
}

async function pushAll(allowDeletes = false): Promise<Awaited<ReturnType<typeof push>>> {
    const result = await push(root, state, gateway, pushPlan(await inspect(root, state, gateway), { allowDeletes }));
    state = result.state;
    return result;
}

async function statuses(): Promise<Record<string, string>> {
    const entries = await inspect(root, state, gateway);
    return Object.fromEntries(
        entries.filter((entry) => entry.path.startsWith("resources/")).map((entry) => [entry.path, entry.status]),
    );
}

beforeEach(async () => {
    root = mkdtempSync(join(tmpdir(), "mpp-vscode-resources-"));
    remote = new FakeProject();
    gateway = new ClientGateway(remote.asProject(), remote.asSharedModules());
    state = { connection: "local", project: "shop", items: {} };
    remote.resources$.put("flags", "config", { value: { beta: true } }, 1);
    remote.resources$.put("stripeKey", "secret", { value: "sk_live_123", description: "Stripe" }, 1);
    remote.resources$.put("pool", "service", { source: SOURCE }, 1);
    await pullAll();
});

afterEach(() => {
    rmSync(root, { recursive: true, force: true });
});

describe("pulling resources", () => {
    test("writes each definition and a service's source, and never a secret's value", () => {
        expect(readdirSync(join(root, "resources")).sort()).toEqual([
            "flags.json",
            "pool.js",
            "pool.json",
            "stripeKey.json",
        ]);
        expect(JSON.parse(local("resources/flags.json"))).toEqual({
            name: "flags",
            kind: "config",
            enabled: true,
            value: { beta: true },
        });
        expect(local("resources/pool.js")).toBe(SOURCE);
        expect(JSON.parse(local("resources/stripeKey.json"))).toEqual({
            name: "stripeKey",
            kind: "secret",
            description: "Stripe",
            enabled: true,
        });
        const everything = readdirSync(join(root, "resources"))
            .map((name) => local(`resources/${name}`))
            .join("\n");
        expect(everything).not.toContain("sk_live_123");
        expect(JSON.stringify(state)).not.toContain("sk_live_123");
    });

    test("a change to one file of a service leaves the other one unchanged", async () => {
        remote.resources$.put("pool", "service", { source: "export function ping() {}" }, 2);
        expect(await pullAll()).toEqual(["resources/pool.js"]);
        expect(await statuses()).toMatchObject({ "resources/pool.json": ItemStatus.UNCHANGED });
    });

    test("a resource deleted on the server is removed with both its files", async () => {
        remote.resources$.rows.delete("pool");
        await pullAll();
        expect(existsSync(join(root, "resources", "pool.js"))).toBe(false);
        expect(existsSync(join(root, "resources", "pool.json"))).toBe(false);
    });
});

describe("pushing resources", () => {
    test("an edited source is pushed alone, and its definition stays in sync", async () => {
        await edit("resources/pool.js", "export function ping() { return 1; }\n");
        const result = await pushAll();
        expect(result.outcomes.map((outcome) => `${outcome.kind} ${outcome.path}`)).toEqual([
            "pushed resources/pool.js",
        ]);
        expect(remote.resources$.rows.get("pool")?.source).toBe("export function ping() { return 1; }\n");
        expect(Object.values(await statuses()).every((status) => status === ItemStatus.UNCHANGED)).toBe(true);
    });

    test("a new service written as two files is created by one save and both files are synced", async () => {
        await edit("resources/cache.json", '{ "kind": "service", "description": "memo" }');
        await edit("resources/cache.js", "export function get(key) { return key; }\n");
        const result = await pushAll();
        expect(result.outcomes.map((outcome) => `${outcome.kind} ${outcome.path}`)).toEqual([
            "pushed resources/cache.js",
            "pushed resources/cache.json",
        ]);
        expect(remote.resources$.saved).toHaveLength(1);
        expect(remote.resources$.saved[0]).toMatchObject({
            name: "cache",
            kind: "service",
            description: "memo",
            ifVersion: 0,
        });
        expect(Object.values(await statuses()).every((status) => status === ItemStatus.UNCHANGED)).toBe(true);
    });

    test("pushing only the source of a new service also syncs its definition", async () => {
        await edit("resources/cache.json", '{ "kind": "service" }');
        await edit("resources/cache.js", "export function get() {}\n");
        const result = await push(
            root,
            state,
            gateway,
            pushPlan(await inspect(root, state, gateway), { only: new Set(["resources/cache.js"]) }),
        );
        state = result.state;
        expect((await inspectOne(root, state, gateway, "resources/cache.json"))?.status).toBe(ItemStatus.UNCHANGED);
        await edit("resources/cache.json", '{ "kind": "service", "enabled": false }');
        await pushAll();
        expect(remote.resources$.rows.get("cache")?.enabled).toBe(false);
        expect(remote.resources$.rows.get("cache")?.source).toBe("export function get() {}\n");
    });

    test("a new config is created from its definition alone", async () => {
        await edit("resources/limits.json", '{ "kind": "config", "value": { "max": 3 } }');
        const result = await pushAll();
        expect(result.outcomes).toEqual([
            { path: "resources/limits.json", kind: "pushed", version: expect.stringMatching(/^sha:/) as unknown },
        ]);
        expect(remote.resources$.rows.get("limits")?.value).toEqual({ max: 3 });
    });

    test("a secret's description is pushed without its value, and a new secret is refused", async () => {
        await edit("resources/stripeKey.json", '{ "kind": "secret", "description": "live key" }');
        await edit("resources/newKey.json", '{ "kind": "secret" }');
        const result = await pushAll();
        expect(result.outcomes).toEqual(
            expect.arrayContaining([
                expect.objectContaining({ path: "resources/stripeKey.json", kind: "pushed" }),
                expect.objectContaining({
                    path: "resources/newKey.json",
                    kind: "refused",
                    message: `resources/newKey.json: ${NEW_SECRET_REFUSAL}`,
                }),
            ]),
        );
        expect(remote.resources$.secrets.get("stripeKey")).toBe("sk_live_123");
        expect(remote.resources$.rows.has("newKey")).toBe(false);
    });

    test("a source next to a config is refused at every push", async () => {
        await edit("resources/flags.js", "export function a() {}\n");
        const result = await pushAll();
        expect(result.outcomes).toEqual([
            expect.objectContaining({
                path: "resources/flags.js",
                kind: "refused",
                message: "resources/flags.js: flags is a config, and only a service has a .js source",
            }),
        ]);
    });

    test("deleting both files of a service deletes it once, and its source alone cannot be deleted", async () => {
        await removeLocal(root, "resources/pool.js");
        const refused = await pushAll(true);
        expect(refused.outcomes).toEqual([expect.objectContaining({ path: "resources/pool.js", kind: "refused" })]);
        expect(remote.resources$.rows.has("pool")).toBe(true);
        await removeLocal(root, "resources/pool.json");
        const deleted = await pushAll(true);
        expect(deleted.outcomes.map((outcome) => `${outcome.kind} ${outcome.path}`)).toEqual([
            "deleted resources/pool.json",
            "deleted resources/pool.js",
        ]);
        expect(remote.resources$.rows.has("pool")).toBe(false);
        expect(Object.keys(state.items).filter((path) => path.startsWith("resources/pool"))).toEqual([]);
    });
});

describe("reading a companion file", () => {
    test("an absent file is undefined and any other failure is not hidden", async () => {
        expect(await readLocalIfPresent(root, "resources/absent.js")).toBeUndefined();
        expect(new TextDecoder().decode(await readLocalIfPresent(root, "resources/pool.js"))).toBe(SOURCE);
        await expect(readLocalIfPresent(root, "resources")).rejects.toThrow();
    });
});
