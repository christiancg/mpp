import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, test } from "vitest";
import { directoriesIn } from "../../src/core/local.js";

let root = "";

beforeEach(() => {
    root = mkdtempSync(join(tmpdir(), "mpp-directories-"));
});

afterEach(() => {
    rmSync(root, { recursive: true, force: true });
});

describe("the directories of a mirror", () => {
    test("every folder that can hold a mirrored file, without the tool folders at the root", async () => {
        for (const folder of [
            "procedures",
            "collections/orders/triggers",
            "files/.well-known/keys",
            "files/node_modules",
            ".mpp/types",
            ".git/objects",
            "node_modules/pkg",
        ]) {
            mkdirSync(join(root, folder), { recursive: true });
        }
        writeFileSync(join(root, "procedures", "quote.js"), "");
        expect(await directoriesIn(root)).toEqual(
            [
                "",
                "collections",
                "collections/orders",
                "collections/orders/triggers",
                "files",
                "files/.well-known",
                "files/.well-known/keys",
                "files/node_modules",
                "procedures",
            ].map((folder) => join(root, folder)),
        );
    });

    test("a mirror whose folder is gone still lists its root", async () => {
        const gone = join(root, "gone");
        expect(await directoriesIn(gone)).toEqual([gone]);
    });
});
