import { mkdir, readdir, readFile, rm, writeFile } from "node:fs/promises";
import { join } from "node:path";
import { ARGS_TYPES_FOLDER } from "./js-project.js";
import { isName } from "./layout.js";
import { procedureNameOf } from "./procedure-references.js";

export type ArgsBinding =
    { readonly kind: "entrypoint" | "middleware" | "trigger" } | { readonly kind: "schedule"; readonly args: unknown };

const PROCEDURES_FOLDER = "procedures";
const SCRIPT_SUFFIX = ".js";
const DEFINITION_SUFFIX = ".json";
const DECLARATION_SUFFIX = ".d.ts";
const ANY_ARGS = "mpp.AnyArgs";
const MERGED_WITH_CUSTOM = "Record<string, any>";

const TYPE_OF_KIND = {
    entrypoint: "mpp.HttpArgs",
    middleware: "mpp.MiddlewareArgs",
    trigger: "mpp.TriggerArgs",
} as const;

const DEFINITION_FOLDERS = [
    { folder: "entrypoints", kind: "entrypoint" },
    { folder: "middlewares", kind: "middleware" },
    { folder: "schedules", kind: "schedule" },
] as const;

export function bindingOf(
    kind: ArgsBinding["kind"],
    definition: Readonly<Record<string, unknown>>,
): ArgsBinding | undefined {
    if (kind === "schedule") {
        return { kind, args: definition.args ?? {} };
    }
    return kind === "trigger" && definition.timing === "before" ? undefined : { kind };
}

export function jsonTypeOf(value: unknown): string {
    if (value === null) {
        return "null";
    }
    if (Array.isArray(value)) {
        const elements = [...new Set(value.map(jsonTypeOf))];
        return elements.length === 0 ? "unknown[]" : `(${elements.join(" | ")})[]`;
    }
    if (typeof value === "object") {
        const fields = Object.entries(value).map(([key, field]) => `${JSON.stringify(key)}: ${jsonTypeOf(field)}`);
        return fields.length === 0 ? "{}" : `{ ${fields.join("; ")} }`;
    }
    return ["string", "number", "boolean"].includes(typeof value) ? typeof value : "unknown";
}

function typeOfBinding(binding: ArgsBinding): string {
    return binding.kind === "schedule" ? jsonTypeOf(binding.args) : TYPE_OF_KIND[binding.kind];
}

export function argsTypeOf(bindings: readonly ArgsBinding[]): string {
    const types = [...new Set(bindings.map(typeOfBinding))].sort();
    if (types.length === 0) {
        return ANY_ARGS;
    }
    return types.length === 1 ? (types[0] ?? ANY_ARGS) : [...types, MERGED_WITH_CUSTOM].join(" & ");
}

export function argsDeclaration(bindings: readonly ArgsBinding[]): string {
    return [
        "declare namespace args {",
        "    type HttpArgs = mpp.HttpArgs;",
        "    type MiddlewareArgs = mpp.MiddlewareArgs;",
        "    type TriggerArgs = mpp.TriggerArgs;",
        "    type AnyArgs = mpp.AnyArgs;",
        "}",
        `declare const args: ${argsTypeOf(bindings)};`,
        "export = args;",
        "",
    ].join("\n");
}

export async function writeArgsTypes(root: string): Promise<void> {
    const bindings = await bindingsIn(root);
    const procedures = await namesIn(join(root, PROCEDURES_FOLDER), SCRIPT_SUFFIX);
    const folder = join(root, ARGS_TYPES_FOLDER);
    await mkdir(folder, { recursive: true });
    for (const name of procedures) {
        await writeIfChanged(join(folder, `${name}${DECLARATION_SUFFIX}`), argsDeclaration(bindings.get(name) ?? []));
    }
    for (const stale of (await namesIn(folder, DECLARATION_SUFFIX)).filter((name) => !procedures.includes(name))) {
        await rm(join(folder, `${stale}${DECLARATION_SUFFIX}`), { force: true });
    }
}

async function bindingsIn(root: string): Promise<Map<string, ArgsBinding[]>> {
    const found = new Map<string, ArgsBinding[]>();
    const add = async (path: string, kind: ArgsBinding["kind"]): Promise<void> => {
        const definition = await readDefinition(path);
        const procedure = procedureNameOf(definition);
        const binding = definition === undefined ? undefined : bindingOf(kind, definition);
        if (procedure !== undefined && binding !== undefined) {
            found.set(procedure, [...(found.get(procedure) ?? []), binding]);
        }
    };
    for (const { folder, kind } of DEFINITION_FOLDERS) {
        for (const name of await namesIn(join(root, folder), DEFINITION_SUFFIX)) {
            await add(join(root, folder, `${name}${DEFINITION_SUFFIX}`), kind);
        }
    }
    for (const collection of await namesIn(join(root, "collections"), "")) {
        const triggers = join(root, "collections", collection, "triggers");
        for (const name of await namesIn(triggers, DEFINITION_SUFFIX)) {
            await add(join(triggers, `${name}${DEFINITION_SUFFIX}`), "trigger");
        }
    }
    return found;
}

async function namesIn(folder: string, suffix: string): Promise<string[]> {
    const entries = await readdir(folder, { withFileTypes: true }).catch(() => []);
    return entries
        .filter((entry) => (suffix === "" ? entry.isDirectory() : entry.isFile() && entry.name.endsWith(suffix)))
        .map((entry) => entry.name.slice(0, entry.name.length - suffix.length))
        .filter(isName)
        .sort();
}

async function readDefinition(path: string): Promise<Readonly<Record<string, unknown>> | undefined> {
    try {
        const parsed: unknown = JSON.parse(await readFile(path, "utf8"));
        return typeof parsed === "object" && parsed !== null && !Array.isArray(parsed)
            ? (parsed as Record<string, unknown>)
            : undefined;
    } catch {
        return undefined;
    }
}

async function writeIfChanged(path: string, content: string): Promise<void> {
    if ((await readFile(path, "utf8").catch(() => undefined)) !== content) {
        await writeFile(path, content);
    }
}
