import { mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, test } from "vitest";
import { localPaths, readLocal, removeLocal, scanLocal, writeLocal } from "../../src/core/local.js";
import {
    readState,
    replaceFile,
    sha256,
    StateError,
    statePath,
    updateState,
    writeState,
} from "../../src/core/state.js";

let root: string;

beforeEach(() => {
    root = mkdtempSync(join(tmpdir(), "mpp-vscode-state-"));
});

afterEach(() => {
    rmSync(root, { recursive: true, force: true });
});

describe("state", () => {
    test("a missing state means the folder is not a mirror", async () => {
        expect(await readState(root)).toBeUndefined();
    });

    test("write then read round-trips, sorts the items, ignores itself in git and leaves no temp file", async () => {
        const state = {
            connection: "local",
            project: "shop",
            items: { "procedures/b.js": { version: 2, hash: "bb" }, "files/a": { version: "17", hash: "aa" } },
        };
        await writeState(root, state);
        expect(await readState(root)).toEqual(state);
        expect(Object.keys((JSON.parse(readFileSync(statePath(root), "utf8")) as { items: object }).items)).toEqual([
            "files/a",
            "procedures/b.js",
        ]);
        expect(readFileSync(join(root, ".mpp", ".gitignore"), "utf8")).toBe("*\n");
        expect(readdirSync(join(root, ".mpp")).sort()).toEqual([".gitignore", "state.json"]);
    });

    test.each([
        ["{", /is not valid JSON/],
        ["[]", /has no connection or project/],
        ["5", /is not a JSON object/],
        ['{"connection":"c","project":"p"}', /malformed items table/],
        ['{"connection":"c","project":"p","items":{"a":{"version":true,"hash":"h"}}}', /malformed items table/],
        ['{"connection":"c","project":"p","items":{"a":null}}', /malformed items table/],
    ])("%s is an error, never an empty state", async (text, problem) => {
        mkdirSync(join(root, ".mpp"));
        writeFileSync(statePath(root), text);
        await expect(readState(root)).rejects.toThrow(problem);
        await expect(readState(root)).rejects.toBeInstanceOf(StateError);
    });

    test("a state that cannot be read for another reason is reported as is", async () => {
        mkdirSync(statePath(root), { recursive: true });
        await expect(readState(root)).rejects.toThrow(/EISDIR/);
    });

    test("sha256 is the hex digest", () => {
        expect(sha256(new TextEncoder().encode("abc"))).toBe(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
        );
    });
});

describe("local files", () => {
    test("only mirrored items are found, sorted", async () => {
        await writeLocal(root, "procedures/a.js", new TextEncoder().encode("return 1;"));
        await writeLocal(root, "files/public/index.html", new TextEncoder().encode("<h1>"));
        await writeLocal(root, "procedures/notes.txt", new TextEncoder().encode("x"));
        await writeLocal(root, "scratch/try.js", new TextEncoder().encode("x"));
        await writeLocal(root, ".mpp/state.json", new TextEncoder().encode("{}"));
        expect(await localPaths(root)).toEqual(["files/public/index.html", "procedures/a.js"]);
        const hashes = await scanLocal(root);
        expect(hashes.get("procedures/a.js")).toBe(sha256(new TextEncoder().encode("return 1;")));
    });

    test("read, remove and a missing folder", async () => {
        await writeLocal(root, "mounts/site.json", new TextEncoder().encode("{}"));
        expect(new TextDecoder().decode(await readLocal(root, "mounts/site.json"))).toBe("{}");
        await removeLocal(root, "mounts/site.json");
        await removeLocal(root, "mounts/site.json");
        expect(await localPaths(root)).toEqual([]);
    });

    test("an unreadable mirrored folder is an error", async () => {
        writeFileSync(join(root, "procedures"), "not a folder");
        await expect(localPaths(root)).rejects.toThrow(/ENOTDIR/);
    });
});

describe("updateState", () => {
    test("applies only the given changes on top of what is on disk", async () => {
        await writeState(root, {
            connection: "c",
            project: "p",
            items: { "procedures/a.js": { version: 1, hash: "a1" }, "procedures/b.js": { version: 1, hash: "b1" } },
        });
        const stale = { connection: "c", project: "p", items: { "procedures/a.js": { version: 1, hash: "a1" } } };
        const updated = await updateState(
            root,
            stale,
            new Map([
                ["procedures/a.js", { version: 2, hash: "a2" }],
                ["procedures/gone.js", undefined],
            ]),
        );
        expect(updated.items).toEqual({
            "procedures/a.js": { version: 2, hash: "a2" },
            "procedures/b.js": { version: 1, hash: "b1" },
        });
        expect(await readState(root)).toEqual(updated);
    });

    test("with no state on disk it starts from the given one", async () => {
        const updated = await updateState(
            root,
            { connection: "c", project: "p", items: { "x/y": { version: 1, hash: "h" } } },
            new Map([["x/y", undefined]]),
        );
        expect(updated.items).toEqual({});
    });
});

describe("replaceFile", () => {
    const busy = (code: string) => Object.assign(new Error(`${code}: busy`), { code });

    test("retries while another process holds the file, as Windows reports it", async () => {
        const from = join(root, "a.tmp");
        writeFileSync(from, "x");
        let calls = 0;
        await replaceFile(from, join(root, "a"), (source, target) => {
            calls += 1;
            if (calls <= 3) {
                return Promise.reject(busy(["EPERM", "EBUSY", "EACCES"][calls - 1] ?? "EPERM"));
            }
            return import("node:fs/promises").then((fs) => fs.rename(source, target));
        });
        expect(calls).toBe(4);
        expect(readFileSync(join(root, "a"), "utf8")).toBe("x");
    });

    test("gives up after its attempts and removes the temporary file", async () => {
        const from = join(root, "b.tmp");
        writeFileSync(from, "x");
        let calls = 0;
        const failing = () => {
            calls += 1;
            return Promise.reject(busy("EPERM"));
        };
        await expect(replaceFile(from, join(root, "b"), failing)).rejects.toThrow(/EPERM/);
        expect(calls).toBe(20);
        expect(readdirSync(root)).not.toContain("b.tmp");
    });

    test("any other failure is not retried", async () => {
        const from = join(root, "c.tmp");
        writeFileSync(from, "x");
        let calls = 0;
        const failing = () => {
            calls += 1;
            return Promise.reject(busy("ENOSPC"));
        };
        await expect(replaceFile(from, join(root, "c"), failing)).rejects.toThrow(/ENOSPC/);
        expect(calls).toBe(1);
        expect(readdirSync(root)).not.toContain("c.tmp");
    });
});
