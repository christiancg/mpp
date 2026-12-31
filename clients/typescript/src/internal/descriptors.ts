import type { ScriptRun, ServerInfo, TransactionInfo, TriggerRun, UserInfo } from "../admin/types.js";
import type { Document } from "../document.js";
import type { StaticMountInfo } from "../files/types.js";
import type { EffectiveProjectQuotas, QuotaLimit } from "../quotas.js";
import type { ResourceInfo, ResourceInfoFields, ServiceInstanceInfo, ServiceOptions } from "../resources/types.js";
import type { ScriptResult } from "../results.js";
import type {
    EntrypointInfo,
    EntrypointMethod,
    MiddlewareInfo,
    MiddlewareMatch,
    MiddlewareCriteria,
    MiddlewareTarget,
    ProcedureInfo,
    ScheduleInfo,
    TriggerInfo,
} from "../scripting/definitions.js";
import type { SharedModuleInfo } from "../shared/types.js";
import { booleanOf, strings, textOf } from "./response-decoder.js";
import { decodeValue, type JsonObject } from "./values-codec.js";

function optionalText(row: Document, field: string): string | undefined {
    const value = row[field];
    return typeof value === "string" ? value : undefined;
}

function text(row: Document, field: string): string {
    return optionalText(row, field) ?? "";
}

function optionalWhole(row: Document, field: string): number | undefined {
    const value = row[field];
    return typeof value === "number" ? value : undefined;
}

function whole(row: Document, field: string): number {
    return optionalWhole(row, field) ?? 0;
}

function flag(row: Document, field: string, fallback: boolean): boolean {
    const value = row[field];
    return typeof value === "boolean" ? value : fallback;
}

function list(row: Document, field: string): string[] {
    const value = row[field];
    return Array.isArray(value) ? value.map(String) : [];
}

function objectOf(value: unknown): Document | undefined {
    return typeof value === "object" && value !== null && !Array.isArray(value) && value.constructor === Object
        ? (value as Document)
        : undefined;
}

function grants(row: Document, field: string): Document {
    return objectOf(row[field]) ?? {};
}

function middlewareCriteria(row: Document): MiddlewareCriteria {
    return {
        ...(Array.isArray(row.methods) ? { methods: list(row, "methods") as EntrypointMethod[] } : {}),
        ...(typeof row.pathPrefix === "string" ? { pathPrefix: row.pathPrefix } : {}),
        ...(Array.isArray(row.entrypoints) ? { entrypoints: list(row, "entrypoints") } : {}),
        ...(Array.isArray(row.targets) ? { targets: list(row, "targets") as MiddlewareTarget[] } : {}),
    };
}

function excludedCriteria(item: unknown): MiddlewareCriteria[] {
    const rule = objectOf(item);
    return rule === undefined ? [] : [middlewareCriteria(rule)];
}

function middlewareMatch(row: Document): MiddlewareMatch | undefined {
    const match = objectOf(row.match);
    if (match === undefined) {
        return undefined;
    }
    const exclude = match.exclude;
    return {
        ...middlewareCriteria(match),
        ...(Array.isArray(exclude) ? { exclude: exclude.flatMap(excludedCriteria) } : {}),
    };
}

export function procedure(row: Document): ProcedureInfo {
    return {
        name: text(row, "name"),
        version: whole(row, "version"),
        enabled: flag(row, "enabled", true),
        description: optionalText(row, "description"),
        source: optionalText(row, "source"),
        raw: row,
    };
}

export function trigger(row: Document): TriggerInfo {
    return {
        name: text(row, "name"),
        collection: optionalText(row, "collection"),
        events: list(row, "events"),
        procedureName: text(row, "procedureName"),
        timing: optionalText(row, "timing") ?? "AFTER",
        mode: optionalText(row, "mode") ?? "DOCUMENT",
        timeoutMs: whole(row, "timeoutMs"),
        enabled: flag(row, "enabled", true),
        version: whole(row, "version"),
        definer: optionalText(row, "definer"),
        raw: row,
    };
}

