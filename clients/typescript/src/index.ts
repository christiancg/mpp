export { MppClient, type TransactionBody } from "./client.js";
export { Project } from "./project.js";
export type { EffectiveProjectQuotas, ProjectQuota, ProjectQuotaChanges, ProjectQuotas, QuotaLimit } from "./quotas.js";
export { Collection } from "./collection.js";
export { Transaction, TransactionCollection } from "./transaction.js";
export { Indexes } from "./indexes.js";
export { Schema } from "./schema.js";
export { ProjectFiles } from "./files/project-files.js";
export { StaticMounts } from "./files/static-mounts.js";
export {
    FileKind,
    FileWriteMode,
    type DirectoryCreated,
    type DirectoryUploadOptions,
    type DirectoryUploadResult,
    type FileDeleteOptions,
    type FileInfo,
    type FileListOptions,
    type FileMoved,
    type FileMoveOptions,
    type FileRange,
    type FileWriteOptions,
    type FileWritten,
    type StaticMountDefinition,
    type StaticMountInfo,
    type StaticMountSaved,
} from "./files/types.js";
export type { ListenHandler, ListenUpdate, Subscription } from "./subscription.js";
export { DebugSession } from "./debug/debug-session.js";
export {
    DebugAction,
    DebugRunKind,
    type Breakpoint,
    type BreakpointsSet,
    type DebugContinuedEvent,
    type DebugEndedEvent,
    type DebugEvaluation,
    type DebugEvent,
    type DebugOptions,
    type DebugOutputEvent,
    type DebugReleasedEvent,
    type DebugScope,
    type DebugSettings,
    type DebugSource,
    type DebugStoppedEvent,
    type DebugVariable,
    type PlacedBreakpoint,
    type ScriptBreakpointsSet,
    type StackFrame,
    type StackTrace,
    type StackTraceOptions,
    type VariablesOptions,
} from "./debug/types.js";
export type { ClientSettings, Credentials, ResolvedSettings, ServerAddress } from "./settings.js";
export type { TlsSettings } from "./tls-settings.js";
export { DEFAULT_RETRY_POLICY, NO_RETRIES, type RetryPolicy } from "./retry-policy.js";
export type { Document, DocumentCodec, Stored, Value } from "./document.js";
export type { AnalyzeResult, BulkSaveResult, ReadOptions, ReindexResult, SaveResult, ScriptResult } from "./results.js";
export { Query } from "./query/query.js";
export { Update } from "./query/update.js";
export { and, distance, field, nand, nearest, nor, or, script, within, xor } from "./query/filters.js";
export { FieldCondition, type TextOptions } from "./query/field-condition.js";
export { NearestFilter } from "./query/nearest-filter.js";
export {
    ArrayOperator,
    CastType,
    Conjunction,
    FieldFunction,
    FieldOperator,
    Literal,
    MapOperation,
    Order,
    TextMatch,
    type ArrayOperation,
    type CastOperation,
    type ConjunctionFilter,
    type DistanceFilter,
    type FieldAssignment,
    type FieldFilter,
    type FieldFunctionOperation,
    type Filter,
    type MidOperation,
    type PipelineStep,
    type ScriptFilter,
    type ScriptOperation,
    type WithinFilter,
} from "./query/types.js";
export * as MapOps from "./query/map-ops.js";
export * as MidOps from "./query/mid-ops.js";
export { CustomType } from "./values/custom-type.js";
export { GeoDistanceComparator } from "./values/geo-distance-comparator.js";
export { GeoPoint } from "./values/geo-point.js";
export { LocalDateTime } from "./values/local-date-time.js";
export { LocalTime } from "./values/local-time.js";
export { Vector } from "./values/vector.js";
export {
    AuthenticationError,
    ConflictError,
    ConnectionLostError,
    DebugSessionEndedError,
    FileChangedError,
    ForbiddenError,
    ListenEndedError,
    MppError,
    MappingError,
    NotFoundError,
    PoolExhaustedError,
    RequestTimeoutError,
    ServerClosedConnectionError,
    UnavailableError,
    UnknownOutcomeError,
    type MppErrorOptions,
} from "./errors/errors.js";
export { ERROR_CODES, ErrorCode, type ErrorCodeDetails } from "./errors/error-codes.js";
export { OPERATIONS, Operation, type OperationDetails, type OperationScope } from "./protocol/operations.js";
export { Status } from "./protocol/status.js";
export { Admin, DistributedTransactions, ScriptRuns, TriggerRuns, Users } from "./admin/admin.js";
export {
    DataPermission,
    GlobalPermission,
    ScriptPermission,
    TransactionDecision,
    TriggerRunDecision,
    TriggerRunStatus,
    collectionKey,
    type Permissions,
    type ScriptRun,
    type ServerInfo,
    type TransactionInfo,
    type TriggerRun,
    type UserInfo,
} from "./admin/types.js";
export { Entrypoints } from "./scripting/entrypoints.js";
export { Middlewares } from "./scripting/middlewares.js";
export { Procedures } from "./scripting/procedures.js";
export { Schedules } from "./scripting/schedules.js";
export { Triggers } from "./scripting/triggers.js";
export { Resources } from "./resources/resources.js";
export {
    ResourceKind,
    isConfigResource,
    isSecretResource,
    isServiceResource,
    type ConfigResourceDefinition,
    type ConfigResourceInfo,
    type OtherResourceInfo,
    type ResourceDefinition,
    type ResourceFields,
    type ResourceInfo,
    type ResourceInfoFields,
    type ResourceListOptions,
    type ResourceSaved,
    type SecretResourceDefinition,
    type SecretResourceInfo,
    type ServiceInstanceInfo,
    type ServiceOptions,
    type ServiceResourceDefinition,
    type ServiceResourceInfo,
} from "./resources/types.js";
export { SharedModules } from "./shared/shared-modules.js";
export type {
    SharedModuleDefinition,
    SharedModuleFields,
    SharedModuleInfo,
    SharedModuleListOptions,
    SharedModuleSaved,
} from "./shared/types.js";
export {
    EntrypointMethod,
    MiddlewarePhase,
    MiddlewareTarget,
    TriggerEvent,
    TriggerMode,
    TriggerTiming,
    type EntrypointDefinition,
    type EntrypointInfo,
    type EntrypointSaved,
    type MiddlewareCriteria,
    type MiddlewareDefinition,
    type MiddlewareInfo,
    type MiddlewareMatch,
    type MiddlewareSaved,
    type ProcedureDefinition,
    type ProcedureInfo,
    type ProcedureListOptions,
    type ScheduleDefinition,
    type ScheduleInfo,
    type ScheduleListOptions,
    type TriggerDefinition,
    type TriggerInfo,
    type TriggerSaved,
    type TriggerTestResult,
} from "./scripting/definitions.js";
