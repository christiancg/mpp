import { mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, statSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, test } from "vitest";
import { ARGS_TYPES_FOLDER } from "../../src/core/js-project.js";
import { argsDeclaration, argsTypeOf, bindingOf, jsonTypeOf, writeArgsTypes } from "../../src/core/procedure-args.js";

let root: string;

beforeEach(() => {
    root = mkdtempSync(join(tmpdir(), "mpp-vscode-args-"));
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
    return readFileSync(join(root, ARGS_TYPES_FOLDER, `${name}.d.ts`), "utf8");
}

function typeIn(declaration: string): string {
    return /declare const args: (.*);/.exec(declaration)?.[1] ?? "";
}

describe("procedure args bindings", () => {
    test("an after trigger binds TriggerArgs and a before trigger binds nothing", () => {
        expect(bindingOf("trigger", { procedureName: "p" })).toEqual({ kind: "trigger" });
        expect(bindingOf("trigger", { procedureName: "p", timing: "AFTER" })).toEqual({ kind: "trigger" });
        expect(bindingOf("trigger", { procedureName: "p", timing: "BEFORE" })).toBeUndefined();
    });

    test("a schedule binds its own args, or an empty object when it has none", () => {
        expect(bindingOf("schedule", { args: { days: 1 } })).toEqual({ kind: "schedule", args: { days: 1 } });
        expect(bindingOf("schedule", {})).toEqual({ kind: "schedule", args: {} });
        expect(bindingOf("entrypoint", {})).toEqual({ kind: "entrypoint" });
        expect(bindingOf("middleware", {})).toEqual({ kind: "middleware" });
    });

    test("a JSON value becomes its structural type", () => {
        expect(jsonTypeOf({})).toBe("{}");
        expect(jsonTypeOf(null)).toBe("null");
        expect(jsonTypeOf([])).toBe("unknown[]");
        expect(jsonTypeOf([1, 2, "a"])).toBe("(number | string)[]");
        expect(jsonTypeOf({ days: 1, region: "eu", dry: false, tags: ["a"], "odd key": { n: null } })).toBe(
            '{ "days": number; "region": string; "dry": boolean; "tags": (string)[]; "odd key": { "n": null } }',
        );
    });

    test("no binding shows every shape, one binding its own, several all of theirs merged", () => {
        expect(argsTypeOf([])).toBe("mpp.AnyArgs");
        expect(argsTypeOf([{ kind: "entrypoint" }, { kind: "entrypoint" }])).toBe("mpp.EntrypointArgs");
        expect(argsTypeOf([{ kind: "schedule", args: { days: 1 } }])).toBe('{ "days": number }');
        expect(argsTypeOf([{ kind: "trigger" }, { kind: "entrypoint" }])).toBe(
            "mpp.EntrypointArgs & mpp.TriggerArgs & Record<string, any>",
        );
    });

    test("the declaration keeps the args namespace of named types", () => {
        const text = argsDeclaration([{ kind: "middleware" }]);
        expect(text).toContain("declare const args: mpp.MiddlewareArgs;");
        expect(text).toContain("type AnyArgs = mpp.AnyArgs;");
        expect(text).toMatch(/export = args;\n$/);
    });
});

describe("writing the args types of a mirror", () => {
    test("writes one declaration per procedure from every binding folder", async () => {
        put("procedures/http.js", "");
        put("procedures/hook.js", "");
        put("procedures/audit.js", "");
        put("procedures/nightly.js", "");
        put("procedures/mixed.js", "");
        put("procedures/free.js", "");
        put("entrypoints/get.json", { name: "get", procedureName: "http" });
        put("entrypoints/mixed.json", { name: "mixed", procedureName: "mixed" });
        put("middlewares/auth.json", { name: "auth", procedureName: "hook" });
        put("collections/orders/triggers/audit.json", { name: "audit", procedureName: "audit" });
        put("collections/orders/triggers/check.json", { name: "check", procedureName: "free", timing: "BEFORE" });
        put("collections/users/triggers/mix.json", { name: "mix", procedureName: "mixed" });
        put("schedules/nightly.json", { name: "nightly", procedureName: "nightly", args: { days: 1 } });
        await writeArgsTypes(root);
        expect(readdirSync(join(root, ARGS_TYPES_FOLDER)).sort()).toEqual([
            "audit.d.ts",
            "free.d.ts",
            "hook.d.ts",
            "http.d.ts",
            "mixed.d.ts",
            "nightly.d.ts",
        ]);
        expect(typeIn(declared("http"))).toBe("mpp.EntrypointArgs");
        expect(typeIn(declared("hook"))).toBe("mpp.MiddlewareArgs");
        expect(typeIn(declared("audit"))).toBe("mpp.TriggerArgs");
        expect(typeIn(declared("nightly"))).toBe('{ "days": number }');
        expect(typeIn(declared("free"))).toBe("mpp.AnyArgs");
        expect(typeIn(declared("mixed"))).toBe("mpp.EntrypointArgs & mpp.TriggerArgs & Record<string, any>");
    });

    test("skips broken or unbound definitions and bindings to procedures that are not there", async () => {
        put("procedures/main.js", "");
        put("entrypoints/broken.json", "{ not json");
        put("entrypoints/list.json", "[1, 2]");
        put("entrypoints/nameless.json", { name: "nameless" });
        put("entrypoints/ghost.json", { name: "ghost", procedureName: "ghost" });
        put("middlewares/bad name.json", { procedureName: "main" });
        await writeArgsTypes(root);
        expect(readdirSync(join(root, ARGS_TYPES_FOLDER))).toEqual(["main.d.ts"]);
        expect(typeIn(declared("main"))).toBe("mpp.AnyArgs");
    });

    test("follows a binding that changes, drops a removed procedure, and leaves unchanged files alone", async () => {
        put("procedures/main.js", "");
        put("procedures/gone.js", "");
        await writeArgsTypes(root);
        const unchanged = join(root, ARGS_TYPES_FOLDER, "gone.d.ts");
        const before = statSync(unchanged).mtimeMs;
        put("entrypoints/get.json", { procedureName: "main" });
        await new Promise((resolve) => setTimeout(resolve, 20));
        await writeArgsTypes(root);
        expect(typeIn(declared("main"))).toBe("mpp.EntrypointArgs");
        expect(statSync(unchanged).mtimeMs).toBe(before);
        rmSync(join(root, "procedures", "gone.js"));
        put(join(ARGS_TYPES_FOLDER, "notes.txt"), "kept");
        await writeArgsTypes(root);
        expect(readdirSync(join(root, ARGS_TYPES_FOLDER)).sort()).toEqual(["main.d.ts", "notes.txt"]);
    });

    test("a mirror without procedures gets an empty folder", async () => {
        await writeArgsTypes(root);
        expect(readdirSync(join(root, ARGS_TYPES_FOLDER))).toEqual([]);
    });
});