export function schedule(row: Document): ScheduleInfo {
    return {
        name: text(row, "name"),
        procedureName: text(row, "procedureName"),
        cron: optionalText(row, "cron"),
        intervalMs: optionalWhole(row, "intervalMs"),
        enabled: flag(row, "enabled", true),
        version: whole(row, "version"),
        definer: optionalText(row, "definer"),
        nextRunAt: optionalWhole(row, "nextRunAt"),
        raw: row,
    };
}

export function entrypoint(row: Document): EntrypointInfo {
    return {
        name: text(row, "name"),
        method: text(row, "method"),
        path: text(row, "path"),
        url: text(row, "url"),
        procedureName: text(row, "procedureName"),
        timeoutMs: whole(row, "timeoutMs"),
        enabled: flag(row, "enabled", true),
        live: flag(row, "live", false),
        version: whole(row, "version"),
        definer: optionalText(row, "definer"),
        description: optionalText(row, "description"),
        disabledReason: optionalText(row, "disabledReason"),
        raw: row,
    };
}

export function middleware(row: Document): MiddlewareInfo {
    return {
        name: text(row, "name"),
        phase: text(row, "phase"),
        order: whole(row, "order"),
        match: middlewareMatch(row),
        procedureName: text(row, "procedureName"),
        timeoutMs: whole(row, "timeoutMs"),
        enabled: flag(row, "enabled", true),
        version: whole(row, "version"),
        definer: optionalText(row, "definer"),
        description: optionalText(row, "description"),
        disabledReason: optionalText(row, "disabledReason"),
        raw: row,
    };
}

export function staticMount(row: Document): StaticMountInfo {
    return {
        name: text(row, "name"),
        pathPrefix: text(row, "pathPrefix"),
        directory: text(row, "directory"),
        url: text(row, "url"),
        indexFile: optionalText(row, "indexFile"),
        fallbackFile: optionalText(row, "fallbackFile"),
        cacheControl: text(row, "cacheControl"),
        serveHidden: flag(row, "serveHidden", false),
        enabled: flag(row, "enabled", true),
        version: whole(row, "version"),
        definer: optionalText(row, "definer"),
        description: optionalText(row, "description"),
        createdAt: whole(row, "createdAt"),
        updatedAt: whole(row, "updatedAt"),
        updatedBy: optionalText(row, "updatedBy"),
        disabledReason: optionalText(row, "disabledReason"),
        raw: row,
    };
}

export function sharedModule(row: Document): SharedModuleInfo {
    return {
        name: text(row, "name"),
        description: optionalText(row, "description"),
        allProjects: flag(row, "allProjects", false),
        projects: list(row, "projects"),
        version: whole(row, "version"),
        enabled: flag(row, "enabled", true),
        sourceHash: optionalText(row, "sourceHash"),
        source: optionalText(row, "source"),
        createdAt: whole(row, "createdAt"),
        updatedAt: whole(row, "updatedAt"),
        updatedBy: optionalText(row, "updatedBy"),
        raw: row,
    };
}

function resourceFields(row: Document): ResourceInfoFields {
    return {
        name: text(row, "name"),
        description: optionalText(row, "description"),
        enabled: flag(row, "enabled", true),
        version: whole(row, "version"),
        createdAt: whole(row, "createdAt"),
        updatedAt: whole(row, "updatedAt"),
        updatedBy: optionalText(row, "updatedBy"),
        disabledReason: optionalText(row, "disabledReason"),
        raw: row,
    };
}

function serviceOptions(row: Document): ServiceOptions {
    const options = objectOf(row.options) ?? {};
    const idleTimeoutMs = optionalWhole(options, "idleTimeoutMs");
    const callTimeoutMs = optionalWhole(options, "callTimeoutMs");
    const maxPendingCalls = optionalWhole(options, "maxPendingCalls");
    return {
        ...(idleTimeoutMs === undefined ? {} : { idleTimeoutMs }),
        ...(callTimeoutMs === undefined ? {} : { callTimeoutMs }),
        ...(maxPendingCalls === undefined ? {} : { maxPendingCalls }),
    };
}

