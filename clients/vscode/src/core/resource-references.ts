import { isIdentifier } from "./layout.js";

export type ResourceFunction = "get" | "instantiate";

export interface ResourceReference {
    readonly name: string;
    readonly call: ResourceFunction;
    readonly start: number;
    readonly end: number;
}

interface Bindings {
    readonly namespaces: readonly string[];
    readonly functions: ReadonlyMap<string, ResourceFunction>;
}

const IMPORT_FROM_RESOURCES = /import\s+([^;'"]+?)\s+from\s*(["'])resources\2/g;
const NAMESPACE_IMPORT = /^\*\s*as\s+([A-Za-z_$][\w$]*)$/;
const DEFAULT_IMPORT = /^[A-Za-z_$][\w$]*$/;
const NAMED_IMPORTS = /\{([^}]*)}/;
const NAMED_IMPORT = /^(get|instantiate)(?:\s+as\s+([A-Za-z_$][\w$]*))?$/;
const QUOTED_NAME = String.raw`\(\s*(?<quote>["'\x60])(?<name>[^"'\x60\\\r\n]*)\k<quote>\s*[,)]`;

function escaped(identifier: string): string {
    return identifier.replaceAll("$", "\\$");
}

function bindingsOf(clause: string, namespaces: string[], functions: Map<string, ResourceFunction>): void {
    const named = NAMED_IMPORTS.exec(clause);
    for (const part of named?.[1]?.split(",") ?? []) {
        const match = NAMED_IMPORT.exec(part.trim());
        if (match?.[1] !== undefined) {
            functions.set(match[2] ?? match[1], match[1] as ResourceFunction);
        }
    }
    for (const part of clause.replace(NAMED_IMPORTS, "").split(",")) {
        const trimmed = part.trim();
        const namespace = NAMESPACE_IMPORT.exec(trimmed)?.[1] ?? (DEFAULT_IMPORT.test(trimmed) ? trimmed : undefined);
        if (namespace !== undefined) {
            namespaces.push(namespace);
        }
    }
}

function bindingsIn(text: string): Bindings {
    const namespaces: string[] = [];
    const functions = new Map<string, ResourceFunction>();
    for (const match of text.matchAll(IMPORT_FROM_RESOURCES)) {
        bindingsOf(match[1] ?? "", namespaces, functions);
    }
    return { namespaces, functions };
}

function referencesOf(text: string, pattern: RegExp, call: (match: RegExpExecArray) => ResourceFunction) {
    return [...text.matchAll(pattern)].flatMap((match): ResourceReference[] => {
        const name = match.groups?.name ?? "";
        const end = match.index + match[0].lastIndexOf(name) + name.length;
        return isIdentifier(name) ? [{ name, call: call(match), start: end - name.length, end }] : [];
    });
}

export function resourceReferences(text: string): ResourceReference[] {
    const { namespaces, functions } = bindingsIn(text);
    const found = namespaces.flatMap((namespace) =>
        referencesOf(
            text,
            new RegExp(String.raw`(?<![\w$.])${escaped(namespace)}\s*\.\s*(get|instantiate)\s*${QUOTED_NAME}`, "g"),
            (match) => match[1] as ResourceFunction,
        ),
    );
    for (const [local, call] of functions) {
        found.push(
            ...referencesOf(
                text,
                new RegExp(String.raw`(?<![\w$.])${escaped(local)}\s*${QUOTED_NAME}`, "g"),
                () => call,
            ),
        );
    }
    return found.sort((left, right) => left.start - right.start);
}
