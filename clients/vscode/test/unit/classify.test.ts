import { describe, expect, test } from "vitest";
import {
    classify,
    classifyServerOwned,
    isServerOwned,
    ItemStatus,
    type RemoteVersion,
} from "../../src/core/classify.js";
import { ItemKind } from "../../src/core/layout.js";
import type { BaseEntry } from "../../src/core/state.js";

const BASE: BaseEntry = { version: 3, hash: "h0" };
const SAME: RemoteVersion = { version: 3, hash: "h0" };
const MOVED: RemoteVersion = { version: 4, hash: "h1" };

describe("classify", () => {
    test.each<[string | undefined, BaseEntry | undefined, RemoteVersion | undefined, ItemStatus]>([
        ["h0", BASE, SAME, ItemStatus.UNCHANGED],
        ["h9", BASE, SAME, ItemStatus.LOCAL_MODIFIED],
        ["h0", BASE, MOVED, ItemStatus.REMOTE_MODIFIED],
        ["h9", BASE, MOVED, ItemStatus.CONFLICT],
        ["h1", BASE, MOVED, ItemStatus.REMOTE_MODIFIED],
        [undefined, BASE, SAME, ItemStatus.LOCAL_DELETED],
        [undefined, BASE, MOVED, ItemStatus.CONFLICT],
        ["h0", BASE, undefined, ItemStatus.REMOTE_DELETED],
        ["h9", BASE, undefined, ItemStatus.CONFLICT],
        [undefined, BASE, undefined, ItemStatus.BOTH_DELETED],
        ["h9", undefined, undefined, ItemStatus.LOCAL_ONLY],
        [undefined, undefined, MOVED, ItemStatus.REMOTE_ONLY],
        ["h1", undefined, MOVED, ItemStatus.UNCHANGED],
        ["h9", undefined, MOVED, ItemStatus.CONFLICT],
        ["h9", undefined, { version: "17" }, ItemStatus.CONFLICT],
        [undefined, undefined, undefined, ItemStatus.BOTH_DELETED],
    ])("local %s, base %o, remote %o is %s", (local, base, remote, expected) => {
        expect(classify(local, base, remote)).toBe(expected);
    });

    test("content-versioned kinds compare their content version", () => {
        const base = { version: "sha:aa", hash: "local" };
        expect(classify("local", base, { version: "sha:aa", hash: "aa" })).toBe(ItemStatus.UNCHANGED);
        expect(classify("local", base, { version: "sha:bb", hash: "bb" })).toBe(ItemStatus.REMOTE_MODIFIED);
    });
});

describe("classifyServerOwned", () => {
    test.each<[string | undefined, BaseEntry | undefined, RemoteVersion | undefined, ItemStatus]>([
        ["h0", BASE, SAME, ItemStatus.UNCHANGED],
        ["h9", BASE, SAME, ItemStatus.LOCAL_MODIFIED],
        ["h0", BASE, MOVED, ItemStatus.REMOTE_MODIFIED],
        ["h9", BASE, MOVED, ItemStatus.REMOTE_MODIFIED],
        ["h1", BASE, MOVED, ItemStatus.UNCHANGED],
        ["h0", BASE, { version: 3, hash: "h5" }, ItemStatus.REMOTE_MODIFIED],
        [undefined, BASE, SAME, ItemStatus.LOCAL_DELETED],
        [undefined, BASE, MOVED, ItemStatus.REMOTE_MODIFIED],
        ["h0", BASE, undefined, ItemStatus.REMOTE_DELETED],
        ["h9", BASE, undefined, ItemStatus.REMOTE_DELETED],
        [undefined, BASE, undefined, ItemStatus.BOTH_DELETED],
        ["h9", undefined, undefined, ItemStatus.LOCAL_ONLY],
        [undefined, undefined, MOVED, ItemStatus.REMOTE_ONLY],
        ["h9", undefined, MOVED, ItemStatus.REMOTE_MODIFIED],
    ])("local %s, base %o, remote %o is %s, never a conflict", (local, base, remote, expected) => {
        expect(classifyServerOwned(local, base, remote)).toBe(expected);
    });

    test("only shared modules are server-owned", () => {
        expect(isServerOwned(ItemKind.SHARED_MODULE)).toBe(true);
        expect(Object.values(ItemKind).filter(isServerOwned)).toEqual([ItemKind.SHARED_MODULE]);
    });
});
