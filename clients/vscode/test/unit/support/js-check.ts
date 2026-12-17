import { mkdirSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import ts from "typescript";
import { JS_CONFIG_FILE } from "../../../src/core/js-project.js";
import { checkReturnedExpressions, withoutTopLevelReturn } from "../../../src/core/typescript-plugin.js";

export const DECLARATIONS_FOLDER = join(import.meta.dirname, "..", "..", "..", "media");

export function writeProcedure(root: string, name: string, source: string | string[]): void {
    mkdirSync(join(root, "procedures"), { recursive: true });
    writeFileSync(join(root, "procedures", `${name}.js`), Array.isArray(source) ? source.join("\n") : source);
}

export function typeErrors(root: string): string[] {
    const configPath = join(root, JS_CONFIG_FILE);
    const { config } = ts.readConfigFile(configPath, (path) => ts.sys.readFile(path)) as { config: object };
    const parsed = ts.parseJsonConfigFileContent(config, ts.sys, root, {}, configPath);
    const program = ts.createProgram(parsed.fileNames, parsed.options);
    for (const fileName of parsed.fileNames.filter((name) => name.endsWith(".js"))) {
        checkReturnedExpressions(ts, program, fileName);
    }
    return withoutTopLevelReturn(ts.getPreEmitDiagnostics(program)).map((diagnostic) => {
        const where = diagnostic.file === undefined ? "" : `${diagnostic.file.fileName.slice(root.length)}: `;
        return `${where}${ts.flattenDiagnosticMessageText(diagnostic.messageText, "\n")}`;
    });
}
