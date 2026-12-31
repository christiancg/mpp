import type { Permissions, TransactionDecision, TriggerRunDecision, TriggerRunStatus } from "../admin/types.js";
import type { PipelineStep } from "../query/types.js";
import type {
    EntrypointDefinition,
    MiddlewareDefinition,
    MiddlewareMatch,
    MiddlewareCriteria,
    ProcedureDefinition,
    ProcedureListOptions,
    ScheduleDefinition,
    ScheduleListOptions,
    TriggerDefinition,
    TriggerEvent,
} from "../scripting/definitions.js";
import { request, type RequestEncoder } from "./request-encoder.js";
import type { Json, JsonObject } from "./values-codec.js";

function optional(field: string, value: Json | undefined): JsonObject {
    return value === undefined ? {} : { [field]: value };
}

function permissions(granted: Permissions): JsonObject {
    return {
        admin: granted.admin ?? false,
        globalPermissions: [...(granted.globalPermissions ?? [])],
        projectPermissions: { ...granted.projectPermissions },
        collectionPermissions: { ...granted.collectionPermissions },
        scriptPermissions: { ...granted.scriptPermissions },
    };
}

function checkSchedule(schedule: ScheduleDefinition): void {
    if ((schedule.cron === undefined) === (schedule.intervalMs === undefined)) {
        throw new TypeError("a schedule takes exactly one of cron and intervalMs");
    }
}

function checkProcedureSource(kind: string, definition: EntrypointDefinition | MiddlewareDefinition): void {
    if ((definition.procedureName === undefined) === (definition.procedure === undefined)) {
        throw new TypeError(`${kind} takes exactly one of procedureName and procedure`);
    }
}

function middlewareCriteria(rule: MiddlewareCriteria): JsonObject {
    return {
        ...optional("methods", rule.methods === undefined ? undefined : [...rule.methods]),
        ...optional("pathPrefix", rule.pathPrefix),
        ...optional("entrypoints", rule.entrypoints === undefined ? undefined : [...rule.entrypoints]),
        ...optional("targets", rule.targets === undefined ? undefined : [...rule.targets]),
    };
}

function middlewareMatch(match: MiddlewareMatch | undefined): JsonObject {
    return match === undefined
        ? {}
        : {
              match: {
                  ...middlewareCriteria(match),
                  ...optional("exclude", match.exclude?.map(middlewareCriteria)),
              },
          };
}

function inlineProcedure(procedure: ProcedureDefinition | undefined): JsonObject {
    return procedure === undefined
        ? {}
        : {
              procedure: {
                  name: procedure.name,
                  source: procedure.source,
                  ...optional("description", procedure.description),
                  ...optional("enabled", procedure.enabled),
                  ...optional("ifVersion", procedure.ifVersion),
              },
          };
}

function checkTrigger(trigger: TriggerDefinition): void {
    if (trigger.events.length === 0) {
        throw new RangeError("a trigger needs at least one event");
    }
}

export class ScriptRequestEncoder {
    readonly #encoder: RequestEncoder;

    constructor(encoder: RequestEncoder) {
        this.#encoder = encoder;
    }

