import type { Document } from "../document.js";

export const DataPermission = { READ: "READ", READ_WRITE: "READ_WRITE" } as const;
export type DataPermission = (typeof DataPermission)[keyof typeof DataPermission];

export const GlobalPermission = { CREATE_PROJECT: "CREATE_PROJECT", DROP_PROJECT: "DROP_PROJECT" } as const;
export type GlobalPermission = (typeof GlobalPermission)[keyof typeof GlobalPermission];

export const ScriptPermission = { NONE: "NONE", RUN: "RUN", MANAGE: "MANAGE" } as const;
export type ScriptPermission = (typeof ScriptPermission)[keyof typeof ScriptPermission];

export const TransactionDecision = { COMMIT: "COMMIT", ABORT: "ABORT" } as const;
export type TransactionDecision = (typeof TransactionDecision)[keyof typeof TransactionDecision];

export const TriggerRunStatus = { PENDING: "PENDING", DEAD_LETTERED: "DEAD_LETTERED" } as const;
export type TriggerRunStatus = (typeof TriggerRunStatus)[keyof typeof TriggerRunStatus];

export const TriggerRunDecision = { REPLAY: "REPLAY", DISCARD: "DISCARD" } as const;
export type TriggerRunDecision = (typeof TriggerRunDecision)[keyof typeof TriggerRunDecision];

export interface Permissions {
    readonly admin?: boolean;
    readonly globalPermissions?: readonly GlobalPermission[];
    readonly projectPermissions?: Readonly<Record<string, DataPermission>>;
    readonly collectionPermissions?: Readonly<Record<string, DataPermission>>;
    readonly scriptPermissions?: Readonly<Record<string, ScriptPermission>>;
}

export function collectionKey(project: string, collection: string): string {
    return `${project}|${collection}`;
}

export interface UserInfo {
    readonly username: string;
    readonly admin: boolean;
    readonly globalPermissions: readonly string[];
    readonly projectPermissions: Document;
    readonly collectionPermissions: Document;
    readonly scriptPermissions: Document;
    readonly ownedProjects: readonly string[];
    readonly raw: Document;
}

export interface TransactionInfo {
    readonly transactionId: string;
    readonly coordinator: string | undefined;
    readonly coordinatorReachable: boolean;
    readonly participants: readonly string[];
    readonly ageMs: number;
    readonly raw: Document;
}

export interface ScriptRun {
    readonly runId: string;
    readonly nodeId: string | undefined;
    readonly kind: string;
    readonly project: string | undefined;
    readonly name: string | undefined;
    readonly username: string | undefined;
    readonly ageMs: number;
    readonly raw: Document;
}

export interface TriggerRun {
    readonly triggerRunId: string;
    readonly status: string;
    readonly project: string | undefined;
    readonly collection: string | undefined;
    readonly triggerName: string | undefined;
    readonly procedureName: string | undefined;
    readonly event: string | undefined;
    readonly attempts: number;
    readonly lastError: string | undefined;
    readonly raw: Document;
}

export interface ServerInfo {
    readonly state: string | undefined;
    readonly version: string | undefined;
    readonly raw: Document;
}
