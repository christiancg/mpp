import { and, field, or, Order, type Document, type Filter, type Query, type Value } from "mpp-client";
import {
    CONDITION_OPERATORS,
    type BrowseForm,
    type BrowserRequest,
    type Condition,
    type ConditionOperator,
    type PageReply,
    type PipelineReply,
    type Table,
} from "./browser-messages.js";
import { fromPlain, prettyJson, toPlain } from "./codecs.js";

export const MAX_COLUMNS = 40;
export const MAX_CELL = 200;
export const MAX_PAGE_SIZE = 1000;

export class BrowseInputError extends Error {
    constructor(message: string) {
        super(message);
        this.name = "BrowseInputError";
    }
}

function parsedOrText(text: string): unknown {
    try {
        return JSON.parse(text);
    } catch {
        return text;
    }
}

export function valueOf(text: string): Value {
    return fromPlain(parsedOrText(text));
}

function listOf(text: string): Value[] {
    const parsed = valueOf(text);
    if (Array.isArray(parsed)) {
        return parsed;
    }
    return text
        .split(",")
        .map((part) => part.trim())
        .filter((part) => part !== "")
        .map(valueOf);
}

function nonEmpty(text: string, problem: string): string {
    if (text === "") {
        throw new BrowseInputError(problem);
    }
    return text;
}

function patternOf(text: string, where: string): string {
    nonEmpty(text, `${where}: regex needs a pattern`);
    try {
        new RegExp(text, "u");
    } catch (failure) {
        throw new BrowseInputError(`${where}: ${(failure as Error).message}`);
    }
    return text;
}

function conditionFilter(condition: Condition, where: string): Filter {
    const name = field(nonEmpty(condition.field.trim(), `${where}: the field is empty`));
    const text = condition.value.trim();
    switch (condition.operator) {
        case "=":
            return name.eq(valueOf(text));
        case "!=":
            return name.ne(valueOf(text));
        case ">":
            return name.gt(valueOf(text));
        case ">=":
            return name.gte(valueOf(text));
        case "<":
            return name.lt(valueOf(text));
        case "<=":
            return name.lte(valueOf(text));
        case "in":
        case "not in": {
            const values = listOf(text);
            if (values.length === 0) {
                throw new BrowseInputError(`${where}: ${condition.operator} needs comma-separated values`);
            }
            return condition.operator === "in" ? name.in(...values) : name.notIn(...values);
        }
        case "contains":
            return name.contains(valueOf(text));
        case "regex":
            return name.regex(patternOf(text, where));
        case "text":
            return name.text(nonEmpty(text, `${where}: text needs words to search for`));
    }
}

function isBlank(condition: Condition): boolean {
    return condition.field.trim() === "" && condition.value.trim() === "";
}

export function filterOf(form: BrowseForm): Filter | undefined {
    const filters = form.conditions.flatMap((condition, index) =>
        isBlank(condition) ? [] : [conditionFilter(condition, `condition ${index + 1} (${condition.field})`)],
    );
    const [first] = filters;
    if (first === undefined) {
        return undefined;
    }
    if (filters.length === 1) {
        return first;
    }
    return form.match === "all" ? and(...filters) : or(...filters);
}

export function requiredFilterOf(form: BrowseForm, action: string): Filter {
    const filter = filterOf(form);
    if (filter === undefined) {
        throw new BrowseInputError(`${action} needs at least one condition`);
    }
    return filter;
}

export function checkedPageSize(pageSize: number): number {
    if (!Number.isSafeInteger(pageSize) || pageSize < 1 || pageSize > MAX_PAGE_SIZE) {
        throw new BrowseInputError(`the page size is a whole number from 1 to ${MAX_PAGE_SIZE}`);
    }
    return pageSize;
}

export function filtered<R>(base: Query<R>, form: BrowseForm): Query<R> {
    const filter = filterOf(form);
    return filter === undefined ? base : base.filter(filter);
}

export function queryOf<R>(base: Query<R>, form: BrowseForm, skip: number): Query<R> {
    const pageSize = checkedPageSize(form.pageSize);
    let query = filtered(base, form);
    const sortField = form.sort?.field.trim() ?? "";
    if (form.sort !== undefined && sortField !== "") {
        query = query.sort(sortField, form.sort.order === "DESC" ? Order.DESC : Order.ASC);
    }
    if (skip > 0) {
        query = query.skip(skip);
    }
    return query.limit(pageSize + 1);
}

export function pageOf<T>(rows: readonly T[], pageSize: number): { rows: T[]; hasMore: boolean } {
    return { rows: rows.slice(0, pageSize), hasMore: rows.length > pageSize };
}

export function columnsOf(rows: readonly Document[]): string[] {
    const seen = new Set<string>();
    for (const row of rows) {
        Object.keys(row).forEach((key) => seen.add(key));
    }
    const rest = [...seen].filter((key) => key !== "_id");
    return (seen.has("_id") ? ["_id", ...rest] : rest).slice(0, MAX_COLUMNS);
}