    runScript(project: string, script: string, args: unknown): JsonObject {
        return { ...request("RUN_SCRIPT", project), script, ...this.#args(args) };
    }

    saveProcedure(project: string, procedure: ProcedureDefinition): JsonObject {
        return {
            ...request("SAVE_PROCEDURE", project),
            name: procedure.name,
            source: procedure.source,
            ...optional("description", procedure.description),
            ...optional("enabled", procedure.enabled),
            ...optional("ifVersion", procedure.ifVersion),
        };
    }

    deleteProcedure(project: string, name: string): JsonObject {
        return { ...request("DELETE_PROCEDURE", project), name };
    }

    listProcedures(project: string, options: ProcedureListOptions): JsonObject {
        return { ...request("LIST_PROCEDURES", project), ...optional("includeSource", options.includeSource) };
    }

    callProcedure(project: string, name: string, args: unknown): JsonObject {
        return { ...request("CALL_PROCEDURE", project), name, ...this.#args(args) };
    }

    saveTrigger(project: string, collection: string, trigger: TriggerDefinition): JsonObject {
        checkTrigger(trigger);
        return {
            ...request("SAVE_TRIGGER", project, collection),
            name: trigger.name,
            events: [...trigger.events],
            procedureName: trigger.procedureName,
            ...optional("timing", trigger.timing),
            ...optional("mode", trigger.mode),
            ...optional("allowCascade", trigger.allowCascade),
            ...optional("timeoutMs", trigger.timeoutMs),
            ...optional("enabled", trigger.enabled),
            ...optional("ifVersion", trigger.ifVersion),
        };
    }

    deleteTrigger(project: string, collection: string, name: string): JsonObject {
        return { ...request("DELETE_TRIGGER", project, collection), name };
    }

    listTriggers(project: string, collection: string | undefined): JsonObject {
        return request("LIST_TRIGGERS", project, collection);
    }

    testTrigger(project: string, collection: string, name: string, event: TriggerEvent, document: unknown): JsonObject {
        return {
            ...request("TEST_TRIGGER", project, collection),
            name,
            event,
            document: this.#encoder.document(document),
        };
    }

    saveSchedule(project: string, schedule: ScheduleDefinition): JsonObject {
        checkSchedule(schedule);
        return {
            ...request("SAVE_SCHEDULE", project),
            name: schedule.name,
            procedureName: schedule.procedureName,
            ...optional("cron", schedule.cron),
            ...optional("intervalMs", schedule.intervalMs),
            ...this.#args(schedule.args),
            ...optional("timeoutMs", schedule.timeoutMs),
            ...optional("description", schedule.description),
            ...optional("enabled", schedule.enabled),
            ...optional("ifVersion", schedule.ifVersion),
        };
    }

    deleteSchedule(project: string, name: string): JsonObject {
        return { ...request("DELETE_SCHEDULE", project), name };
    }

    listSchedules(project: string, options: ScheduleListOptions): JsonObject {
        return { ...request("LIST_SCHEDULES", project), ...optional("includeArgs", options.includeArgs) };
    }

    saveEntrypoint(project: string, entrypoint: EntrypointDefinition): JsonObject {
        checkProcedureSource("an entrypoint", entrypoint);
        return {
            ...request("SAVE_ENTRYPOINT", project),
            name: entrypoint.name,
            method: entrypoint.method,
            path: entrypoint.path,
            ...optional("procedureName", entrypoint.procedureName),
            ...inlineProcedure(entrypoint.procedure),
            ...optional("timeoutMs", entrypoint.timeoutMs),
            ...optional("description", entrypoint.description),
            ...optional("enabled", entrypoint.enabled),
            ...optional("live", entrypoint.live),
            ...optional("ifVersion", entrypoint.ifVersion),
        };
    }

    deleteEntrypoint(project: string, name: string): JsonObject {
        return { ...request("DELETE_ENTRYPOINT", project), name };
    }

    listEntrypoints(project: string): JsonObject {
        return request("LIST_ENTRYPOINTS", project);
    }

    saveMiddleware(project: string, middleware: MiddlewareDefinition): JsonObject {
        checkProcedureSource("a middleware", middleware);
        return {
            ...request("SAVE_MIDDLEWARE", project),
            name: middleware.name,
            phase: middleware.phase,
            ...optional("order", middleware.order),
            ...middlewareMatch(middleware.match),
            ...optional("procedureName", middleware.procedureName),
            ...inlineProcedure(middleware.procedure),
            ...optional("timeoutMs", middleware.timeoutMs),
            ...optional("description", middleware.description),
            ...optional("enabled", middleware.enabled),
            ...optional("ifVersion", middleware.ifVersion),
        };
    }

    deleteMiddleware(project: string, name: string): JsonObject {
        return { ...request("DELETE_MIDDLEWARE", project), name };
    }

    listMiddlewares(project: string): JsonObject {
        return request("LIST_MIDDLEWARES", project);
    }

    listScriptRuns(): JsonObject {
        return request("LIST_SCRIPT_RUNS");
    }

    closeLiveStreams(project: string | undefined, entrypointName: string | undefined): JsonObject {
        return { ...request("CLOSE_LIVE_STREAMS", project), ...optional("entrypointName", entrypointName) };
    }

    cancelScriptRun(runId: string): JsonObject {
        return { ...request("CANCEL_SCRIPT_RUN"), runId };
    }

    listTriggerRuns(status: TriggerRunStatus | undefined): JsonObject {
        return { ...request("LIST_TRIGGER_RUNS"), ...optional("status", status) };
    }

    resolveTriggerRun(triggerRunId: string, decision: TriggerRunDecision): JsonObject {
        return { ...request("RESOLVE_TRIGGER_RUN"), triggerRunId, decision };
    }

    listTransactions(): JsonObject {
        return request("LIST_TRANSACTIONS");
    }

    resolveTransaction(transactionId: string, decision: TransactionDecision): JsonObject {
        return { ...request("RESOLVE_TRANSACTION"), transactionId, decision };
    }

    createUser(username: string, password: string, granted: Permissions | undefined): JsonObject {
        return {
            ...request("CREATE_USER"),
            username,
            password,
            ...(granted === undefined ? {} : permissions(granted)),
        };
    }

    deleteUser(username: string): JsonObject {
        return { ...request("DELETE_USER"), username };
    }

    changePermissions(username: string, granted: Permissions): JsonObject {
        return { ...request("CHANGE_PERMISSIONS"), username, ...permissions(granted) };
    }

    setPassword(username: string, currentPassword: string | undefined, newPassword: string): JsonObject {
        return { ...request("SET_PASSWORD"), username, ...optional("currentPassword", currentPassword), newPassword };
    }

    listUsers(steps: readonly PipelineStep[]): JsonObject {
        return steps.length === 0
            ? request("LIST_USERS")
            : { ...request("LIST_USERS"), pipeline: this.#encoder.pipeline.steps(steps) };
    }

    #args(args: unknown): JsonObject {
        return args === undefined ? {} : { args: this.#encoder.document(args) };
    }
}
