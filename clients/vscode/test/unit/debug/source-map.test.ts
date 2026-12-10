import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, test } from "vitest";
import { isPlatformModule, SourceMap } from "../../../src/core/debug/source-map.js";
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

    test("test files are scripts by their place in the mirror, or under a tests folder without one", () => {
        const sources = new SourceMap(root);
        expect(sources.isScriptPath(join(root, "tests", "a.test.js"))).toBe(true);
        expect(sources.isScriptPath(join(root, "tests", "helper.js"))).toBe(true);
        expect(sources.isScriptPath(join(root, "tests", "data.json"))).toBe(false);
        expect(sources.isScriptPath(join(root, "procedures", "a.js"))).toBe(false);
        const loose = new SourceMap(undefined);
        expect(loose.isScriptPath("/elsewhere/tests/a.test.js")).toBe(true);
        expect(loose.isScriptPath("/elsewhere/a.test.js")).toBe(false);
        expect(sources.resolve("tests/a.test.js")).toBe(join(root, "tests", "a.test.js"));
        expect(loose.resolve("/abs/a.test.js")).toBe("/abs/a.test.js");
    });

    test("a main frame opens a registered script, or a test file found by its hash", async () => {
        await writeLocal(root, "tests/found.test.js", new TextEncoder().encode("it('found');"));
        const sources = new SourceMap(root);
        const registered = join(root, "tests", "kept.test.js");
        await writeLocal(root, "tests/kept.test.js", new TextEncoder().encode("it('kept');"));
        const hash = sources.registerScript(registered, "it('kept');");
        expect(await sources.sourceOf("r", "main", hash)).toEqual({ name: "kept.test.js", path: registered });
        expect(await sources.sourceOf("r", "main", sha256(new TextEncoder().encode("it('found');")))).toEqual({
            name: "found.test.js",
            path: join(root, "tests", "found.test.js"),
        });
        expect(await sources.sourceOf("r", "main", "other")).toMatchObject({ name: "main.js" });
        expect(await new SourceMap(undefined).sourceOf("r", "main", hash)).toMatchObject({ name: "main.js" });
    });

    test("a frame in a bundled or native module is deemphasized, user code never is", async () => {
        expect(["node:test", "node:assert", "native", "streams"].map(isPlatformModule)).toEqual([
            true,
            true,
            true,
            true,
        ]);
        expect(["main", "procedures/pricing", "shared/lib"].map(isPlatformModule)).toEqual([false, false, false]);
        const sources = new SourceMap(root);
        expect(await sources.sourceOf("r", "node:test", undefined)).toMatchObject({
            name: "node:test.js",
            presentationHint: "deemphasize",
        });
        expect(await sources.sourceOf("r", "shared/lib", "other")).not.toHaveProperty("presentationHint");
        expect(await sources.sourceOf("r", "procedures/missing", undefined)).not.toHaveProperty("presentationHint");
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
