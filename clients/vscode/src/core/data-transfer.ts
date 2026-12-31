import type { Document } from "mpp-client";
import { fromPlain, prettyJson, toPlain } from "./codecs.js";
import { identifierProblem } from "./layout.js";

export const IMPORT_BATCH = 500;
export const EXPORT_PAGE = 1000;

export type ExportFormat = "json" | "jsonl";

const JSON_LINES_EXTENSIONS = [".jsonl", ".ndjson"];

export class ImportFileError extends Error {
    constructor(problem: string) {
        super(problem);
        this.name = "ImportFileError";
    }
}

function isPlainObject(value: unknown): value is Record<string, unknown> {
    return typeof value === "object" && value !== null && !Array.isArray(value);
}

function documentAt(value: unknown, where: string): Document {
    if (!isPlainObject(value)) {
        throw new ImportFileError(`${where} is not a JSON object`);
    }
    const id = value._id;
    const problem = id === undefined ? undefined : identifierProblem(typeof id === "string" ? id : "");
    if (problem !== undefined) {
        throw new ImportFileError(`${where} has an _id that is not ${problem}`);
    }
    return fromPlain(value) as Document;
}

function parsed(text: string, where: string): unknown {
    try {
        return JSON.parse(text);
    } catch (failure) {
        throw new ImportFileError(`${where} is not JSON (${(failure as Error).message})`);
    }
}

export function formatOf(fileName: string): ExportFormat {
    const lower = fileName.toLowerCase();
    return JSON_LINES_EXTENSIONS.some((extension) => lower.endsWith(extension)) ? "jsonl" : "json";
}

export function documentsIn(text: string, fileName: string): Document[] {
    const trimmed = text.trimStart();
    if (formatOf(fileName) === "json" && trimmed.startsWith("[")) {
        const array = parsed(text, "the file");
        if (!Array.isArray(array)) {
            throw new ImportFileError("the file is not a JSON array");
        }
        return array.map((value, index) => documentAt(value, `element ${index + 1}`));
    }
    return text.split(/\r?\n/).flatMap((line, index) => {
        const where = `line ${index + 1}`;
        return line.trim() === "" ? [] : [documentAt(parsed(line, where), where)];
    });
}

export function batchesOf<T>(items: readonly T[], size: number): T[][] {
    const batches: T[][] = [];
    for (let start = 0; start < items.length; start += size) {
        batches.push(items.slice(start, start + size));
    }
    return batches;
}

export function exportLines(documents: readonly Document[], format: ExportFormat, first: boolean): string {
    if (format === "jsonl") {
        return documents.map((document) => `${JSON.stringify(toPlain(document))}\n`).join("");
    }
    return documents
        .map((document, index) => {
            const separator = first && index === 0 ? "" : ",\n";
            return separator + prettyJson(document).trimEnd().replaceAll("\n", "\n    ").replace(/^/, "    ");
        })
        .join("");
}

export function exportStart(format: ExportFormat): string {
    return format === "json" ? "[\n" : "";
}

export function exportEnd(format: ExportFormat, empty: boolean): string {
    if (format === "jsonl") {
        return "";
    }
    return empty ? "]\n" : "\n]\n";
}
