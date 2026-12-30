import { mkdtempSync, readFileSync, rmSync, existsSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { ConflictError, MppError } from "mpp-client";
import { afterEach, beforeEach, describe, expect, test } from "vitest";
import { ClientGateway } from "../../src/core/catalogue.js";
import { ItemStatus } from "../../src/core/classify.js";
import { writeLocal, removeLocal } from "../../src/core/local.js";
import { pullPlan, pushPlan } from "../../src/core/plans.js";
import { readState, type MirrorState } from "../../src/core/state.js";
import {
    inspect,
    inspectOne,
    overwrite,
    pull,
    push,
    takeServerVersion,
    trackedDocuments,
} from "../../src/core/sync.js";
import { FakeProject } from "./support/fake-project.js";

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

async function pullAll(): Promise<void> {
    const result = await pull(root, state, gateway, pullPlan(await inspect(root, state, gateway)));
    state = result.state;
}

async function pushAll(allowDeletes = false): Promise<Awaited<ReturnType<typeof push>>> {
    const result = await push(root, state, gateway, pushPlan(await inspect(root, state, gateway), { allowDeletes }));
    state = result.state;
    return result;
}

beforeEach(async () => {
    root = mkdtempSync(join(tmpdir(), "mpp-vscode-sync-"));
    remote = new FakeProject();
    gateway = new ClientGateway(remote.asProject(), remote.asSharedModules());
    state = { connection: "local", project: "shop", items: {} };
    remote.procedures$.put("lib", { source: "export default 1;" }, 1);
    remote.procedures$.put("app", { source: 'import l from "procedures/lib";\nreturn l;' }, 1);
    remote.entrypoints$.put("app", { method: "GET", path: "/app", procedureName: "app" }, 1);
    remote.putFile("/public/index.html", "<h1>hi</h1>");
    await pullAll();
});

afterEach(() => {
    rmSync(root, { recursive: true, force: true });
});

describe("pull", () => {
    test("writes every item and records its base, and a second pull is a no-op", async () => {
        expect(local("procedures/app.js")).toContain("procedures/lib");
        expect(local("files/public/index.html")).toBe("<h1>hi</h1>");
        expect(Object.keys(state.items).sort()).toEqual([
            "entrypoints/app.json",
            "files/public/index.html",
            "procedures/app.js",
            "procedures/lib.js",
        ]);
        expect(await readState(root)).toEqual(state);
        const again = await pull(root, state, gateway, pullPlan(await inspect(root, state, gateway)));
        expect(again.pulled).toEqual([]);
    });

    test("takes a server change, removes a server delete, and keeps local edits as conflicts", async () => {
        remote.procedures$.put("lib", { source: "export default 2;" }, 2);
        remote.entrypoints$.rows.delete("app");
        remote.procedures$.put("app", { source: "return 3;" }, 2);
        await edit("procedures/app.js", "return 'mine';");
        const plan = pullPlan(await inspect(root, state, gateway));
        const result = await pull(root, state, gateway, plan);
        expect(result.pulled).toEqual(["procedures/lib.js"]);
        expect(result.removed).toEqual(["entrypoints/app.json"]);
        expect(plan.conflicts.map((entry) => entry.path)).toEqual(["procedures/app.js"]);
        expect(local("procedures/lib.js")).toBe("export default 2;");
        expect(existsSync(join(root, "entrypoints/app.json"))).toBe(false);
        expect(result.state.items["entrypoints/app.json"]).toBeUndefined();
    });

    test("an item deleted on both sides leaves the state", async () => {
        remote.entrypoints$.rows.delete("app");
        await removeLocal(root, "entrypoints/app.json");
        await pullAll();
        expect(state.items["entrypoints/app.json"]).toBeUndefined();
    });

    test("a pull that fails part way keeps what landed", async () => {
        remote.putFile("/z.txt", "z");
        const entries = await inspect(root, state, gateway);
        remote.files$.delete("/z.txt");
        const failing = Object.assign(Object.create(gateway) as ClientGateway, {
            read: () => Promise.reject(new Error("lost")),
        });
        remote.procedures$.put("lib", { source: "export default 9;" }, 3);
        const fresh = await inspect(root, state, gateway);
        const plan = pullPlan([...fresh, ...entries.filter((entry) => entry.path === "files/z.txt")]);
        await expect(pull(root, state, failing, plan)).rejects.toThrow("lost");
        expect((await readState(root))?.items["procedures/lib.js"]?.version).toBe(3);
    });

    test("an item the server no longer has when read is skipped", async () => {
        remote.putFile("/z.txt", "z");
        const plan = pullPlan(await inspect(root, state, gateway));
        remote.files$.delete("/z.txt");
        const result = await pull(root, state, gateway, plan);
        expect(result.pulled).toEqual([]);
    });
});

describe("push", () => {
    test("sends local changes with the synced version and records the new one", async () => {
        await edit("procedures/app.js", 'import l from "procedures/lib";\nreturn l + 1;');
        const result = await pushAll();
        expect(result.outcomes).toEqual([{ path: "procedures/app.js", kind: "pushed", version: 2 }]);
        expect(state.items["procedures/app.js"]?.version).toBe(2);
        expect((await inspect(root, state, gateway)).every((entry) => entry.status === ItemStatus.UNCHANGED)).toBe(
            true,
        );
    });

    test("new items go library first and with ifVersion 0", async () => {
        await edit("procedures/zlib.js", "export default 5;");
        await edit("procedures/aapp.js", 'import z from "procedures/zlib";\nreturn z;');
        await edit("entrypoints/aapp.json", '{"method":"GET","path":"/a","procedureName":"aapp"}');
        const result = await pushAll();
        expect(result.outcomes.map((outcome) => outcome.path)).toEqual([
            "procedures/zlib.js",
            "procedures/aapp.js",
            "entrypoints/aapp.json",
        ]);
        expect(remote.procedures$.saved.map((saved) => saved.ifVersion)).toEqual([0, 0]);
    });

    test("a server change made meanwhile is a conflict, not an overwrite", async () => {
        await edit("procedures/lib.js", "export default 'mine';");
        const plan = pushPlan(await inspect(root, state, gateway));
        remote.procedures$.put("lib", { source: "export default 'theirs';" }, 2);
        const result = await push(root, state, gateway, plan);
        expect(result.outcomes[0]).toMatchObject({ path: "procedures/lib.js", kind: "conflict" });
        expect(remote.procedures$.rows.get("lib")?.raw.source).toBe("export default 'theirs';");
    });

    test.each(["409-8", "409-18", "409-23"])(
        "%s means the server's copy changed, so it is a conflict",
        async (code) => {
            await edit("procedures/lib.js", "export default 'mine';");
            remote.failNextWrite = new ConflictError("changed", { rawCode: code });
            const result = await pushAll();
            expect(result.outcomes[0]).toEqual({ path: "procedures/lib.js", kind: "conflict", message: "changed" });
        },
    );

    test.each(["409-11", "409-19", "409-24", "409-26"])("%s is a refusal with the server's reason", async (code) => {
        await edit("procedures/lib.js", "export default 'mine';");
        remote.failNextWrite = new ConflictError("already taken", { rawCode: code });
        const result = await pushAll();
        expect(result.outcomes[0]).toMatchObject({
            path: "procedures/lib.js",
            kind: "refused",
            message: "already taken",
            code,
        });
        expect(state.items["procedures/lib.js"]?.version).toBe(1);
    });

    test("a parse error is refused with its position", async () => {
        await edit("procedures/lib.js", "export default (;");
        remote.failNextWrite = new MppError(
            "The script source could not be parsed: Unexpected token ; at line: 1, column: 17",
            { rawCode: "400-13" },
        );
        const result = await pushAll();
        expect(result.outcomes[0]).toEqual({
            path: "procedures/lib.js",
            kind: "refused",
            message: "The script source could not be parsed: Unexpected token ; at line: 1, column: 17",
            code: "400-13",
            line: 1,
            column: 17,
        });
        expect(state.items["procedures/lib.js"]?.version).toBe(1);
    });

    test("a refusal without a position, and an invalid local file", async () => {
        await edit("procedures/lib.js", "export default 3;");
        await edit("entrypoints/app.json", "{");
        remote.failNextWrite = new MppError("not allowed", { rawCode: "403-1" });
        const outcomes = (await pushAll()).outcomes;
        expect(outcomes[0]).toMatchObject({ kind: "refused", code: "403-1", line: undefined });
        expect(outcomes[1]).toMatchObject({
            kind: "refused",
            code: undefined,
            message: expect.stringMatching(/^is not valid JSON/) as string,
        });
    });

    test.each([
        new TypeError("a schedule takes exactly one of cron and intervalMs"),
        new RangeError("a trigger needs at least one event"),
    ])("a definition the client library rejects is refused by file and the rest is pushed: %s", async (failure) => {
        await edit("procedures/lib.js", "export default 3;");
        await edit("procedures/app.js", "return 4;");
        remote.failNextWrite = failure;
        const outcomes = (await pushAll()).outcomes;
        expect(outcomes).toHaveLength(2);
        expect(outcomes[0]).toMatchObject({ kind: "refused", code: undefined, message: failure.message });
        expect(outcomes[1]).toMatchObject({ kind: "pushed" });
    });

    test("a procedure that is not valid UTF-8 is refused by file and the rest is pushed", async () => {
        await writeLocal(root, "procedures/broken.js", new Uint8Array([0xff, 0xfe]));
        await edit("procedures/lib.js", "export default 3;");
        expect((await pushAll()).outcomes).toEqual([
            expect.objectContaining({ path: "procedures/broken.js", kind: "refused", message: "is not valid UTF-8" }),
            expect.objectContaining({ path: "procedures/lib.js", kind: "pushed" }),
        ]);
    });

    test("a connection failure stops the push but keeps what landed", async () => {
        await edit("procedures/lib.js", "export default 3;");
        await edit("procedures/app.js", "return 4;");
        const plan = pushPlan(await inspect(root, state, gateway));
        let writes = 0;
        const flaky = Object.assign(Object.create(gateway) as ClientGateway, {
            write: (...args: Parameters<ClientGateway["write"]>) => {
                writes += 1;
                return writes === 1 ? gateway.write(...args) : Promise.reject(new MppError("connection lost"));
            },
        });
        await expect(push(root, state, flaky, plan)).rejects.toThrow("connection lost");
        const saved = await readState(root);
        expect(saved?.items["procedures/app.js"]?.version).toBe(2);
        expect(saved?.items["procedures/lib.js"]?.version).toBe(1);
    });

    test("deletes only when allowed, definitions before the procedures they bind", async () => {
        await removeLocal(root, "entrypoints/app.json");
        await removeLocal(root, "procedures/app.js");
        expect((await pushAll()).outcomes).toEqual([]);
        expect(remote.entrypoints$.rows.has("app")).toBe(true);
        const result = await pushAll(true);
        expect(result.outcomes).toEqual([
            { path: "entrypoints/app.json", kind: "deleted" },
            { path: "procedures/app.js", kind: "deleted" },
        ]);
        expect(state.items["procedures/app.js"]).toBeUndefined();
    });

    test("a refused delete is reported and a failure stops", async () => {
        await removeLocal(root, "procedures/lib.js");
        const refusing = Object.assign(Object.create(gateway) as ClientGateway, {
            remove: () => Promise.reject(new MppError("in use", { rawCode: "400-14" })),
        });
        const plan = pushPlan(await inspect(root, state, gateway), { allowDeletes: true });
        expect((await push(root, state, refusing, plan)).outcomes[0]).toMatchObject({
            kind: "refused",
            code: "400-14",
        });
        const broken = Object.assign(Object.create(gateway) as ClientGateway, {
            remove: () => Promise.reject(new Error("io")),
        });
        await expect(push(root, state, broken, plan)).rejects.toThrow("io");
    });
});

describe("single items and conflict resolution", () => {
    test("inspectOne classifies one path without listing the project", async () => {
        await edit("procedures/app.js", "return 9;");
        expect((await inspectOne(root, state, gateway, "procedures/app.js"))?.status).toBe(ItemStatus.LOCAL_MODIFIED);
        expect((await inspectOne(root, state, gateway, "procedures/lib.js"))?.status).toBe(ItemStatus.UNCHANGED);
        expect(await inspectOne(root, state, gateway, "procedures/none.js")).toBeUndefined();
        expect(await inspectOne(root, state, gateway, "notes.txt")).toBeUndefined();
    });

    test("overwrite pushes over the server's current version", async () => {
        await edit("procedures/lib.js", "export default 'mine';");
        remote.procedures$.put("lib", { source: "export default 'theirs';" }, 5);
        const entry = await inspectOne(root, state, gateway, "procedures/lib.js");
        expect(entry?.status).toBe(ItemStatus.CONFLICT);
        const result = await overwrite(root, state, gateway, entry ?? (undefined as never));
        expect(result.outcomes[0]).toMatchObject({ kind: "pushed", version: 6 });
        expect(result.state.items["procedures/lib.js"]?.version).toBe(6);
    });

    test("overwrite of an item the server deleted creates it again", async () => {
        await edit("entrypoints/app.json", '{"method":"GET","path":"/x","procedureName":"app"}');
        remote.entrypoints$.rows.delete("app");
        const entry = await inspectOne(root, state, gateway, "entrypoints/app.json");
        expect((await overwrite(root, state, gateway, entry ?? (undefined as never))).outcomes[0]).toMatchObject({
            kind: "pushed",
            version: 1,
        });
    });

    test("takeServerVersion replaces the local copy", async () => {
        await edit("procedures/lib.js", "export default 'mine';");
        remote.procedures$.put("lib", { source: "export default 'theirs';" }, 5);
        const entry = await inspectOne(root, state, gateway, "procedures/lib.js");
        const result = await takeServerVersion(root, state, gateway, entry ?? (undefined as never));
        expect(local("procedures/lib.js")).toBe("export default 'theirs';");
        expect(result.state.items["procedures/lib.js"]?.version).toBe(5);
    });

    test("tracked documents come from the state and the local folder", async () => {
        await edit("data/orders/o1.json", "{}");
        const withBase = { ...state, items: { ...state.items, "data/users/u1.json": { version: "sha:x", hash: "h" } } };
        expect(await trackedDocuments(root, withBase)).toEqual(
            expect.arrayContaining([
                { kind: "document", name: "o1", collection: "orders" },
                { kind: "document", name: "u1", collection: "users" },
            ]),
        );
    });
});

describe("two editors on one mirror", () => {
    test("pushes from two stale copies of the state both survive in the state file", async () => {
        const windowA = state;
        const windowB = state;
        await edit("procedures/app.js", "return 'from A';");
        await edit("procedures/lib.js", "export default 2;");
        const only = async (from: MirrorState, path: string) => {
            const entry = await inspectOne(root, from, gateway, path);
            return pushPlan(entry === undefined ? [] : [entry]);
        };
        const fromA = await push(root, windowA, gateway, await only(windowA, "procedures/app.js"));
        const fromB = await push(root, windowB, gateway, await only(windowB, "procedures/lib.js"));
        const saved = await readState(root);
        expect(saved?.items["procedures/app.js"]?.version).toBe(2);
        expect(saved?.items["procedures/lib.js"]?.version).toBe(2);
        expect(fromA.state.items["procedures/app.js"]?.version).toBe(2);
        expect(fromB.state.items["procedures/app.js"]?.version).toBe(2);
        const statuses = await inspect(root, saved ?? state, gateway);
        expect(statuses.every((entry) => entry.status === ItemStatus.UNCHANGED)).toBe(true);
    });

    test("a pull from a stale copy keeps what the other editor pushed meanwhile", async () => {
        const stale = state;
        await edit("procedures/app.js", "return 'pushed by the other window';");
        await pushAll();
        remote.putFile("/public/index.html", "<h1>changed</h1>");
        const pulled = await pull(
            root,
            stale,
            gateway,
            pullPlan(await inspect(root, stale, gateway), { only: new Set(["files/public/index.html"]) }),
        );
        expect(pulled.state.items["procedures/app.js"]?.version).toBe(2);
        expect((await readState(root))?.items["procedures/app.js"]?.version).toBe(2);
    });
});
