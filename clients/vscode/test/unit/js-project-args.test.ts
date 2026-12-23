import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import ts from "typescript";
import { afterEach, beforeEach, describe, expect, test } from "vitest";
import { JS_CONFIG_FILE, prepareJsProject } from "../../src/core/js-project.js";
import { writeArgsTypes } from "../../src/core/procedure-args.js";
import { argsFilesOn, resolvingArgs } from "../../src/core/typescript-plugin.js";
import { DECLARATIONS_FOLDER, typeErrors, writeProcedure } from "./support/js-check.js";

let root: string;

beforeEach(async () => {
    root = mkdtempSync(join(tmpdir(), "mpp-vscode-js-args-"));
    await prepareJsProject(root, DECLARATIONS_FOLDER);
});

afterEach(() => {
    rmSync(root, { recursive: true, force: true });
});

function bind(path: string, definition: object): void {
    mkdirSync(join(root, path, ".."), { recursive: true });
    writeFileSync(join(root, path), JSON.stringify(definition));
}

async function procedure(name: string, lines: string[]): Promise<void> {
    writeProcedure(root, name, ['import args from "args";', ...lines]);
    await writeArgsTypes(root);
}

function completionsAfter(name: string, marker: string): string[] {
    const file = join(root, "procedures", `${name}.js`);
    const { config } = ts.readConfigFile(join(root, JS_CONFIG_FILE), (path) => ts.sys.readFile(path)) as {
        config: object;
    };
    const parsed = ts.parseJsonConfigFileContent(config, ts.sys, root);
    const host: ts.LanguageServiceHost = {
        getCompilationSettings: () => parsed.options,
        getScriptFileNames: () => parsed.fileNames,
        getScriptVersion: () => "1",
        getScriptSnapshot: (path) => {
            const text = ts.sys.readFile(path);
            return text === undefined ? undefined : ts.ScriptSnapshot.fromString(text);
        },
        getCurrentDirectory: () => root,
        getDefaultLibFileName: (options) => ts.getDefaultLibFilePath(options),
        fileExists: (path) => ts.sys.fileExists(path),
        readFile: (path) => ts.sys.readFile(path),
    };
    host.resolveModuleNameLiterals = resolvingArgs(ts, root, argsFilesOn(ts.sys), (literals, containingFile) =>
        literals.map((literal) => ts.resolveModuleName(literal.text, containingFile, parsed.options, ts.sys)),
    );
    const service = ts.createLanguageService(host);
    const text = readFileSync(file, "utf8");
    const found = service.getCompletionsAtPosition(file, text.indexOf(marker) + marker.length, {});
    return (found?.entries ?? []).map((entry) => entry.name).sort();
}

const WRONG_NUMBER = "Type 'string' is not assignable to type 'number'.";

const COMPILING_TIMEOUT_MS = 30_000;

describe("args of a procedure", { timeout: COMPILING_TIMEOUT_MS }, () => {
    test("nothing binds it: every shape is offered, and custom args still pass", async () => {
        await procedure("free", [
            "/** @type {string} */ const path = args.path;",
            "/** @type {string} */ const event = args.event;",
            "/** @type {string} */ const phase = args.middleware.phase;",
            "/** @type {number} */ const custom = args.anythingElse;",
            "/** @type {number} */ const wrong = args.collection;",
            "return args.x;",
        ]);
        expect(typeErrors(root)).toEqual([`/procedures/free.js: ${WRONG_NUMBER}`]);
        expect(completionsAfter("free", "return args.")).toEqual(
            expect.arrayContaining(["body", "collection", "event", "headers", "locals", "middleware", "path", "query"]),
        );
    });

    test("an entrypoint binds HttpArgs, so a trigger field is an error", async () => {
        bind("entrypoints/get.json", { name: "get", procedureName: "http" });
        await procedure("http", ["/** @type {string} */ const path = args.path;", "return args.event;"]);
        expect(typeErrors(root)).toEqual(["/procedures/http.js: Property 'event' does not exist on type 'HttpArgs'."]);
        const offered = completionsAfter("http", "return args.");
        expect(offered).toEqual(expect.arrayContaining(["path", "query", "remoteAddress"]));
        expect(offered).not.toContain("event");
    });

    test("an after trigger binds TriggerArgs with its event values", async () => {
        bind("collections/orders/triggers/audit.json", { name: "audit", procedureName: "audit" });
        await procedure("audit", ['const moved = args.event === "MOVED";', "return moved;"]);
        expect(typeErrors(root)).toEqual([
            '/procedures/audit.js: This comparison appears to be unintentional because the types \'"CREATED" | "UPDATED" | "DELETED"\' and \'"MOVED"\' have no overlap.',
        ]);
    });

    test("a middleware binds MiddlewareArgs", async () => {
        bind("middlewares/auth.json", { name: "auth", procedureName: "auth" });
        await procedure("auth", [
            '/** @type {"INGRESS" | "EGRESS"} */ const phase = args.middleware.phase;',
            "return phase;",
        ]);
        expect(typeErrors(root)).toEqual([]);
        expect(completionsAfter("auth", "args.")).toEqual(expect.arrayContaining(["middleware", "target", "locals"]));
    });

    test("a schedule binds the shape of its own args", async () => {
        bind("schedules/nightly.json", { name: "nightly", procedureName: "nightly", args: { days: 1, region: "eu" } });
        await procedure("nightly", ["/** @type {number} */ const region = args.region;", "return args.days;"]);
        expect(typeErrors(root)).toEqual([`/procedures/nightly.js: ${WRONG_NUMBER}`]);
        expect(completionsAfter("nightly", "return args.")).toEqual(["days", "region"]);
    });

    test("an entrypoint and a trigger together offer both shapes", async () => {
        bind("entrypoints/get.json", { name: "get", procedureName: "both" });
        bind("collections/orders/triggers/audit.json", { name: "audit", procedureName: "both" });
        await procedure("both", ["/** @type {string} */ const path = args.path;", "return args.event;"]);
        expect(typeErrors(root)).toEqual([]);
        expect(completionsAfter("both", "return args.")).toEqual(expect.arrayContaining(["event", "path"]));
    });

    test("the named shapes stay usable in JSDoc, and a shared module sees every shape", async () => {
        mkdirSync(join(root, "shared"));
        writeFileSync(
            join(root, "shared", "util.js"),
            ['import args from "args";', "/** @type {number} */", "export const event = args.event;"].join("\n"),
        );
        bind("entrypoints/get.json", { name: "get", procedureName: "http" });
        await procedure("http", [
            "/** @param {args.TriggerArgs} trigger */",
            "function eventOf(trigger) { return trigger.event; }",
            "return eventOf(/** @type {any} */ (args));",
        ]);
        expect(typeErrors(root)).toEqual([
            expect.stringMatching(/^\/shared\/util\.js: Type '.+' is not assignable to type 'number'/),
        ]);
    });
});
