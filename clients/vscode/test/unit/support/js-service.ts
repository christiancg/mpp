import { readFileSync } from "node:fs";
import { join } from "node:path";
import ts from "typescript";
import { JS_CONFIG_FILE } from "../../../src/core/js-project.js";

export interface JsService {
    definitionOf(file: string, text: string, marker: string): string[];
    completionsAt(file: string, text: string, marker: string): string[];
}

export function jsService(root: string): JsService {
    const configPath = join(root, JS_CONFIG_FILE);
    const { config } = ts.readConfigFile(configPath, (path) => ts.sys.readFile(path)) as { config: object };
    const parsed = ts.parseJsonConfigFileContent(config, ts.sys, root, { checkJs: true }, configPath);
    const overrides = new Map<string, string>();
    const host: ts.LanguageServiceHost = {
        getScriptFileNames: () => [...new Set([...parsed.fileNames, ...overrides.keys()])],
        getScriptVersion: (fileName) => String(overrides.get(fileName)?.length ?? 0),
        getScriptSnapshot: (fileName) => {
            const text = overrides.get(fileName) ?? ts.sys.readFile(fileName);
            return text === undefined ? undefined : ts.ScriptSnapshot.fromString(text);
        },
        getCurrentDirectory: () => root,
        getCompilationSettings: () => parsed.options,
        getDefaultLibFileName: (options) => ts.getDefaultLibFilePath(options),
        fileExists: (path) => overrides.has(path) || ts.sys.fileExists(path),
        readFile: (path) => overrides.get(path) ?? ts.sys.readFile(path),
    };
    const service = ts.createLanguageService(host);
    const positionOf = (file: string, text: string, marker: string): { path: string; position: number } => {
        const path = join(root, file);
        overrides.set(path, text);
        const position = text.indexOf(marker) + marker.length;
        if (position < marker.length) {
            throw new Error(`${marker} is not in ${file}`);
        }
        return { path, position };
    };
    return {
        definitionOf(file, text, marker) {
            const { path, position } = positionOf(file, text, marker);
            return (service.getDefinitionAtPosition(path, position) ?? []).map((found) =>
                found.fileName.slice(root.length + 1),
            );
        },
        completionsAt(file, text, marker) {
            const { path, position } = positionOf(file, text, marker);
            return (service.getCompletionsAtPosition(path, position, {})?.entries ?? []).map((entry) => entry.name);
        },
    };
}

export function readJsConfig(root: string): { compilerOptions: { paths: object; types: string[] }; include: string[] } {
    return JSON.parse(readFileSync(join(root, JS_CONFIG_FILE), "utf8")) as {
        compilerOptions: { paths: object; types: string[] };
        include: string[];
    };
}
