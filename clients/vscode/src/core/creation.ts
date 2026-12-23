import { prettyJson, ResourceFileKind, type IndexSpec } from "./codecs.js";
import { FILES_FOLDER, ItemKind, type MirrorItem } from "./layout.js";

export type CreatableResourceKind = typeof ResourceFileKind.CONFIG | typeof ResourceFileKind.SERVICE;

const SERVICE_TEMPLATE = `export function start() {}

export function stop() {}

export function ping() {
    return "pong";
}
`;

const COLLECTION_NAME = /^[A-Za-z0-9_-]{3,64}$/;
const MAX_FILE_NAME = 255;
const PRINTABLE_ASCII = /^[\x20-\x7e]+$/;
const FORBIDDEN_IN_FILE_NAME = /[/\\:*?"<>|%#]/;
const WINDOWS_DEVICE = /^(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(\..*)?$/i;

export function resourceTemplates(name: string, kind: CreatableResourceKind): readonly [MirrorItem, string][] {
    const definition: MirrorItem = { kind: ItemKind.RESOURCE, name };
    if (kind === ResourceFileKind.CONFIG) {
        return [[definition, prettyJson({ name, kind, value: {} })]];
    }
    return [
        [definition, prettyJson({ name, kind })],
        [{ kind: ItemKind.SERVICE_SOURCE, name }, SERVICE_TEMPLATE],
    ];
}

export function collectionNameProblem(value: string, taken: Iterable<string>): string | undefined {
    if (!COLLECTION_NAME.test(value)) {
        return "3 to 64 letters, digits, _ and -";
    }
    const folded = value.toLowerCase();
    const clash = [...taken].find((name) => name.toLowerCase() === folded);
    return clash === undefined ? undefined : `${clash} already exists`;
}

export function fileNameProblem(value: string): string | undefined {
    if (value.length === 0 || value.length > MAX_FILE_NAME) {
        return `1 to ${String(MAX_FILE_NAME)} characters`;
    }
    if (!PRINTABLE_ASCII.test(value) || FORBIDDEN_IN_FILE_NAME.test(value)) {
        return 'printable ASCII without / \\ : * ? " < > | % #';
    }
    if (value === "." || value === ".." || value.endsWith(".") || value.startsWith(" ") || value.endsWith(" ")) {
        return "cannot start or end with a space, or end with a dot";
    }
    return WINDOWS_DEVICE.test(value) ? "a Windows device name is refused" : undefined;
}

export function filePathIn(folder: string, name: string): string {
    const trimmed = folder.replace(/^\/+|\/+$/g, "");
    return trimmed === "" ? `/${name}` : `/${trimmed}/${name}`;
}

export type NewIndexKind = "index" | "compound" | "unique" | "text";

const MAX_COMPOUND_FIELDS = 4;
const MAX_INDEX_NAME = 128;

export function indexFieldsOf(text: string): string[] {
    return text.split(",").map((field) => field.trim());
}

export function indexFieldsProblem(text: string, kind: NewIndexKind): string | undefined {
    const fields = indexFieldsOf(text);
    const most = kind === "compound" || kind === "unique" ? MAX_COMPOUND_FIELDS : 1;
    const least = kind === "compound" ? 2 : 1;
    if (fields.some((field) => field === "")) {
        return "a field name can't be blank";
    }
    if (fields.length < least || fields.length > most) {
        return least === most ? "exactly one field" : `${least} to ${most} fields, separated by commas`;
    }
    if (fields.includes("_id")) {
        return "_id is always indexed";
    }
    if (new Set(fields.map((field) => field.toLowerCase())).size < fields.length) {
        return "a field is named twice";
    }
    return fields.join(",").length > MAX_INDEX_NAME ? `at most ${MAX_INDEX_NAME} characters in all` : undefined;
}

export function indexKindOf(index: IndexSpec): string {
    if (index.text) {
        return "text index";
    }
    const compound = index.fieldName.includes(",") ? "compound " : "";
    return index.unique ? `unique ${compound}index` : `${compound}index`;
}

export function movedPaths(tracked: Iterable<string>, from: string, to: string): Set<string> {
    const source = `${FILES_FOLDER}${from}`;
    const destination = `${FILES_FOLDER}${to}`;
    const paths = new Set([source, destination]);
    for (const path of tracked) {
        if (path.startsWith(`${source}/`)) {
            paths.add(path);
            paths.add(destination + path.slice(source.length));
        }
    }
    return paths;
}

export function movePathProblem(path: string): string | undefined {
    if (!path.startsWith("/") || path === "/") {
        return "a path from the project's root, such as /docs/readme.md";
    }
    const segments = path.slice(1).split("/");
    for (const segment of segments) {
        const problem = fileNameProblem(segment);
        if (problem !== undefined) {
            return `${segment === "" ? "an empty name" : segment}: ${problem}`;
        }
    }
    return undefined;
}
