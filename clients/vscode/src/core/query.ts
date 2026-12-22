import type { Document } from "mpp-client";
import { fromPlain } from "./codecs.js";

export const QUERY_SCRIPT = `import db from "db";
import args from "args";
return db.aggregate(db.name, args.collection, args.pipeline);
`;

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

export interface QueryArguments extends Document {
    readonly collection: string;
}

function parsedText(text: string, refusal: new (problem: string) => Error): unknown {
    try {
        return JSON.parse(text);
    } catch (failure) {
        throw new refusal(`the text is not JSON (${(failure as Error).message})`);
    }
}

export function pipelineArguments(collection: string, text: string): QueryArguments {
    const pipeline = parsedText(text, PipelineTextError);
    if (!Array.isArray(pipeline)) {
        throw new PipelineTextError("the text is not an array");
    }
    return { collection, pipeline: fromPlain(pipeline) };
}

export function queryArguments(text: string): QueryArguments {
    const parsed = parsedText(text, QueryFileError);
    if (typeof parsed !== "object" || parsed === null || Array.isArray(parsed)) {
        throw new QueryFileError("the text is not a JSON object");
    }
    const { collection, pipeline } = parsed as Record<string, unknown>;
    if (typeof collection !== "string" || collection === "") {
        throw new QueryFileError('"collection" is missing');
    }
    if (pipeline !== undefined && !Array.isArray(pipeline)) {
        throw new QueryFileError('"pipeline" must be an array');
    }
    return { collection, pipeline: fromPlain(pipeline ?? []) };
}
