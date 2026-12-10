import { describe, expect, test } from "vitest";
import { ItemStatus } from "../../src/core/classify.js";
import { ItemKind } from "../../src/core/layout.js";
import {
    caseCollisions,
    hasLocalChanges,
    pullPlan,
    pushPlan,
    statusesOf,
    type Entry,
    type Listing,
} from "../../src/core/plans.js";
import type { MirrorState } from "../../src/core/state.js";

function entry(path: string, status: ItemStatus, withBase = true, withRemote = true): Entry {
    return {
        path,
        item: { kind: ItemKind.PROCEDURE, name: path },
        status,
        localHash: "l",
        base: withBase ? { version: 1, hash: "b" } : undefined,
        remote: withRemote ? { version: 2 } : undefined,
    };
}

describe("statusesOf", () => {
    test("joins local, base and remote, skips forbidden kinds and paths outside the layout", () => {
        const local = new Map([
            ["procedures/a.js", "h1"],
            ["procedures/new.js", "h2"],
            ["entrypoints/e.json", "h3"],
        ]);
        const state: MirrorState = {
            connection: "c",
            project: "p",
            items: { "procedures/a.js": { version: 1, hash: "h1" }, "stray/x": { version: 1, hash: "h" } },
        };
        const listing: Listing = {
            entries: new Map([
                ["procedures/a.js", { version: 2 }],
                ["procedures/remote.js", { version: 1 }],
                ["entrypoints/e.json", { version: 1 }],
            ]),
            forbidden: new Set([ItemKind.ENTRYPOINT]),
        };
        const statuses = statusesOf(local, state, listing);
        expect(statuses.map((found) => [found.path, found.status])).toEqual([
            ["procedures/a.js", ItemStatus.REMOTE_MODIFIED],
            ["procedures/new.js", ItemStatus.LOCAL_ONLY],
            ["procedures/remote.js", ItemStatus.REMOTE_ONLY],
        ]);
        expect(statuses[0]?.item).toEqual({ kind: ItemKind.PROCEDURE, name: "a" });
    });
});

describe("pullPlan", () => {
    const entries = [
        entry("a", ItemStatus.REMOTE_MODIFIED),
        entry("b", ItemStatus.REMOTE_ONLY, false),
        entry("c", ItemStatus.REMOTE_DELETED, true, false),
        entry("d", ItemStatus.BOTH_DELETED, true, false),
        entry("e", ItemStatus.LOCAL_MODIFIED),
        entry("f", ItemStatus.CONFLICT),
        entry("g", ItemStatus.UNCHANGED, false),
        entry("h", ItemStatus.UNCHANGED),
    ];

    test("takes the server's changes, adopts identical unsynced items and reports conflicts", () => {
        const plan = pullPlan(entries);
        expect(plan.apply.map((found) => found.path)).toEqual(["a", "b", "c", "d", "g"]);
        expect(plan.conflicts.map((found) => found.path)).toEqual(["f"]);
        expect(plan.collisions).toEqual([]);
    });

    test("only touches the named paths", () => {
        expect(pullPlan(entries, { only: new Set(["a", "e"]) }).apply.map((found) => found.path)).toEqual(["a"]);
    });

    test("on a case-insensitive file system it skips remote paths that collide", () => {
        const colliding = [
            entry("files/A.txt", ItemStatus.REMOTE_ONLY, false),
            entry("files/a.txt", ItemStatus.REMOTE_ONLY, false),
            entry("files/b", ItemStatus.REMOTE_ONLY, false),
        ];
        const plan = pullPlan(colliding, { caseInsensitive: true });
        expect(plan.collisions).toEqual(["files/A.txt", "files/a.txt"]);
        expect(plan.apply.map((found) => found.path)).toEqual(["files/b"]);
        expect(pullPlan(colliding).apply).toHaveLength(3);
    });
});

