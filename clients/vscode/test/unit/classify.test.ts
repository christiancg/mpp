import { describe, expect, test } from "vitest";
import { classify, ItemStatus, type RemoteVersion } from "../../src/core/classify.js";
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
