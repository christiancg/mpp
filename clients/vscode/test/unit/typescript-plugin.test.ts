import { cpSync, mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import ts from "typescript";
import { afterEach, beforeEach, describe, expect, test } from "vitest";
import {
    ARGS_TYPES_FOLDER,
    JS_CONFIG_FILE,
    prepareJsProject,
    RESOURCES_TYPES_FOLDER,
    TYPES_FOLDER,
} from "../../src/core/js-project.js";
import { writeArgsTypes } from "../../src/core/procedure-args.js";
import { writeResourceTypes } from "../../src/core/resource-types.js";
import { argsDeclarationFor, init, resourcesDeclarationFor, type ArgsFiles } from "../../src/core/typescript-plugin.js";
import { COMPILING_TIMEOUT_MS, DECLARATIONS_FOLDER, typeErrors, writeProcedure } from "./support/js-check.js";

const EXAMPLE = join(import.meta.dirname, "..", "..", "..", "..", "examples", "auth");
const TOP_LEVEL_RETURN = 1108;
const WRONG_TYPE = 2322;

interface RegionService extends ts.LanguageService {
    getRegionSemanticDiagnostics(
        fileName: string,
        ranges: ts.TextRange[],
    ): { diagnostics: ts.Diagnostic[] } | undefined;
}

let root: string;

beforeEach(() => {
    root = mkdtempSync(join(tmpdir(), "mpp-vscode-plugin-"));
});

afterEach(() => {
    rmSync(root, { recursive: true, force: true });
});

function diagnostic(code: number): ts.Diagnostic {
    return {
        code,
        category: ts.DiagnosticCategory.Error,
        messageText: String(code),
        file: undefined,
        start: 0,
        length: 1,
    };
}

function decorate(service: object, languageServiceHost: object = {}): RegionService {
    const info = {
        languageService: service,
        languageServiceHost,
        project: { getCurrentDirectory: () => root },
        serverHost: ts.sys,
    } as unknown as ts.server.PluginCreateInfo;
    return init({ typescript: ts }).create(info) as RegionService;
}

const reporting = {
    getSemanticDiagnostics: () => [diagnostic(TOP_LEVEL_RETURN), diagnostic(WRONG_TYPE)],
    getRegionSemanticDiagnostics: () => ({
        diagnostics: [diagnostic(TOP_LEVEL_RETURN), diagnostic(WRONG_TYPE)],
        spans: [],
    }),
    getProgram: () => undefined,
};

function codes(found: readonly ts.Diagnostic[] | undefined): number[] | undefined {
    return found?.map((one) => one.code);
}

describe("typescript plugin", { timeout: COMPILING_TIMEOUT_MS }, () => {
    test("a script of a mirror may return at the top level, and keeps every other error", () => {
        mkdirSync(join(root, TYPES_FOLDER), { recursive: true });
        const service = decorate(reporting);
        const file = join(root, "procedures", "main.js");
        expect(codes(service.getSemanticDiagnostics(file))).toEqual([WRONG_TYPE]);
        expect(codes(service.getRegionSemanticDiagnostics(file, [])?.diagnostics)).toEqual([WRONG_TYPE]);
        expect(service.getProgram()).toBeUndefined();
    });

    test("other projects and TypeScript files keep the error", () => {
        const file = join(root, "procedures", "main.js");
        const service = decorate(reporting);
        expect(codes(service.getSemanticDiagnostics(file))).toEqual([TOP_LEVEL_RETURN, WRONG_TYPE]);
        expect(codes(service.getRegionSemanticDiagnostics(file, [])?.diagnostics)).toEqual([
            TOP_LEVEL_RETURN,
            WRONG_TYPE,
        ]);
        mkdirSync(join(root, TYPES_FOLDER), { recursive: true });
        expect(codes(service.getSemanticDiagnostics(join(root, "main.ts")))).toEqual([TOP_LEVEL_RETURN, WRONG_TYPE]);
    });

    test("a language service without range diagnostics answers none", () => {
        mkdirSync(join(root, TYPES_FOLDER), { recursive: true });
        const service = decorate({ getSemanticDiagnostics: () => [], getProgram: () => undefined });
        expect(service.getRegionSemanticDiagnostics(join(root, "procedures", "main.js"), [])).toBeUndefined();
    });
});

describe("type checking of a mirror", { timeout: COMPILING_TIMEOUT_MS }, () => {
    test("is on, without asking for types on plain JavaScript", async () => {
        await prepareJsProject(root, DECLARATIONS_FOLDER);
        writeProcedure(root, "plain", [
            'import db from "db";',
            "export function nameOf(id) { return db.findById(db.name, 'users', id).name; }",
            "const names = [];",
            "names.push(nameOf('u-1'));",
            "return { names };",
        ]);
        expect(typeErrors(root)).toEqual([]);
    });

    test("reports a wrong argument without any directive", async () => {
        await prepareJsProject(root, DECLARATIONS_FOLDER);
        writeProcedure(root, "wrong", ['import db from "db";', "return db.findById(db.name, 'users', 5);"]);
        expect(typeErrors(root)).toEqual([
            "/procedures/wrong.js: Argument of type 'number' is not assignable to parameter of type 'string'.",
        ]);
    });

    test("checks what a top-level return returns, nested and conditional ones included", async () => {
        await prepareJsProject(root, DECLARATIONS_FOLDER);
        const wrong = "Argument of type 'number' is not assignable to parameter of type 'string'.";
        const returned = {
            awaited: "return await db.findById(db.name, 'users', 5);",
            member: "return db.findById(db.name, 'users', 5).name;",
            property: "return { user: db.findById(db.name, 'users', 5) };",
            conditional: "if (db.name) { return db.name ? db.findById(db.name, 'users', 5) : null; }",
            callback: "return [1].map(() => db.findById(db.name, 'users', 5));",
            transaction: "return db.transaction(() => { return db.findById(db.name, 'users', 5); });",
            argument: "return String(db.findById(db.name, 'users', 5));",
        };
        for (const [name, line] of Object.entries(returned)) {
            writeProcedure(root, name, ['import db from "db";', line]);
        }
        writeProcedure(root, "valid", [
            'import db from "db";',
            "const helper = () => { return 1; };",
            "class Counter { static { helper(); } }",
            "if (db.name === 'x') { return; }",
            "return { found: db.findById(db.name, 'users', '5'), counter: new Counter(), n: helper() };",
        ]);
        expect(typeErrors(root).sort()).toEqual(
            Object.keys(returned)
                .map((name) => `/procedures/${name}.js: ${wrong}`)
                .sort(),
        );
    });

    test("accepts the example application, whose configuration is the generated one", async () => {
        cpSync(EXAMPLE, root, { recursive: true });
        await prepareJsProject(root, DECLARATIONS_FOLDER);
        await writeArgsTypes(root);
        await writeResourceTypes(root);
        expect(readdirSync(join(root, ARGS_TYPES_FOLDER)).length).toBeGreaterThan(0);
        expect(readdirSync(join(root, RESOURCES_TYPES_FOLDER)).sort()).toEqual(["lenient.d.ts", "strict.d.ts"]);
        expect(typeErrors(root)).toEqual([]);
        const example = readFileSync(join(root, JS_CONFIG_FILE), "utf8");
        rmSync(join(root, JS_CONFIG_FILE));
        await prepareJsProject(root, DECLARATIONS_FOLDER);
        expect(example).toBe(readFileSync(join(root, JS_CONFIG_FILE), "utf8"));
    });
});

describe("args resolution", { timeout: COMPILING_TIMEOUT_MS }, () => {
    const own = "/m/.mpp/types/args/main.d.ts";
    const generic = "/m/.mpp/types/mpp-args.d.ts";

    function files(...existing: string[]): ArgsFiles & { readonly written: Map<string, string> } {
        const written = new Map<string, string>();
        return {
            written,
            exists: (path) => existing.includes(path) || written.has(path),
            write: (path, content) => {
                written.set(path, content);
            },
        };
    }

    test("a procedure gets its own declaration, anything else in the mirror the generic one", () => {
        expect(argsDeclarationFor("/m", "/m/procedures/main.js", files(own, generic))).toBe(own);
        expect(argsDeclarationFor("/m", "/m/shared/main.js", files(own, generic))).toBe(generic);
        expect(argsDeclarationFor("/m", "/m/procedures/deep/main.js", files(generic))).toBe(generic);
        expect(argsDeclarationFor("/m", "/m/procedures/main.ts", files(generic))).toBe(generic);
        expect(argsDeclarationFor("/m", "/m/procedures/bad name.js", files(generic))).toBe(generic);
    });

    test("a procedure opened before its declaration was generated gets an every-shape one written for it", () => {
        const found = files(generic);
        expect(argsDeclarationFor("/m", "/m/procedures/main.js", found)).toBe(own);
        expect(found.written.get(own)).toContain("declare const args: mpp.AnyArgs;");
        const readOnly = {
            exists: (path: string) => path === generic,
            write: () => {
                throw new Error("EROFS");
            },
        };
        expect(argsDeclarationFor("/m", "/m/procedures/main.js", readOnly)).toBe(generic);
    });

    test("outside a prepared mirror, resolution is left alone", () => {
        expect(argsDeclarationFor("/m", "/other/procedures/main.js", files(own, generic))).toBeUndefined();
        expect(argsDeclarationFor("/m", "/m/procedures/main.js", files(own))).toBeUndefined();
    });

    test("resources are strict in the mirror, lenient in tests and shared modules, generic until generated", () => {
        const strict = "/m/.mpp/types/resources/strict.d.ts";
        const lenient = "/m/.mpp/types/resources/lenient.d.ts";
        const generic = "/m/.mpp/types/mpp-resources.d.ts";
        const all = files(strict, lenient, generic);
        expect(resourcesDeclarationFor("/m", "/m/procedures/main.js", all)).toBe(strict);
        expect(resourcesDeclarationFor("/m", "/m/resources/pgPool.js", all)).toBe(strict);
        expect(resourcesDeclarationFor("/m", "/m/tests/deep/main.test.js", all)).toBe(lenient);
        expect(resourcesDeclarationFor("/m", "/m/shared/util.js", all)).toBe(lenient);
        expect(resourcesDeclarationFor("/m", "/m/procedures/main.js", files(generic))).toBe(generic);
        expect(resourcesDeclarationFor("/m", "/m/procedures/main.js", files(strict))).toBeUndefined();
        expect(resourcesDeclarationFor("/m", "/other/procedures/main.js", all)).toBeUndefined();
        expect(
            resourcesDeclarationFor("C:\\m", "C:\\m\\tests\\a.test.js", files("C:/m/.mpp/types/mpp-resources.d.ts")),
        ).toBe("C:/m/.mpp/types/mpp-resources.d.ts");
    });

    test("Windows paths compare with forward slashes", () => {
        expect(argsDeclarationFor("C:\\m", "C:\\m\\procedures\\main.js", files("C:/m/.mpp/types/mpp-args.d.ts"))).toBe(
            "C:/m/.mpp/types/args/main.d.ts",
        );
    });

    test("the server host resolves args to the procedure's declaration and keeps every other import", () => {
        mkdirSync(join(root, TYPES_FOLDER), { recursive: true });
        writeFileSync(join(root, TYPES_FOLDER, "mpp-args.d.ts"), "");
        const elsewhere = { resolvedModule: { resolvedFileName: "/x/db.d.ts", extension: ts.Extension.Dts } };
        const host = {
            resolveModuleNameLiterals: (literals: readonly ts.StringLiteralLike[]) => literals.map(() => elsewhere),
        } as unknown as ts.LanguageServiceHost;
        decorate(reporting, host);
        const literals = ["db", "args"].map((text) => ts.factory.createStringLiteral(text));
        const resolve = (file: string) =>
            host.resolveModuleNameLiterals?.(literals, file, undefined, {}, undefined as never, undefined);
        const declaration = join(root, ARGS_TYPES_FOLDER, "main.d.ts");
        const resolved = resolve(join(root, "procedures", "main.js"));
        expect(resolved?.[0]).toBe(elsewhere);
        expect(resolved?.[1]?.resolvedModule?.resolvedFileName).toBe(declaration.replaceAll("\\", "/"));
        expect(readFileSync(declaration, "utf8")).toContain("mpp.AnyArgs");
        expect(resolve(join(root, "shared", "main.js"))?.[1]?.resolvedModule?.resolvedFileName).toBe(
            join(root, TYPES_FOLDER, "mpp-args.d.ts").replaceAll("\\", "/"),
        );
        expect(resolve(join(tmpdir(), "elsewhere.js"))).toEqual([elsewhere, elsewhere]);
    });

    test("the server host resolves resources to the strict or the lenient declaration", () => {
        mkdirSync(join(root, RESOURCES_TYPES_FOLDER), { recursive: true });
        writeFileSync(join(root, TYPES_FOLDER, "mpp-resources.d.ts"), "");
        writeFileSync(join(root, RESOURCES_TYPES_FOLDER, "strict.d.ts"), "");
        writeFileSync(join(root, RESOURCES_TYPES_FOLDER, "lenient.d.ts"), "");
        const elsewhere = { resolvedModule: { resolvedFileName: "/x/db.d.ts", extension: ts.Extension.Dts } };
        const host = {
            resolveModuleNameLiterals: (literals: readonly ts.StringLiteralLike[]) => literals.map(() => elsewhere),
        } as unknown as ts.LanguageServiceHost;
        decorate(reporting, host);
        const literals = ["db", "resources"].map((text) => ts.factory.createStringLiteral(text));
        const resolvedIn = (...path: string[]) =>
            host.resolveModuleNameLiterals?.(
                literals,
                join(root, ...path),
                undefined,
                {},
                undefined as never,
                undefined,
            );
        const declared = (name: string) => join(root, RESOURCES_TYPES_FOLDER, name).replaceAll("\\", "/");
        expect(resolvedIn("procedures", "main.js")?.[0]).toBe(elsewhere);
        expect(resolvedIn("procedures", "main.js")?.[1]?.resolvedModule?.resolvedFileName).toBe(
            declared("strict.d.ts"),
        );
        expect(resolvedIn("tests", "main.test.js")?.[1]?.resolvedModule?.resolvedFileName).toBe(
            declared("lenient.d.ts"),
        );
    });

    test("a host without module resolution is left as it is", () => {
        const host = {};
        decorate(reporting, host);
        expect(host).toEqual({});
    });
});

describe("generated types changed on disk", () => {
    function script(path: string, { open = false, changed = true } = {}) {
        return { path, reads: 0, isScriptOpen: () => open, changed };
    }

    function reread(scripts: ReturnType<typeof script>[], missing: readonly string[] = []) {
        let refreshes = 0;
        const plugin = init({ typescript: ts });
        plugin.onConfigurationChanged?.({ revision: 0 });
        plugin.create({
            languageService: {},
            languageServiceHost: {},
            serverHost: { fileExists: (path: string) => !missing.includes(path) },
            project: {
                getCurrentDirectory: () => "/shop",
                getFileNames: () => scripts.map(({ path }) => path),
                getScriptInfo: (path: string) => {
                    const found = scripts.find((each) => each.path === path);
                    return (
                        found && {
                            isScriptOpen: found.isScriptOpen,
                            reloadFromFile: () => {
                                found.reads += 1;
                                return found.changed;
                            },
                        }
                    );
                },
                refreshDiagnostics: () => {
                    refreshes += 1;
                },
            },
        } as unknown as ts.server.PluginCreateInfo);
        plugin.onConfigurationChanged?.({ revision: 1 });
        return { read: scripts.filter(({ reads }) => reads > 0).map(({ path }) => path), refreshes };
    }

    test("are read again when the extension says so, without any file event", () => {
        const args = `/shop/${ARGS_TYPES_FOLDER}/greet.d.ts`;
        const resources = `/shop/${RESOURCES_TYPES_FOLDER}/strict.d.ts`;
        const others = [
            "/shop/procedures/greet.js",
            `/shop/${TYPES_FOLDER}/mpp-args.d.ts`,
            `/other/${ARGS_TYPES_FOLDER}/a.d.ts`,
        ];
        expect(reread([args, resources, ...others].map((path) => script(path)))).toEqual({
            read: [args, resources],
            refreshes: 1,
        });
    });

    test("an unchanged one refreshes nothing, and an open or deleted one is left alone", () => {
        const path = (name: string): string => `/shop/${ARGS_TYPES_FOLDER}/${name}.d.ts`;
        expect(
            reread(
                [script(path("same"), { changed: false }), script(path("open"), { open: true }), script(path("gone"))],
                [path("gone")],
            ),
        ).toEqual({ read: [path("same")], refreshes: 0 });
    });
});
