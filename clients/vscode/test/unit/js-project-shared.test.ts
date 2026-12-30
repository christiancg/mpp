import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, test } from "vitest";
import { prepareJsProject } from "../../src/core/js-project.js";
import { COMPILING_TIMEOUT_MS, DECLARATIONS_FOLDER, typeErrors, writeProcedure } from "./support/js-check.js";
import { jsService, readJsConfig } from "./support/js-service.js";

const LIB = ["export const one = 1;", "export function double(n = 0) { return n * 2; }", ""].join("\n");

let root: string;

beforeEach(async () => {
    root = mkdtempSync(join(tmpdir(), "mpp-vscode-js-shared-"));
    await prepareJsProject(root, DECLARATIONS_FOLDER);
    mkdirSync(join(root, "shared"), { recursive: true });
    writeFileSync(join(root, "shared", "lib.js"), LIB);
});

afterEach(() => {
    rmSync(root, { recursive: true, force: true });
});

describe("js project shared modules", { timeout: COMPILING_TIMEOUT_MS }, () => {
    test("the generated config maps shared/<name> onto the mirrored shared folder", () => {
        const config = readJsConfig(root);
        expect(config.compilerOptions.paths).toEqual({
            "procedures/*": ["./procedures/*.js"],
            "shared/*": ["./shared/*.js"],
            args: ["./.mpp/types/mpp-args.d.ts"],
            resources: ["./.mpp/types/mpp-resources.d.ts"],
        });
        expect(config.include).toContain("shared/*.js");
        expect(config.include).toContain("resources/*.js");
        expect(config.compilerOptions.types).toEqual([]);
    });

    test("a procedure importing a shared module type-checks", () => {
        writeProcedure(root, "main", [
            'import { one, double } from "shared/lib";',
            "/** @type {number} */",
            "const two = double(one);",
            "return two;",
        ]);
        expect(typeErrors(root)).toEqual([]);
    });

    test("a misspelt export of a shared module is reported", () => {
        writeProcedure(root, "main", ['import { onee } from "shared/lib";', "return onee;"]);
        const errors = typeErrors(root);
        expect(errors).toHaveLength(1);
        expect(errors[0]).toContain("onee");
    });

    test("the import completes the module's exports and its definition is the mirrored file", () => {
        const service = jsService(root);
        expect(service.completionsAt("procedures/main.js", 'import {  } from "shared/lib";\n', "import { ")).toEqual(
            expect.arrayContaining(["one", "double"]),
        );
        const source = 'import { double } from "shared/lib";\nreturn double(2);\n';
        expect(service.definitionOf("procedures/main.js", source, "import { dou")).toEqual(["shared/lib.js"]);
        expect(service.definitionOf("procedures/main.js", source, "return dou")).toEqual(["shared/lib.js"]);
    });
});
