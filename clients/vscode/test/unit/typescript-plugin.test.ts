import { cpSync, mkdirSync, mkdtempSync, readFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import ts from "typescript";
import { afterEach, beforeEach, describe, expect, test } from "vitest";
import { JS_CONFIG_FILE, prepareJsProject, TYPES_FOLDER } from "../../src/core/js-project.js";
import { init } from "../../src/core/typescript-plugin.js";
import { DECLARATIONS_FOLDER, typeErrors, writeProcedure } from "./support/js-check.js";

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

function decorate(service: object): RegionService {
    const info = {
        languageService: service,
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

describe("typescript plugin", () => {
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

describe("type checking of a mirror", () => {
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
        expect(typeErrors(root)).toEqual([]);
        const example = readFileSync(join(root, JS_CONFIG_FILE), "utf8");
        rmSync(join(root, JS_CONFIG_FILE));
        await prepareJsProject(root, DECLARATIONS_FOLDER);
        expect(example).toBe(readFileSync(join(root, JS_CONFIG_FILE), "utf8"));
    });
});
