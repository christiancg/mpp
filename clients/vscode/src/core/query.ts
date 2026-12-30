import type { Document } from "mpp-client";
import { fromPlain } from "./codecs.js";

export class QueryFileError extends Error {
    constructor(problem: string) {
        super(`a query is {"collection": "<name>", "pipeline": [<AGGREGATE steps>]}: ${problem}`);
        this.name = "QueryFileError";
    }
}

export class PipelineTextError extends Error {
    constructor(problem: string) {
        super(`a pipeline is a JSON array of AGGREGATE steps: ${problem}`);
        this.name = "PipelineTextError";
    }
}

const QUERY_KEYS: readonly string[] = ["collection", "pipeline"];

export interface QueryFile {
    readonly collection: string;
    readonly pipeline: Document[];
}

function parsedText(text: string, refusal: new (problem: string) => Error): unknown {
    try {
        return JSON.parse(text);
    } catch (failure) {
        throw new refusal(`the text is not JSON (${(failure as Error).message})`);
    }
}

function stepsOf(value: readonly unknown[], refusal: new (problem: string) => Error): Document[] {
    return value.map((step, index) => {
        if (typeof step !== "object" || step === null || Array.isArray(step)) {
            throw new refusal(`step ${index + 1} is not a JSON object`);
        }
        if (typeof (step as Record<string, unknown>).type !== "string") {
            throw new refusal(`step ${index + 1} has no "type"`);
        }
        return fromPlain(step) as Document;
    });
}

export function pipelineSteps(text: string): Document[] {
    const pipeline = parsedText(text, PipelineTextError);
    if (!Array.isArray(pipeline)) {
        throw new PipelineTextError("the text is not an array");
    }
    return stepsOf(pipeline, PipelineTextError);
}

export function queryFile(text: string): QueryFile {
    const parsed = parsedText(text, QueryFileError);
    if (typeof parsed !== "object" || parsed === null || Array.isArray(parsed)) {
        throw new QueryFileError("the text is not a JSON object");
    }
    const unknown = Object.keys(parsed).filter((key) => !QUERY_KEYS.includes(key));
    if (unknown.length > 0) {
        throw new QueryFileError(`unknown ${unknown.map((key) => `"${key}"`).join(", ")}`);
    }
    const { collection, pipeline } = parsed as Record<string, unknown>;
    if (typeof collection !== "string" || collection === "") {
        throw new QueryFileError('"collection" is missing');
    }
    if (pipeline !== undefined && !Array.isArray(pipeline)) {
        throw new QueryFileError('"pipeline" must be an array');
    }
    return { collection, pipeline: stepsOf(pipeline ?? [], QueryFileError) };
}
