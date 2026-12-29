export type OperationScope = "PROJECT" | "COLLECTION" | "OPTIONAL_COLLECTION" | "NONE";

export interface OperationDetails {
    readonly name: string;
    readonly scope: OperationScope;
    readonly adminOnly: boolean;
    readonly allowedInTransaction: boolean;
    readonly read: boolean;
}

const CATALOGUE = [
    ["BULK_SAVE", "COLLECTION", false, true, false],
    ["SAVE", "COLLECTION", false, true, false],
    ["FIND_BY_ID", "COLLECTION", false, true, true],
    ["AGGREGATE", "COLLECTION", false, true, true],
    ["DELETE", "COLLECTION", false, true, false],
    ["CREATE_PROJECT", "PROJECT", false, false, false],
    ["DROP_PROJECT", "PROJECT", false, false, false],
    ["LIST_PROJECTS", "NONE", false, false, true],
    ["CREATE_COLLECTION", "COLLECTION", false, false, false],
    ["DROP_COLLECTION", "COLLECTION", false, false, false],
    ["LIST_COLLECTIONS", "PROJECT", false, false, true],
    ["CREATE_INDEX", "COLLECTION", false, false, false],
    ["DROP_INDEX", "COLLECTION", false, false, false],
    ["REINDEX", "COLLECTION", false, false, false],
    ["SAVE_SCHEMA", "COLLECTION", false, false, false],
    ["DELETE_SCHEMA", "COLLECTION", false, false, false],
    ["GET_SCHEMA", "COLLECTION", false, false, true],
    ["CLOSE_CONNECTION", "NONE", false, true, false],
    ["SERVER_INFO", "NONE", false, true, true],
    ["AUTHENTICATE", "NONE", false, false, false],
    ["CREATE_USER", "NONE", true, false, false],
    ["DELETE_USER", "NONE", true, false, false],
    ["CHANGE_PERMISSIONS", "NONE", true, false, false],
    ["SET_PROJECT_OWNERS", "PROJECT", true, false, false],
    ["SET_PROJECT_QUOTAS", "PROJECT", false, false, false],
    ["LIST_USERS", "NONE", true, false, true],
    ["SET_PASSWORD", "NONE", false, false, false],
    ["GET_PROJECT_STATS", "PROJECT", false, false, true],
    ["LISTEN", "COLLECTION", false, false, false],
    ["STOP_LISTEN", "NONE", false, false, false],
    ["START_TRANSACTION", "NONE", false, true, false],
    ["COMMIT_TRANSACTION", "NONE", false, true, false],
    ["ROLLBACK_TRANSACTION", "NONE", false, true, false],
    ["RESOLVE_TRANSACTION", "NONE", true, false, false],
    ["LIST_TRANSACTIONS", "NONE", true, false, true],
    ["RUN_SCRIPT", "PROJECT", false, false, false],
    ["SAVE_PROCEDURE", "PROJECT", false, false, false],
    ["DELETE_PROCEDURE", "PROJECT", false, false, false],
    ["LIST_PROCEDURES", "PROJECT", false, false, true],
    ["CALL_PROCEDURE", "PROJECT", false, false, false],
    ["SAVE_TRIGGER", "COLLECTION", false, false, false],
    ["DELETE_TRIGGER", "COLLECTION", false, false, false],
    ["LIST_TRIGGERS", "OPTIONAL_COLLECTION", false, false, true],
    ["SAVE_SCHEDULE", "PROJECT", false, false, false],
    ["DELETE_SCHEDULE", "PROJECT", false, false, false],
    ["LIST_SCHEDULES", "PROJECT", false, false, true],
    ["SAVE_ENTRYPOINT", "PROJECT", false, false, false],
    ["DELETE_ENTRYPOINT", "PROJECT", false, false, false],
    ["LIST_ENTRYPOINTS", "PROJECT", false, false, true],
    ["SAVE_MIDDLEWARE", "PROJECT", false, false, false],
    ["DELETE_MIDDLEWARE", "PROJECT", false, false, false],
    ["LIST_MIDDLEWARES", "PROJECT", false, false, true],
    ["SAVE_STATIC_MOUNT", "PROJECT", false, false, false],
    ["DELETE_STATIC_MOUNT", "PROJECT", false, false, false],
    ["LIST_STATIC_MOUNTS", "PROJECT", false, false, true],
    ["SAVE_SHARED_MODULE", "NONE", true, false, false],
    ["DELETE_SHARED_MODULE", "NONE", true, false, false],
    ["LIST_SHARED_MODULES", "NONE", false, false, true],
    ["SAVE_RESOURCE", "PROJECT", false, false, false],
    ["DELETE_RESOURCE", "PROJECT", false, false, false],
    ["LIST_RESOURCES", "PROJECT", false, false, true],
    ["WRITE_FILE", "PROJECT", false, false, false],
    ["READ_FILE", "PROJECT", false, true, true],
    ["STAT_FILE", "PROJECT", false, true, true],
    ["LIST_FILES", "PROJECT", false, true, true],
    ["DELETE_FILE", "PROJECT", false, false, false],
    ["MOVE_FILE", "PROJECT", false, false, false],
    ["MAKE_DIRECTORY", "PROJECT", false, false, false],
    ["LIST_SCRIPT_RUNS", "NONE", true, false, true],
    ["CANCEL_SCRIPT_RUN", "NONE", true, false, false],
    ["CLOSE_LIVE_STREAMS", "PROJECT", false, false, false],
    ["DEBUG_ATTACH", "PROJECT", false, false, false],
    ["DEBUG_CONFIGURE", "NONE", false, false, false],
    ["DEBUG_SET_BREAKPOINTS", "NONE", false, false, false],
    ["DEBUG_CONTROL", "NONE", false, false, false],
    ["DEBUG_STACK_TRACE", "NONE", false, false, false],
    ["DEBUG_SCOPES", "NONE", false, false, false],
    ["DEBUG_VARIABLES", "NONE", false, false, false],
    ["DEBUG_EVALUATE", "NONE", false, false, false],
    ["DEBUG_SOURCE", "NONE", false, false, false],
    ["DEBUG_DETACH", "NONE", false, false, false],
    ["TEST_TRIGGER", "COLLECTION", false, false, false],
    ["LIST_TRIGGER_RUNS", "NONE", true, false, true],
    ["RESOLVE_TRIGGER_RUN", "NONE", true, false, false],
] as const;

type CatalogueEntry = (typeof CATALOGUE)[number];

export type Operation = CatalogueEntry[0];

export const Operation = Object.freeze(Object.fromEntries(CATALOGUE.map(([name]) => [name, name]))) as {
    readonly [Entry in CatalogueEntry as Entry[0]]: Entry[0];
};

export const OPERATIONS: readonly OperationDetails[] = Object.freeze(
    CATALOGUE.map(([name, scope, adminOnly, allowedInTransaction, read]) =>
        Object.freeze({ name, scope, adminOnly, allowedInTransaction, read }),
    ),
);

const BY_NAME = new Map(OPERATIONS.map((details) => [details.name, details]));

export function operationDetails(operation: Operation): OperationDetails {
    const details = BY_NAME.get(operation);
    if (details === undefined) {
        throw new TypeError(`unknown operation ${operation}`);
    }
    return details;
}
