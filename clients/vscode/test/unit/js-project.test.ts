import { mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, test } from "vitest";
import { ensureJsConfig, JS_CONFIG_FILE } from "../../src/core/js-project.js";
import { itemOf } from "../../src/core/layout.js";

let root: string;

beforeEach(() => {
    root = mkdtempSync(join(tmpdir(), "mpp-vscode-js-project-"));
});

afterEach(() => {
    rmSync(root, { recursive: true, force: true });
});

describe("js project", () => {
    test("maps procedures/<name> imports onto the mirrored procedure files", async () => {
        expect(await ensureJsConfig(root)).toBe(true);
        const config = JSON.parse(readFileSync(join(root, JS_CONFIG_FILE), "utf8")) as {
            compilerOptions: { paths: Record<string, string[]> };
            include: string[];
        };
        expect(config.compilerOptions.paths).toEqual({ "procedures/*": ["./procedures/*.js"] });
        expect(config.include).toEqual(["procedures/*.js"]);
    });

    test("never overwrites a config the user already has", async () => {
        writeFileSync(join(root, JS_CONFIG_FILE), "{}\n");
        expect(await ensureJsConfig(root)).toBe(false);
        expect(readFileSync(join(root, JS_CONFIG_FILE), "utf8")).toBe("{}\n");
    });

    test("is not a mirror item, so it is never pushed", () => {
        expect(itemOf(JS_CONFIG_FILE)).toBeUndefined();
    });

    test("a write failure other than an existing file is reported", async () => {
        await expect(ensureJsConfig(join(root, "missing"))).rejects.toMatchObject({ code: "ENOENT" });
    });
});