function serviceInstance(row: Document): ServiceInstanceInfo | undefined {
    const instance = objectOf(row.instance);
    return instance === undefined
        ? undefined
        : {
              state: text(instance, "state"),
              startedAt: optionalWhole(instance, "startedAt"),
              pendingCallCount: whole(instance, "pendingCallCount"),
              lastError: optionalText(instance, "lastError"),
          };
}

export function resource(row: Document): ResourceInfo {
    const fields = resourceFields(row);
    switch (row.kind) {
        case "CONFIG":
            return { ...fields, kind: "CONFIG", value: row.value };
        case "SECRET":
            return { ...fields, kind: "SECRET", hasValue: flag(row, "hasValue", false) };
        case "SERVICE":
            return {
                ...fields,
                kind: "SERVICE",
                options: serviceOptions(row),
                exports: list(row, "exports"),
                definer: optionalText(row, "definer"),
                source: optionalText(row, "source"),
                instance: serviceInstance(row),
            };
        default:
            return { ...fields, kind: text(row, "kind") };
    }
}

export function user(row: Document): UserInfo {
    return {
        username: text(row, "_id"),
        admin: flag(row, "admin", false),
        globalPermissions: list(row, "globalPermissions"),
        projectPermissions: grants(row, "projectPermissions"),
        collectionPermissions: grants(row, "collectionPermissions"),
        scriptPermissions: grants(row, "scriptPermissions"),
        ownedProjects: list(row, "ownedProjects"),
        raw: row,
    };
}

export function transaction(row: Document): TransactionInfo {
    return {
        transactionId: text(row, "transactionId"),
        coordinator: optionalText(row, "coordinator"),
        coordinatorReachable: flag(row, "coordinatorReachable", false),
        participants: list(row, "participants"),
        ageMs: whole(row, "ageMs"),
        raw: row,
    };
}

export function scriptRun(row: Document): ScriptRun {
    return {
        runId: text(row, "runId"),
        nodeId: optionalText(row, "nodeId"),
        kind: text(row, "kind"),
        project: optionalText(row, "project"),
        name: optionalText(row, "name"),
        username: optionalText(row, "username"),
        ageMs: whole(row, "ageMs"),
        raw: row,
    };
}

export function triggerRun(row: Document): TriggerRun {
    return {
        triggerRunId: text(row, "triggerRunId"),
        status: text(row, "status"),
        project: optionalText(row, "project"),
        collection: optionalText(row, "collection"),
        triggerName: optionalText(row, "triggerName"),
        procedureName: optionalText(row, "procedureName"),
        event: optionalText(row, "event"),
        attempts: whole(row, "attempts"),
        lastError: optionalText(row, "lastError"),
        raw: row,
    };
}

export function server(row: Document): ServerInfo {
    return { state: optionalText(row, "state"), version: optionalText(row, "version"), raw: row };
}

function quotaLimit(row: Document): QuotaLimit {
    return {
        limit: whole(row, "limit"),
        unlimited: flag(row, "unlimited", false),
        overridden: flag(row, "overridden", false),
    };
}

export function effectiveQuotas(reply: JsonObject): EffectiveProjectQuotas {
    const quotas = objectOf(reply.quotas) ?? {};
    return Object.fromEntries(
        Object.entries(quotas).flatMap(([name, value]) => {
            const row = objectOf(value);
            return row === undefined ? [] : [[name, quotaLimit(row)]];
        }),
    );
}

export function scriptResult(reply: JsonObject): ScriptResult {
    const result = reply.result;
    return {
        value: result === undefined ? undefined : decodeValue(result),
        logs: strings(reply.logs),
        logsTruncated: booleanOf(reply.logsTruncated, false),
        runId: textOf(reply.runId),
    };
}
