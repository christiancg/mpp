import { prettyJson, ResourceFileKind } from "./codecs.js";
import { ItemKind, type MirrorItem } from "./layout.js";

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
