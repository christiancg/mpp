import { chmodSync, existsSync, mkdtempSync, readFileSync, rmSync, statSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { ForbiddenError, type MppClient } from "mpp-client";
import { afterEach, beforeEach, describe, expect, test } from "vitest";
import { ClientGateway } from "../../src/core/catalogue.js";
import { SHARED_MODULE_REFUSAL } from "../../src/core/classify.js";
import { bytesOf } from "../../src/core/codecs.js";
import { ItemKind } from "../../src/core/layout.js";
import { removeLocal, writeLocal } from "../../src/core/local.js";
import { changesSharedModules, pullPlan, pushPlan } from "../../src/core/plans.js";
import { SOURCE_HIDDEN, sharedModuleSummary, sourceIsReadable } from "../../src/core/shared-modules.js";
import type { MirrorState } from "../../src/core/state.js";
import { inspect, pull, push } from "../../src/core/sync.js";
import { FakeProject } from "./support/fake-project.js";

const LIB = { kind: ItemKind.SHARED_MODULE, name: "lib" };
const MODE_BITS = 0o777;

let root: string;
let remote: FakeProject;
let gateway: ClientGateway;
let state: MirrorState;

function local(path: string): string {
    return readFileSync(join(root, path), "utf8");
}

function modeOf(path: string): number {
    return statSync(join(root, path)).mode & MODE_BITS;
}

async function pullAll(): Promise<{ pulled: readonly string[]; removed: readonly string[]; conflicts: number }> {
    const plan = pullPlan(await inspect(root, state, gateway));
    const result = await pull(root, state, gateway, plan);
    state = result.state;
    return { pulled: result.pulled, removed: result.removed, conflicts: plan.conflicts.length };
}

beforeEach(() => {
    root = mkdtempSync(join(tmpdir(), "mpp-vscode-shared-"));
    remote = new FakeProject();
    gateway = new ClientGateway(remote.asProject(), remote.asSharedModules());
    state = { connection: "local", project: "shop", items: {} };
    remote.shared$.put("lib", { source: "export const one = 1;", projects: ["shop"], description: "helpers" }, 2);
    remote.shared$.put("text", { source: "export const two = 2;", allProjects: true }, 1);
    remote.shared$.put("billing", { source: "export const three = 3;", projects: ["billing"] }, 1);
});

afterEach(() => {
    rmSync(root, { recursive: true, force: true });
});

describe("the gateway", () => {
    test("lists the modules shared with the project, with their source and version", async () => {
        const listing = await gateway.listing([]);
        const shared = [...listing.entries.keys()].filter((path) => path.startsWith("shared/"));
        expect(shared.sort()).toEqual(["shared/lib.js", "shared/text.js"]);
        expect(new TextDecoder().decode(listing.entries.get("shared/lib.js")?.content)).toBe("export const one = 1;");
        expect(listing.entries.get("shared/lib.js")?.version).toBe(2);
        expect(remote.calls).toContain("LIST_SHARED_MODULES shop true");
        expect(await gateway.entry(LIB)).toMatchObject({ version: 2 });
    });

    test("a user who may not read the sources sees no shared module instead of a failed listing", async () => {
        remote.sharedSourceHidden = true;
        const listing = await gateway.listing([]);
        expect([...listing.forbidden]).toEqual([ItemKind.SHARED_MODULE]);
        expect([...listing.entries.keys()].filter((path) => path.startsWith("shared/"))).toEqual([]);
    });

    test("reading a module answers its source, or a placeholder when the source is hidden", async () => {
        expect(new TextDecoder().decode(await gateway.read(LIB))).toBe("export const one = 1;");
        expect(await gateway.read({ kind: ItemKind.SHARED_MODULE, name: "billing" })).toBeUndefined();
        remote.sharedSourceHidden = true;
        expect(new TextDecoder().decode(await gateway.read(LIB))).toBe(SOURCE_HIDDEN);
    });

    test("any other refusal to read a module is not hidden", async () => {
        remote.shared$.forbidden = true;
        await expect(gateway.read(LIB)).rejects.toBeInstanceOf(ForbiddenError);
    });

    test("a write keeps the module's scope, description and enabled flag, guarded by the base version", async () => {
        remote.shared$.put("text", { source: "old", allProjects: true, enabled: false }, 4);
        expect(
            await gateway.write(LIB, bytesOf("export const one = 'new';"), { version: 2, hash: "" }, undefined),
        ).toBe(3);
        expect(await gateway.write({ ...LIB, name: "text" }, bytesOf("y"), { version: 4, hash: "" }, undefined)).toBe(
            5,
        );
        expect(remote.shared$.saved).toEqual([
            {
                name: "lib",
                source: "export const one = 'new';",
                projects: ["shop"],
                description: "helpers",
                enabled: true,
                ifVersion: 2,
            },
            { name: "text", source: "y", allProjects: true, enabled: false, ifVersion: 4 },
        ]);
        await expect(gateway.write(LIB, bytesOf("z"), { version: 1, hash: "" }, undefined)).rejects.toThrow(
            "modified by someone else",
        );
    });

    test("a new module is shared with the mirror's project only, and a delete removes the module", async () => {
        expect(
            await gateway.write({ ...LIB, name: "fresh" }, bytesOf("export const f = 1;"), undefined, undefined),
        ).toBe(1);
        expect(remote.shared$.saved).toEqual([
            { name: "fresh", source: "export const f = 1;", projects: ["shop"], ifVersion: 0 },
        ]);
        await gateway.remove(LIB);
        expect(remote.calls).toContain("DELETE_SHARED_MODULE lib");
        expect(await gateway.read(LIB)).toBeUndefined();
    });

    test("of builds a gateway over the client's project and its shared modules", async () => {
        const client = {
            project: () => remote.asProject(),
            sharedModules: () => remote.asSharedModules(),
        } as unknown as MppClient;
        expect(new TextDecoder().decode(await ClientGateway.of(client, "shop").read(LIB))).toBe(
            "export const one = 1;",
        );
    });
});

describe("a mirror", () => {
    test("a pull writes every module shared with the project, read-only", async () => {
        const result = await pullAll();
        expect([...result.pulled].sort()).toEqual(["shared/lib.js", "shared/text.js"]);
        expect(local("shared/lib.js")).toBe("export const one = 1;");
        expect(modeOf("shared/lib.js")).toBe(0o444);
        expect(existsSync(join(root, "shared/billing.js"))).toBe(false);
        expect(state.items["shared/lib.js"]?.version).toBe(2);
        expect((await pullAll()).pulled).toEqual([]);
    });

    test("a pull overwrites a stale or edited copy without a conflict and removes a module no longer shared", async () => {
        await pullAll();
        chmodSync(join(root, "shared/lib.js"), 0o644);
        await writeLocal(root, "shared/text.js", bytesOf("export const two = 'mine';"));
        remote.shared$.put("lib", { source: "export const one = 'new';", projects: ["shop"] }, 3);
        remote.shared$.put("text", { source: "export const two = 2;", projects: ["billing"] }, 2);
        const result = await pullAll();
        expect(result.conflicts).toBe(0);
        expect(result.pulled).toEqual(["shared/lib.js"]);
        expect(result.removed).toEqual(["shared/text.js"]);
        expect(local("shared/lib.js")).toBe("export const one = 'new';");
        expect(modeOf("shared/lib.js")).toBe(0o444);
        expect(existsSync(join(root, "shared/text.js"))).toBe(false);
        expect(state.items["shared/text.js"]).toBeUndefined();
    });

    test("a pull restores a module edited or deleted locally", async () => {
        await pullAll();
        await writeLocal(root, "shared/lib.js", bytesOf("export const one = 'mine';"));
        await removeLocal(root, "shared/text.js");
        const result = await pullAll();
        expect([...result.pulled].sort()).toEqual(["shared/lib.js", "shared/text.js"]);
        expect(local("shared/lib.js")).toBe("export const one = 1;");
        expect(local("shared/text.js")).toBe("export const two = 2;");
    });

    test("a push refuses an edited module and leaves the server alone", async () => {
        await pullAll();
        await writeLocal(root, "shared/lib.js", bytesOf("export const one = 'mine';"));
        await writeLocal(root, "shared/mine.js", bytesOf("export const four = 4;"));
        const plan = pushPlan(await inspect(root, state, gateway), { allowDeletes: true });
        expect(plan.writes).toEqual([]);
        const result = await push(root, state, gateway, plan);
        expect(result.outcomes).toEqual([
            {
                path: "shared/lib.js",
                kind: "refused",
                message: SHARED_MODULE_REFUSAL,
                code: undefined,
                line: undefined,
                column: undefined,
            },
            {
                path: "shared/mine.js",
                kind: "refused",
                message: SHARED_MODULE_REFUSAL,
                code: undefined,
                line: undefined,
                column: undefined,
            },
        ]);
        expect(remote.shared$.saved).toEqual([]);
        expect(result.state.items["shared/lib.js"]).toEqual(state.items["shared/lib.js"]);
    });

    test("for an admin, a push saves an edited and a new module and deletes a removed one", async () => {
        await pullAll();
        chmodSync(join(root, "shared/lib.js"), 0o644);
        await writeLocal(root, "shared/lib.js", bytesOf("export const one = 'mine';"));
        await writeLocal(root, "shared/mine.js", bytesOf("export const four = 4;"));
        await removeLocal(root, "shared/text.js");
        const entries = await inspect(root, state, gateway);
        expect(changesSharedModules(entries)).toBe(true);
        const plan = pushPlan(entries, { allowDeletes: true, writableShared: true });
        expect(plan.refused).toEqual([]);
        expect(plan.writes.map((entry) => entry.path)).toEqual(["shared/lib.js", "shared/mine.js"]);
        expect(plan.deletes.map((entry) => entry.path)).toEqual(["shared/text.js"]);
        const result = await push(root, state, gateway, plan);
        expect(result.outcomes.map((outcome) => `${outcome.kind} ${outcome.path}`)).toEqual([
            "pushed shared/lib.js",
            "pushed shared/mine.js",
            "deleted shared/text.js",
        ]);
        expect(result.state.items["shared/lib.js"]?.version).toBe(3);
        expect(
            (await remote.asSharedModules().list({ project: "shop", includeSource: true })).map((m) => m.name),
        ).toEqual(["lib", "mine"]);
        state = result.state;
        expect(changesSharedModules(await inspect(root, state, gateway))).toBe(false);
    });

    test("for an admin, a pull writes modules writable and keeps an unpushed local edit", async () => {
        const first = pullPlan(await inspect(root, state, gateway), { writableShared: true });
        state = (await pull(root, state, gateway, first, true)).state;
        expect(modeOf("shared/lib.js")).toBe(0o644);
        await writeLocal(root, "shared/lib.js", bytesOf("export const one = 'mine';"), true);
        const second = pullPlan(await inspect(root, state, gateway), { writableShared: true });
        expect(second.apply).toEqual([]);
        expect(pullPlan(await inspect(root, state, gateway)).apply.map((entry) => entry.path)).toEqual([
            "shared/lib.js",
        ]);
        expect(local("shared/lib.js")).toBe("export const one = 'mine';");
    });

    test("removing a module that is already gone succeeds", async () => {
        await expect(removeLocal(root, "shared/missing.js")).resolves.toBeUndefined();
    });
});

describe("sourceIsReadable", () => {
    test("is true only when the listing carries the source hash", () => {
        expect(sourceIsReadable({ name: "lib", sourceHash: "9f2" })).toBe(true);
        expect(sourceIsReadable({ name: "lib" })).toBe(false);
        expect(sourceIsReadable(undefined)).toBe(false);
    });
});

describe("sharedModuleSummary", () => {
    test("describes a module shared with some projects", () => {
        expect(
            sharedModuleSummary({
                description: "helpers",
                version: 2,
                updatedBy: "admin",
                projects: ["shop", "billing"],
            }),
        ).toEqual(["helpers", "- **version**: 2", "- **updatedBy**: admin", "- **shared with**: shop, billing"]);
    });

    test("describes a disabled module shared with every project, and a bare row", () => {
        expect(sharedModuleSummary({ allProjects: true, enabled: false, version: 1 })).toEqual([
            "- **version**: 1",
            "- **shared with**: every project",
            "- **disabled**: scripts cannot import it",
        ]);
        expect(sharedModuleSummary({})).toEqual(["- **version**: null", "- **shared with**: no project you can see"]);
    });
});
