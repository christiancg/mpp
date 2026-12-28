import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, test } from "vitest";
import { prepareJsProject } from "../../src/core/js-project.js";
import { writeResourceTypes } from "../../src/core/resource-types.js";
import { completionsIn, DECLARATIONS_FOLDER, typeErrors } from "./support/js-check.js";

const COMPILING_TIMEOUT_MS = 30_000;
const IMPORT = 'import resources from "resources";';

let root: string;

function put(path: string, content: string | object | string[]): void {
    const full = join(root, path);
    mkdirSync(join(full, ".."), { recursive: true });
    const text = Array.isArray(content) ? content.join("\n") : content;
    writeFileSync(full, typeof text === "string" ? text : JSON.stringify(text));
}

beforeEach(async () => {
    root = mkdtempSync(join(tmpdir(), "mpp-vscode-js-resources-"));
    await prepareJsProject(root, DECLARATIONS_FOLDER);
    put("resources/flags.json", { name: "flags", kind: "config", value: { beta: true, limits: { daily: 25 } } });
    put("resources/apiKey.json", { name: "apiKey", kind: "secret" });
    put("resources/pgPool.json", { name: "pgPool", kind: "service" });
    put("resources/pgPool.js", [
        "export async function start() {}",
        "export async function stop() {}",
        "/** @param {string} sql */",
        "export function query(sql) { return sql.length; }",
        "export const poolSize = 4;",
    ]);
    put("resources/old.json", { name: "old", kind: "config", value: 1, enabled: false });
    await writeResourceTypes(root);
});

afterEach(() => {
    rmSync(root, { recursive: true, force: true });
});

describe("resources in a script", { timeout: COMPILING_TIMEOUT_MS }, () => {
    test("each resource is typed by its kind", () => {
        put("procedures/reads.js", [
            IMPORT,
            '/** @type {boolean} */ const beta = resources.get("flags").beta;',
            '/** @type {number} */ const daily = resources.get("flags").limits.daily;',
            '/** @type {string} */ const key = resources.get("apiKey");',
            '/** @type {Promise<number>} */ const rows = resources.get("pgPool").query("select 1");',
            '/** @type {Promise<void>} */ const started = resources.instantiate("pgPool").start();',
            "/** @type {boolean} */ const known = resources.has(key);",
            "return [beta, daily, rows, started, known, resources.names()];",
        ]);
        expect(typeErrors(root)).toEqual([]);
    });

    test("a config is read-only, a secret is a string and a stub has no lifecycle hooks", () => {
        put("procedures/misuse.js", [
            IMPORT,
            'resources.get("flags").limits.daily = 3;',
            '/** @type {number} */ const key = resources.get("apiKey");',
            'resources.get("pgPool").start();',
            'resources.get("pgPool").poolSize;',
            "return key;",
        ]);
        expect(typeErrors(root)).toEqual([
            "/procedures/misuse.js: Cannot assign to 'daily' because it is a read-only property.",
            "/procedures/misuse.js: Type 'string' is not assignable to type 'number'.",
            expect.stringMatching(/^\/procedures\/misuse\.js: Property 'start' does not exist on type/),
            expect.stringMatching(/^\/procedures\/misuse\.js: Property 'poolSize' does not exist on type/),
        ]);
    });

    test("a name the mirror lacks is a string outside tests and shared modules, and anything inside them", () => {
        const unknown = [
            IMPORT,
            '/** @type {number} */ export const value = resources.get("nope");',
            '/** @type {number} */ export const disabled = resources.get("old");',
        ];
        put("procedures/unknown.js", [...unknown, "return value;"]);
        put("tests/unknown.test.js", unknown);
        put("shared/unknown.js", unknown);
        expect(typeErrors(root)).toEqual([
            "/procedures/unknown.js: Type 'string' is not assignable to type 'number'.",
            "/procedures/unknown.js: Type 'string' is not assignable to type 'number'.",
        ]);
    });

    test("an unknown service is still an error to instantiate outside tests", () => {
        put("procedures/instantiates.js", [IMPORT, 'return resources.instantiate("nope");']);
        put("tests/instantiates.test.js", [IMPORT, 'resources.instantiate("nope");']);
        expect(typeErrors(root)).toEqual([
            expect.stringMatching(/^\/procedures\/instantiates\.js: Argument of type '"nope"' is not assignable/),
        ]);
    });

    test("the names complete inside get and instantiate", () => {
        put("procedures/names.js", [IMPORT, 'resources.get("");', 'resources.instantiate("");', "return 1;"]);
        expect(completionsIn(root, "procedures/names.js", 'resources.get("')).toEqual(["apiKey", "flags", "pgPool"]);
        expect(completionsIn(root, "procedures/names.js", 'resources.instantiate("')).toEqual(["pgPool"]);
    });

    test("before anything is generated, the generic declaration takes any name", () => {
        rmSync(join(root, ".mpp", "types", "resources"), { recursive: true });
        put("procedures/early.js", [IMPORT, '/** @type {number} */ const any = resources.get("nope");', "return any;"]);
        expect(typeErrors(root)).toEqual([]);
    });
});
