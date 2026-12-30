export const CONDITION_OPERATORS = [
    "=",
    "!=",
    ">",
    ">=",
    "<",
    "<=",
    "in",
    "not in",
    "contains",
    "regex",
    "text",
] as const;

export type ConditionOperator = (typeof CONDITION_OPERATORS)[number];

export type SortOrder = "ASC" | "DESC";

export interface Condition {
    readonly field: string;
    readonly operator: ConditionOperator;
    readonly value: string;
}

export interface BrowseForm {
    readonly conditions: readonly Condition[];
    readonly match: "all" | "any";
    readonly sort: { readonly field: string; readonly order: SortOrder } | undefined;
    readonly pageSize: number;
}

export interface BrowseRequest extends BrowseForm {
    readonly kind: "browse";
    readonly skip: number;
}

export interface PipelineRequest {
    readonly kind: "pipeline";
    readonly text: string;
}

export interface RowAction {
    readonly kind: "open" | "edit" | "delete";
    readonly id: string;
}

export interface BulkRequest extends BrowseForm {
    readonly kind: "deleteMatching" | "updateMatching";
    readonly fields: string;
}

export interface FormAction extends BrowseForm {
    readonly kind: "newDocument" | "export";
}

export interface ExplainRequest extends BrowseForm {
    readonly kind: "explain";
    readonly pipeline: string | undefined;
}

export interface LiveRequest extends BrowseForm {
    readonly kind: "live";
    readonly on: boolean;
}

export type BrowserRequest =
    BrowseRequest | PipelineRequest | RowAction | BulkRequest | FormAction | ExplainRequest | LiveRequest;

export interface Table {
    readonly columns: readonly string[];
    readonly ids: readonly string[];
    readonly cells: readonly (readonly string[])[];
}

export interface PageReply {
    readonly kind: "page";
    readonly table: Table;
    readonly json: string;
    readonly skip: number;
    readonly pageSize: number;
    readonly hasMore: boolean;
    readonly matching: number;
    readonly durationMs: number;
    readonly notice: string | undefined;
}

export interface PipelineReply {
    readonly kind: "pipeline";
    readonly table: Table | undefined;
    readonly json: string;
    readonly durationMs: number;
}

export interface FailureReply {
    readonly kind: "failure";
    readonly message: string;
}

export interface DoneReply {
    readonly kind: "done";
}

export interface ExplainReply {
    readonly kind: "explain";
    readonly analysis: string;
    readonly durationMs: number;
}

export interface LiveReply {
    readonly kind: "live";
    readonly on: boolean;
    readonly notice: string | undefined;
}

export type BrowserReply = PageReply | PipelineReply | FailureReply | DoneReply | ExplainReply | LiveReply;

export const LIVE_UPDATE_ID = 0;

export interface BrowserState {
    readonly title: string;
    readonly form: BrowseForm;
}

export interface RequestEnvelope {
    readonly id: number;
    readonly request: BrowserRequest;
}

export interface ReplyEnvelope {
    readonly id: number;
    readonly reply: BrowserReply;
}
