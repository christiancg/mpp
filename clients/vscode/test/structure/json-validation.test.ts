import { readFileSync } from "node:fs";
import { join } from "node:path";
import { expect, test } from "vitest";
import {
    allSchemas,
    COLLECTION_SCHEMA,
    COLLECTION_SCHEMA_META,
    MIRROR_SCHEMA_GLOBS,
    PERMISSIONS_SCHEMA_GLOB,
    REMOTE_SCHEMA_PREFIX,
    schemaFileOf,
} from "../../src/core/json-schemas.js";

const ROOT = join(import.meta.dirname, "..", "..");

interface Manifest {
    readonly contributes: { readonly jsonValidation: readonly { fileMatch: string; url: string }[] };
}

function bundled(file: string): string {
    return `./dist/schemas/${file}`;
}

test("package.json validates every document from the server and the permissions editor against the built schemas", () => {
    const manifest = JSON.parse(readFileSync(join(ROOT, "package.json"), "utf8")) as Manifest;
    const remote = Object.entries(MIRROR_SCHEMA_GLOBS).map(([glob, target]) => ({
        fileMatch: `${REMOTE_SCHEMA_PREFIX}${glob}`,
        url: target === COLLECTION_SCHEMA ? COLLECTION_SCHEMA_META : bundled(schemaFileOf(target)),
    }));
    const expected = [...remote, { fileMatch: PERMISSIONS_SCHEMA_GLOB, url: bundled(schemaFileOf("permissions")) }];
    expect(manifest.contributes.jsonValidation).toEqual(expected);
    const named = expected.map((entry) => entry.url).filter((url) => url.startsWith("./dist/schemas/"));
    expect(named.sort()).toEqual(
        allSchemas()
            .map(([file]) => bundled(file))
            .sort(),
    );
});

test("the package ships the built schemas", () => {
    const ignore = readFileSync(join(ROOT, ".vscodeignore"), "utf8").split("\n");
    expect(ignore).toContain("!dist/schemas/**");
});
