import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, test } from "vitest";
import { SourceMap } from "../../../src/core/debug/source-map.js";
import { writeLocal } from "../../../src/core/local.js";
import { sha256 } from "../../../src/core/state.js";

const LIB = new TextEncoder().encode("export const one = 1;");

let root: string;

beforeEach(async () => {
    root = mkdtempSync(join(tmpdir(), "mpp-vscode-source-map-"));
    await writeLocal(root, "shared/lib.js", LIB);
});

afterEach(() => {
    rmSync(root, { recursive: true, force: true });
});

describe("source map", () => {
    test("a shared/<name> module maps to the mirror's shared/<name>.js", () => {
        const sources = new SourceMap(root);
        expect(sources.localPathOfModule("shared/lib")).toBe(join(root, "shared", "lib.js"));
        expect(sources.localPathOfModule("procedures/main")).toBe(join(root, "procedures", "main.js"));
        expect(sources.localPathOfModule("script")).toBeUndefined();
        expect(new SourceMap(undefined).localPathOfModule("shared/lib")).toBeUndefined();
    });

    test("a frame in a shared module shows the local copy when it matches the server's", async () => {
        const sources = new SourceMap(root);
        expect(await sources.sourceOf("run-1", "shared/lib", sha256(LIB))).toEqual({
            name: "lib.js",
            path: join(root, "shared", "lib.js"),
        });
        const stale = await sources.sourceOf("run-1", "shared/lib", "other");
        expect(stale).toMatchObject({ name: "shared/lib.js" });
        expect(stale.sourceReference).toBeGreaterThan(0);
    });
});
