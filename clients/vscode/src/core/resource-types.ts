import { mkdir } from "node:fs/promises";
import { join } from "node:path";
import { RESOURCES_TYPES_FOLDER } from "./js-project.js";
import { namesIn, readDefinition, writeIfChanged } from "./mirror-files.js";
import { jsonTypeOf } from "./procedure-args.js";

export type ResourceEntry =
    | { readonly name: string; readonly kind: "CONFIG"; readonly value: unknown }
    | { readonly name: string; readonly kind: "SECRET" }
    | { readonly name: string; readonly kind: "SERVICE"; readonly hasSource: boolean };

export const STRICT_DECLARATION = "strict.d.ts";
export const LENIENT_DECLARATION = "lenient.d.ts";

const RESOURCES_FOLDER = "resources";
const DEFINITION_SUFFIX = ".json";
const SOURCE_SUFFIX = ".js";
const SOURCES_FROM_TYPES = "../../../resources";
const HIDDEN_SERVICE_STUB = "{ readonly [name: string]: (...args: any[]) => Promise<any> }";
const HIDDEN_SERVICE_MODULE = "Record<string, (...args: any[]) => any>";
const UNMIRRORED_RESOURCE = "string";

function moduleTypeOf(name: string): string {
    return `typeof import(${JSON.stringify(`${SOURCES_FROM_TYPES}/${name}${SOURCE_SUFFIX}`)})`;
}

function valueTypeOf(entry: ResourceEntry): string {
    switch (entry.kind) {
        case "CONFIG":
            return `mpp.Frozen<${jsonTypeOf(entry.value)}>`;
        case "SECRET":
            return "string";
        case "SERVICE":
            return entry.hasSource ? `mpp.ServiceStub<${moduleTypeOf(entry.name)}>` : HIDDEN_SERVICE_STUB;
    }
}

function serviceModuleOf(entry: ResourceEntry): string | undefined {
    if (entry.kind !== "SERVICE") {
        return undefined;
    }
    return entry.hasSource ? moduleTypeOf(entry.name) : HIDDEN_SERVICE_MODULE;
}

function interfaceOf(name: string, members: readonly (readonly [string, string])[]): string[] {
    return [`interface ${name} {`, ...members.map(([key, type]) => `    ${JSON.stringify(key)}: ${type};`), "}"];
}

export function resourcesDeclaration(entries: readonly ResourceEntry[], lenient: boolean): string {
    const services = entries.flatMap((entry) => {
        const module = serviceModuleOf(entry);
        return module === undefined ? [] : [[entry.name, module] as const];
    });
    return [
        ...interfaceOf(
            "Values",
            entries.map((entry) => [entry.name, valueTypeOf(entry)] as const),
        ),
        ...interfaceOf("Services", services),
        "declare namespace resources {",
        "    function get<N extends keyof Values>(name: N): Values[N];",
        `    function get(name: string): ${lenient ? "any" : UNMIRRORED_RESOURCE};`,
        "    function has(name: string): boolean;",
        "    function names(): string[];",
        "    function instantiate<N extends keyof Services>(name: N): Services[N];",
        ...(lenient ? ["    function instantiate(name: string): any;"] : []),
        "}",
        "export = resources;",
        "",
    ].join("\n");
}

function entryOf(
    name: string,
    definition: Readonly<Record<string, unknown>> | undefined,
    sources: ReadonlySet<string>,
): ResourceEntry | undefined {
    if (definition === undefined || definition.enabled === false) {
        return undefined;
    }
    switch (definition.kind) {
        case "CONFIG":
            return { name, kind: "CONFIG", value: definition.value ?? null };
        case "SECRET":
            return { name, kind: "SECRET" };
        case "SERVICE":
            return { name, kind: "SERVICE", hasSource: sources.has(name) };
        default:
            return undefined;
    }
}

export async function resourceEntriesIn(root: string): Promise<ResourceEntry[]> {
    const folder = join(root, RESOURCES_FOLDER);
    const sources = new Set(await namesIn(folder, SOURCE_SUFFIX));
    const entries: ResourceEntry[] = [];
    for (const name of await namesIn(folder, DEFINITION_SUFFIX)) {
        const entry = entryOf(name, await readDefinition(join(folder, `${name}${DEFINITION_SUFFIX}`)), sources);
        if (entry !== undefined) {
            entries.push(entry);
        }
    }
    return entries;
}

export async function writeResourceTypes(root: string): Promise<void> {
    const entries = await resourceEntriesIn(root);
    const folder = join(root, RESOURCES_TYPES_FOLDER);
    await mkdir(folder, { recursive: true });
    await writeIfChanged(join(folder, STRICT_DECLARATION), resourcesDeclaration(entries, false));
    await writeIfChanged(join(folder, LENIENT_DECLARATION), resourcesDeclaration(entries, true));
}
