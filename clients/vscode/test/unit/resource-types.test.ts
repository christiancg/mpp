import { mkdirSync, mkdtempSync, readFileSync, rmSync, statSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, test } from "vitest";
import { RESOURCES_TYPES_FOLDER } from "../../src/core/js-project.js";
import {
    LENIENT_DECLARATION,
    resourceEntriesIn,
    resourcesDeclaration,
    STRICT_DECLARATION,
    writeResourceTypes,
} from "../../src/core/resource-types.js";

let root: string;

beforeEach(() => {
    root = mkdtempSync(join(tmpdir(), "mpp-vscode-resources-"));
});

afterEach(() => {
    rmSync(root, { recursive: true, force: true });
});

function put(path: string, content: string | object): void {
    const full = join(root, path);
    mkdirSync(join(full, ".."), { recursive: true });
    writeFileSync(full, typeof content === "string" ? content : JSON.stringify(content));
}

function declared(name: string): string {
    return readFileSync(join(root, RESOURCES_TYPES_FOLDER, name), "utf8");
}

describe("resources declaration", () => {
    test("a config is its frozen value, a secret a string and a service a stub of its module", () => {
        const declaration = resourcesDeclaration(
            [
                { name: "flags", kind: "config", value: { beta: true, limits: [1, 2] } },
                { name: "empty", kind: "config", value: null },
                { name: "apiKey", kind: "secret" },
                { name: "pgPool", kind: "service", hasSource: true },
            ],
            false,
        );
        expect(declaration).toContain('"flags": mpp.Frozen<{ "beta": boolean; "limits": (number)[] }>;');
        expect(declaration).toContain('"empty": mpp.Frozen<null>;');
        expect(declaration).toContain('"apiKey": string;');
        expect(declaration).toContain('"pgPool": mpp.ServiceStub<typeof import("../../../resources/pgPool.js")>;');
        expect(declaration).toContain(
            'interface Services {\n    "pgPool": typeof import("../../../resources/pgPool.js");\n}',
        );
        expect(declaration).toContain("function get<N extends keyof Values>(name: N): Values[N];");
        expect(declaration).toContain("function get(name: string): string;");
        expect(declaration).not.toContain("function instantiate(name: string)");
        expect(declaration.endsWith("export = resources;\n")).toBe(true);
    });

    test("a service whose source is hidden answers any function", () => {
        const declaration = resourcesDeclaration([{ name: "hidden", kind: "service", hasSource: false }], false);
        expect(declaration).toContain('"hidden": { readonly [name: string]: (...args: any[]) => Promise<any> };');
        expect(declaration).toContain('"hidden": Record<string, (...args: any[]) => any>;');
    });

    test("the lenient declaration also takes any name", () => {
        const declaration = resourcesDeclaration([], true);
        expect(declaration).toContain("interface Values {\n}");
        expect(declaration).toContain("function get(name: string): any;");
        expect(declaration).toContain("function instantiate(name: string): any;");
    });
});

describe("resources in the mirror", () => {
    test("disabled, malformed, unknown-kind and badly named resources are left out", async () => {
        put("resources/flags.json", { name: "flags", kind: "config", value: 1 });
        put("resources/apiKey.json", { name: "apiKey", kind: "secret" });
        put("resources/pgPool.json", { name: "pgPool", kind: "service" });
        put("resources/pgPool.js", "export const query = () => 1;");
        put("resources/lonely.json", { name: "lonely", kind: "service" });
        put("resources/off.json", { name: "off", kind: "config", value: 1, enabled: false });
        put("resources/broken.json", "{not json");
        put("resources/array.json", "[]");
        put("resources/odd.json", { name: "odd", kind: "queue" });
        put("resources/bad name.json", { kind: "config", value: 1 });
        put("resources/plain.json", { name: "plain", kind: "config" });
        expect(await resourceEntriesIn(root)).toEqual([
            { name: "apiKey", kind: "secret" },
            { name: "flags", kind: "config", value: 1 },
            { name: "lonely", kind: "service", hasSource: false },
            { name: "pgPool", kind: "service", hasSource: true },
            { name: "plain", kind: "config", value: null },
        ]);
    });

    test("a mirror without resources writes declarations that know no name", async () => {
        await writeResourceTypes(root);
        expect(declared(STRICT_DECLARATION)).toContain("interface Values {\n}");
        expect(declared(LENIENT_DECLARATION)).toContain("function get(name: string): any;");
    });

    test("both declarations are rewritten only when a resource changes", async () => {
        put("resources/flags.json", { name: "flags", kind: "config", value: 1 });
        await writeResourceTypes(root);
        const strict = join(root, RESOURCES_TYPES_FOLDER, STRICT_DECLARATION);
        const written = statSync(strict).mtimeMs;
        await new Promise((resolve) => setTimeout(resolve, 20));
        await writeResourceTypes(root);
        expect(statSync(strict).mtimeMs).toBe(written);
        put("resources/flags.json", { name: "flags", kind: "config", value: "on" });
        await writeResourceTypes(root);
        expect(declared(STRICT_DECLARATION)).toContain('"flags": mpp.Frozen<string>;');
        expect(declared(LENIENT_DECLARATION)).toContain('"flags": mpp.Frozen<string>;');
    });
});