describe("pushPlan", () => {
    const entries = [
        entry("a", ItemStatus.LOCAL_MODIFIED),
        entry("b", ItemStatus.LOCAL_ONLY, false, false),
        entry("c", ItemStatus.LOCAL_DELETED),
        entry("d", ItemStatus.CONFLICT),
        entry("e", ItemStatus.REMOTE_MODIFIED),
    ];

    test("never deletes unless allowed", () => {
        const plan = pushPlan(entries);
        expect(plan.writes.map((found) => found.path)).toEqual(["a", "b"]);
        expect(plan.deletes).toEqual([]);
        expect(plan.skippedDeletes.map((found) => found.path)).toEqual(["c"]);
        expect(plan.conflicts.map((found) => found.path)).toEqual(["d"]);
    });

    test("deletes when allowed", () => {
        const plan = pushPlan(entries, { allowDeletes: true });
        expect(plan.deletes.map((found) => found.path)).toEqual(["c"]);
        expect(plan.skippedDeletes).toEqual([]);
    });

    test("only touches the named paths", () => {
        expect(pushPlan(entries, { only: new Set(["b"]) }).writes.map((found) => found.path)).toEqual(["b"]);
    });

    test("local changes are any unpushed write, delete or conflict", () => {
        expect(hasLocalChanges(entries)).toBe(true);
        expect(hasLocalChanges([entry("d", ItemStatus.CONFLICT)])).toBe(true);
        expect(hasLocalChanges([entry("e", ItemStatus.REMOTE_MODIFIED), entry("f", ItemStatus.UNCHANGED)])).toBe(false);
        expect(
            hasLocalChanges([
                {
                    ...entry("shared/x.js", ItemStatus.LOCAL_MODIFIED),
                    item: { kind: ItemKind.SHARED_MODULE, name: "x" },
                },
            ]),
        ).toBe(false);
    });
});

describe("shared modules", () => {
    function shared(name: string, status: ItemStatus, withBase = true, withRemote = true): Entry {
        return {
            ...entry(`shared/${name}.js`, status, withBase, withRemote),
            item: { kind: ItemKind.SHARED_MODULE, name },
        };
    }

    const entries = [
        shared("edited", ItemStatus.LOCAL_MODIFIED),
        shared("added", ItemStatus.LOCAL_ONLY, false, false),
        shared("removed", ItemStatus.LOCAL_DELETED),
        shared("moved", ItemStatus.REMOTE_MODIFIED),
        shared("gone", ItemStatus.REMOTE_DELETED, true, false),
        shared("same", ItemStatus.UNCHANGED),
        entry("procedures/a.js", ItemStatus.LOCAL_MODIFIED),
    ];

    test("a local change to a shared module is refused and never written or deleted", () => {
        const plan = pushPlan(entries, { allowDeletes: true });
        expect(plan.refused.map((found) => found.path)).toEqual([
            "shared/edited.js",
            "shared/added.js",
            "shared/removed.js",
        ]);
        expect(plan.writes.map((found) => found.path)).toEqual(["procedures/a.js"]);
        expect(plan.deletes).toEqual([]);
        expect(plan.conflicts).toEqual([]);
        expect(pushPlan(entries, { only: new Set(["shared/edited.js"]) }).refused).toHaveLength(1);
    });

    test("a pull restores the server's copy over a local change and never reports a conflict", () => {
        const plan = pullPlan(entries);
        expect(plan.apply.map((found) => found.path)).toEqual([
            "shared/edited.js",
            "shared/removed.js",
            "shared/moved.js",
            "shared/gone.js",
        ]);
        expect(plan.conflicts).toEqual([]);
    });

    test("statusesOf classifies a shared module as server-owned", () => {
        const state: MirrorState = {
            connection: "c",
            project: "p",
            items: { "shared/a.js": { version: 1, hash: "h1" } },
        };
        const listing: Listing = {
            entries: new Map([["shared/a.js", { version: 2, hash: "h2" }]]),
            forbidden: new Set(),
        };
        const [found] = statusesOf(new Map([["shared/a.js", "h9"]]), state, listing);
        expect(found?.status).toBe(ItemStatus.REMOTE_MODIFIED);
    });
});

describe("caseCollisions", () => {
    test("finds paths equal after case folding, including nested folders", () => {
        expect(caseCollisions(["files/A/x", "files/a/x", "files/b", "files/c"])).toEqual(["files/A/x", "files/a/x"]);
        expect(caseCollisions(["files/a", "files/b"])).toEqual([]);
    });
});