export function cellText(value: unknown): string {
    if (value === undefined) {
        return "";
    }
    const plain = toPlain(value);
    const text = typeof plain === "string" ? plain : JSON.stringify(plain);
    return text.length > MAX_CELL ? `${text.slice(0, MAX_CELL - 1)}…` : text;
}

export function idOf(row: Document): string {
    return typeof row._id === "string" ? row._id : JSON.stringify(toPlain(row._id ?? null));
}

export function tableOf(rows: readonly Document[]): Table {
    const columns = columnsOf(rows);
    return {
        columns,
        ids: rows.map(idOf),
        cells: rows.map((row) => columns.map((column) => cellText(row[column]))),
    };
}

export interface PageFacts {
    readonly skip: number;
    readonly pageSize: number;
    readonly matching: number;
    readonly durationMs: number;
    readonly notice?: string;
}

export function pageReplyOf(fetched: readonly Document[], facts: PageFacts): PageReply {
    const page = pageOf(fetched, facts.pageSize);
    return {
        kind: "page",
        table: tableOf(page.rows),
        json: prettyJson(page.rows),
        skip: facts.skip,
        pageSize: facts.pageSize,
        hasMore: page.hasMore,
        matching: facts.matching,
        durationMs: facts.durationMs,
        notice: facts.notice,
    };
}

function isDocument(value: unknown): value is Document {
    return typeof value === "object" && value !== null && !Array.isArray(value);
}

export function pipelineReplyOf(value: unknown, durationMs: number): PipelineReply {
    const rows = Array.isArray(value) && value.every(isDocument) ? value : undefined;
    return {
        kind: "pipeline",
        table: rows === undefined ? undefined : tableOf(rows),
        json: prettyJson(value),
        durationMs,
    };
}

export function fieldsOf(text: string): Record<string, Value> {
    let parsed: unknown;
    try {
        parsed = JSON.parse(text);
    } catch (failure) {
        throw new BrowseInputError(`the fields are not JSON (${(failure as Error).message})`);
    }
    if (!isDocument(parsed) || Object.keys(parsed).length === 0) {
        throw new BrowseInputError('the fields to set are a JSON object, such as {"status": "shipped"}');
    }
    if ("_id" in parsed) {
        throw new BrowseInputError("the fields to set can't include _id");
    }
    return fromPlain(parsed) as Record<string, Value>;
}

function textField(source: Record<string, unknown>, key: string): string {
    const value = source[key];
    if (typeof value !== "string") {
        throw new BrowseInputError(`the message has no ${key}`);
    }
    return value;
}

function numberField(source: Record<string, unknown>, key: string): number {
    const value = source[key];
    if (typeof value !== "number") {
        throw new BrowseInputError(`the message has no ${key}`);
    }
    return value;
}

function conditionOf(value: unknown): Condition {
    if (!isDocument(value)) {
        throw new BrowseInputError("a condition is an object");
    }
    const operator = textField(value, "operator");
    if (!(CONDITION_OPERATORS as readonly string[]).includes(operator)) {
        throw new BrowseInputError(`unknown operator ${operator}`);
    }
    return {
        field: textField(value, "field"),
        operator: operator as ConditionOperator,
        value: textField(value, "value"),
    };
}

export function formOf(value: Record<string, unknown>): BrowseForm {
    const conditions = value.conditions;
    if (!Array.isArray(conditions)) {
        throw new BrowseInputError("the message has no conditions");
    }
    const sort = value.sort;
    const match = value.match === "any" ? "any" : "all";
    return {
        conditions: conditions.map(conditionOf),
        match,
        sort: isDocument(sort)
            ? { field: textField(sort, "field"), order: sort.order === "DESC" ? "DESC" : "ASC" }
            : undefined,
        pageSize: numberField(value, "pageSize"),
    };
}

export function browserRequestOf(value: unknown): BrowserRequest {
    if (!isDocument(value)) {
        throw new BrowseInputError("a request is an object");
    }
    const kind = value.kind;
    switch (kind) {
        case "browse":
            return { kind, ...formOf(value), skip: Math.max(0, numberField(value, "skip")) };
        case "pipeline":
            return { kind, text: textField(value, "text") };
        case "open":
        case "edit":
        case "delete":
            return { kind, id: textField(value, "id") };
        case "deleteMatching":
        case "updateMatching":
            return { kind, ...formOf(value), fields: typeof value.fields === "string" ? value.fields : "" };
        case "newDocument":
        case "export":
            return { kind, ...formOf(value) };
        case "explain":
            return {
                kind,
                ...formOf(value),
                pipeline: typeof value.pipeline === "string" ? value.pipeline : undefined,
            };
        case "live":
            return { kind, ...formOf(value), on: value.on === true };
        default:
            throw new BrowseInputError(`unknown request ${typeof kind === "string" ? kind : typeof kind}`);
    }
}
