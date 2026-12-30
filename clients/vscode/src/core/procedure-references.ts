import { ItemKind, isIdentifier } from "./layout.js";

export interface ProcedureReference {
    readonly name: string;
    readonly start: number;
    readonly end: number;
}

export const REFERENCES_A_PROCEDURE: ReadonlySet<ItemKind> = new Set([
    ItemKind.TRIGGER,
    ItemKind.SCHEDULE,
    ItemKind.ENTRYPOINT,
    ItemKind.MIDDLEWARE,
]);

const PROCEDURE_NAME_FIELD = /"procedureName"\s*:\s*"([^"\\\r\n]*)"/g;

export function procedureReferences(text: string): ProcedureReference[] {
    return [...text.matchAll(PROCEDURE_NAME_FIELD)].flatMap((match) => {
        const name = match[1] ?? "";
        const end = match.index + match[0].length - 1;
        return isIdentifier(name) ? [{ name, start: end - name.length, end }] : [];
    });
}

export function referenceAt(text: string, offset: number): ProcedureReference | undefined {
    return procedureReferences(text).find((reference) => reference.start <= offset && offset <= reference.end);
}

export function procedureNameOf(definition: Readonly<Record<string, unknown>> | undefined): string | undefined {
    const name = definition?.procedureName;
    return typeof name === "string" && isIdentifier(name) ? name : undefined;
}
