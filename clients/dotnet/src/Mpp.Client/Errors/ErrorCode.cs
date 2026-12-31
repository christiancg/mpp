using System;
using System.Collections.Frozen;
using System.Collections.Generic;
using System.Linq;
using Mpp.Client.Protocol;

namespace Mpp.Client.Errors;

public sealed class ErrorCode
{
    public static readonly ErrorCode ValidationError = new("400-1", "VALIDATION_ERROR", Status.Error, false, null);
    public static readonly ErrorCode DocumentTooLarge = new("400-2", "DOCUMENT_TOO_LARGE", Status.Error, false, "Document size exceeds maximum allowed size");
    public static readonly ErrorCode DuplicateId = new("400-3", "DUPLICATE_ID", Status.Error, false, "Duplicate _id in bulk save request");
    public static readonly ErrorCode CannotDeleteLastAdmin = new("400-4", "CANNOT_DELETE_LAST_ADMIN", Status.Error, false, "Cannot delete the last admin user");
    public static readonly ErrorCode CannotDemoteLastAdmin = new("400-5", "CANNOT_DEMOTE_LAST_ADMIN", Status.Error, false, "Cannot demote the last admin user");
    public static readonly ErrorCode CurrentPasswordIncorrect = new("400-6", "CURRENT_PASSWORD_INCORRECT", Status.Error, false, "Current password is incorrect");
    public static readonly ErrorCode SchemaValidationFailed = new("400-7", "SCHEMA_VALIDATION_FAILED", Status.Error, false, "Document does not comply with the collection schema");
    public static readonly ErrorCode InvalidSchema = new("400-8", "INVALID_SCHEMA", Status.Error, false, "The provided JSON schema is not valid");
    public static readonly ErrorCode ScriptFailed = new("400-9", "SCRIPT_FAILED", Status.Error, false, "Script execution failed");
    public static readonly ErrorCode ScriptTooLarge = new("400-10", "SCRIPT_TOO_LARGE", Status.Error, false, "Script exceeds the maximum allowed size");
    public static readonly ErrorCode ScriptLimitExceeded = new("400-11", "SCRIPT_LIMIT_EXCEEDED", Status.Error, false, "Script exceeded a sandbox limit");
    public static readonly ErrorCode ScriptMemoryExceeded = new("400-12", "SCRIPT_MEMORY_EXCEEDED", Status.Error, false, "Script exceeded its memory budget");
    public static readonly ErrorCode InvalidSource = new("400-13", "INVALID_SOURCE", Status.Error, false, "The script source could not be parsed");
    public static readonly ErrorCode InvalidTrigger = new("400-14", "INVALID_TRIGGER", Status.Error, false, "The trigger definition is not valid");
    public static readonly ErrorCode ScriptResultTooLarge = new("400-15", "SCRIPT_RESULT_TOO_LARGE", Status.Error, false, "Script result exceeds the maximum allowed size");
    public static readonly ErrorCode InvalidSchedule = new("400-16", "INVALID_SCHEDULE", Status.Error, false, "The schedule definition is not valid");
    public static readonly ErrorCode TooManySchedules = new("400-17", "TOO_MANY_SCHEDULES", Status.Error, false, "The project has the maximum number of schedules");
    public static readonly ErrorCode ImportNotFound = new("400-18", "IMPORT_NOT_FOUND", Status.Error, false, "The source imports a procedure or shared module that does not exist");
    public static readonly ErrorCode ScriptNotAllowedInListen = new("400-19", "SCRIPT_NOT_ALLOWED_IN_LISTEN", Status.Error, false, "A SCRIPT operator is not allowed in a LISTEN pipeline");
    public static readonly ErrorCode ScriptResultPending = new("400-20", "SCRIPT_RESULT_PENDING", Status.Error, false, "The script's result promise never settled");
    public static readonly ErrorCode BeforeTriggerRejected = new("400-21", "BEFORE_TRIGGER_REJECTED", Status.Error, false, "A before trigger rejected this write");
    public static readonly ErrorCode RequestTooLarge = new("400-22", "REQUEST_TOO_LARGE", Status.Error, false, "The request exceeds the maximum allowed size");
    public static readonly ErrorCode SchemaValidationStepBudgetExceeded = new("400-23", "SCHEMA_VALIDATION_STEP_BUDGET_EXCEEDED", Status.Error, false, "Schema validation exceeded its step budget");
    public static readonly ErrorCode SchemaTooComplex = new("400-24", "SCHEMA_TOO_COMPLEX", Status.Error, false, "The schema expands past the complexity limit");
    public static readonly ErrorCode TooManyListens = new("400-25", "TOO_MANY_LISTENS", Status.Error, false, "Too many listen registrations");
    public static readonly ErrorCode TransactionTooLarge = new("400-26", "TRANSACTION_TOO_LARGE", Status.Error, false, "The transaction would exceed its size limit");
    public static readonly ErrorCode TooManyFilterOperands = new("400-27", "TOO_MANY_FILTER_OPERANDS", Status.Error, false, "The filter has more operands than allowed");
    public static readonly ErrorCode MapResultTooLarge = new("400-28", "MAP_RESULT_TOO_LARGE", Status.Error, false, "A MAP result exceeds the maximum document size");
    public static readonly ErrorCode ScheduleTimeoutTooLarge = new("400-29", "SCHEDULE_TIMEOUT_TOO_LARGE", Status.Error, false, "The schedule timeout exceeds the allowed maximum");
    public static readonly ErrorCode ScriptArrayTooLarge = new("400-30", "SCRIPT_ARRAY_TOO_LARGE", Status.Error, false, "A script array exceeds the maximum length");
    public static readonly ErrorCode SchemaPatternTooLong = new("400-31", "SCHEMA_PATTERN_TOO_LONG", Status.Error, false, "A schema regular expression exceeds the maximum length");
    public static readonly ErrorCode TooManyTriggers = new("400-32", "TOO_MANY_TRIGGERS", Status.Error, false, "The collection has the maximum number of triggers");
    public static readonly ErrorCode TooManySchedulesForUser = new("400-33", "TOO_MANY_SCHEDULES_FOR_USER", Status.Error, false, "The user has the maximum number of schedules");
    public static readonly ErrorCode TooManyProcedures = new("400-34", "TOO_MANY_PROCEDURES", Status.Error, false, "The project has the maximum number of procedures");
    public static readonly ErrorCode ScheduleIntervalTooSmall = new("400-35", "SCHEDULE_INTERVAL_TOO_SMALL", Status.Error, false, "The schedule interval is below the allowed minimum");
    public static readonly ErrorCode AggregateResultTooLarge = new("400-36", "AGGREGATE_RESULT_TOO_LARGE", Status.Error, false, "The aggregation result exceeds the maximum result size");
    public static readonly ErrorCode ListenRequestTooLarge = new("400-37", "LISTEN_REQUEST_TOO_LARGE", Status.Error, false, "The listen request exceeds the maximum size a listen may retain");
    public static readonly ErrorCode TooManyListensForUser = new("400-38", "TOO_MANY_LISTENS_FOR_USER", Status.Error, false, "The user has the maximum number of listen registrations");
    public static readonly ErrorCode TooManySchemaPatterns = new("400-39", "TOO_MANY_SCHEMA_PATTERNS", Status.Error, false, "The schema has more regular expressions than allowed");
    public static readonly ErrorCode TooManyCollections = new("400-40", "TOO_MANY_COLLECTIONS", Status.Error, false, "The project has the maximum number of collections");
    public static readonly ErrorCode TooManyProjects = new("400-41", "TOO_MANY_PROJECTS", Status.Error, false, "The server has the maximum number of projects");
    public static readonly ErrorCode TooManyIndexes = new("400-42", "TOO_MANY_INDEXES", Status.Error, false, "The collection has the maximum number of indexes");
    public static readonly ErrorCode InvalidRequest = new("400-43", "INVALID_REQUEST", Status.Error, false, "The request is not valid");
    public static readonly ErrorCode TooManyDeleteMatches = new("400-44", "TOO_MANY_DELETE_MATCHES", Status.Error, false, "The delete condition matches more documents than allowed");
    public static readonly ErrorCode TooManyUpdateMatches = new("400-45", "TOO_MANY_UPDATE_MATCHES", Status.Error, false, "The update condition matches more documents than allowed");
    public static readonly ErrorCode InvalidEntrypoint = new("400-46", "INVALID_ENTRYPOINT", Status.Error, false, "The entrypoint definition is not valid");
    public static readonly ErrorCode TooManyEntrypoints = new("400-47", "TOO_MANY_ENTRYPOINTS", Status.Error, false, "The project has the maximum number of entrypoints");
    public static readonly ErrorCode EntrypointTimeoutTooLarge = new("400-48", "ENTRYPOINT_TIMEOUT_TOO_LARGE", Status.Error, false, "The entrypoint timeout exceeds the allowed maximum");
    public static readonly ErrorCode InvalidMiddleware = new("400-49", "INVALID_MIDDLEWARE", Status.Error, false, "The middleware definition is not valid");
    public static readonly ErrorCode TooManyMiddlewares = new("400-50", "TOO_MANY_MIDDLEWARES", Status.Error, false, "The project has the maximum number of middlewares");
    public static readonly ErrorCode InvalidFilePath = new("400-51", "INVALID_FILE_PATH", Status.Error, false, "The file path is not valid");
    public static readonly ErrorCode InvalidFileContent = new("400-52", "INVALID_FILE_CONTENT", Status.Error, false, "The file content or its encoding is not valid");
    public static readonly ErrorCode InvalidStaticMount = new("400-53", "INVALID_STATIC_MOUNT", Status.Error, false, "The static mount definition is not valid");
    public static readonly ErrorCode TooManyStaticMounts = new("400-54", "TOO_MANY_STATIC_MOUNTS", Status.Error, false, "The project has the maximum number of static mounts");
    public static readonly ErrorCode DebugEvaluationFailed = new("400-55", "DEBUG_EVALUATION_FAILED", Status.Error, false, "The expression could not be evaluated");
    public static readonly ErrorCode InvalidSharedModule = new("400-56", "INVALID_SHARED_MODULE", Status.Error, false, "The shared module definition is not valid");
    public static readonly ErrorCode TooManySharedModules = new("400-57", "TOO_MANY_SHARED_MODULES", Status.Error, false, "The server has the maximum number of shared modules");
    public static readonly ErrorCode InvalidResource = new("400-58", "INVALID_RESOURCE", Status.Error, false, "The resource definition is not valid");
    public static readonly ErrorCode TooManyResources = new("400-59", "TOO_MANY_RESOURCES", Status.Error, false, "The project has the maximum number of resources");
    public static readonly ErrorCode UpdateNotApplicable = new("400-60", "UPDATE_NOT_APPLICABLE", Status.Error, false, "The update can't be applied to a matching document");
    public static readonly ErrorCode InvalidTextSearch = new("400-61", "INVALID_TEXT_SEARCH", Status.Error, false, "The REGEX pattern, its flags or the TEXT query is invalid");
    public static readonly ErrorCode RegexStepBudgetExceeded = new("400-62", "REGEX_STEP_BUDGET_EXCEEDED", Status.Error, false, "A REGEX filter ran out of steps or stack depth on one value");
    public static readonly ErrorCode InvalidProjectQuota = new("400-63", "INVALID_PROJECT_QUOTA", Status.Error, false, "A project quota is unknown, not a whole number or negative");
    public static readonly ErrorCode MustAuthenticateFirst = new("401-1", "MUST_AUTHENTICATE_FIRST", Status.Unauthenticated, false, "Must authenticate first");
    public static readonly ErrorCode UserNoLongerExists = new("401-2", "USER_NO_LONGER_EXISTS", Status.Unauthenticated, false, "User no longer exists");
    public static readonly ErrorCode WrongCredentials = new("401-3", "WRONG_CREDENTIALS", Status.Error, false, "The user doesn't exist or the wrong credentials have been provided");
    public static readonly ErrorCode TooManyFailedAttempts = new("401-4", "TOO_MANY_FAILED_ATTEMPTS", Status.Unauthenticated, false, "Too many failed authentication attempts on this connection");
    public static readonly ErrorCode NoPermissions = new("403-1", "NO_PERMISSIONS", Status.Forbidden, false, "Action is forbidden, no permissions");
    public static readonly ErrorCode ScriptsDisabled = new("403-2", "SCRIPTS_DISABLED", Status.Forbidden, false, "Script execution is disabled on this server");
    public static readonly ErrorCode SchedulesDisabled = new("403-9", "SCHEDULES_DISABLED", Status.Forbidden, false, "Schedules are disabled on this server");
    public static readonly ErrorCode FaultInjectionDisabled = new("403-3", "FAULT_INJECTION_DISABLED", Status.Forbidden, false, "Fault injection is disabled on this server");
    public static readonly ErrorCode ProcedureBoundByOtherDefiner = new("403-4", "PROCEDURE_BOUND_BY_OTHER_DEFINER", Status.Forbidden, false, "Procedure is bound by a trigger, schedule, entrypoint, middleware or service that runs as another user");
    public static readonly ErrorCode DefinitionOwnedByOtherDefiner = new("403-5", "DEFINITION_OWNED_BY_OTHER_DEFINER", Status.Forbidden, false, "The trigger, schedule, entrypoint, middleware, static mount or service belongs to another user; only that user, a project owner or an admin may change it");
    public static readonly ErrorCode SourceRequiresManage = new("403-6", "SOURCE_REQUIRES_MANAGE", Status.Forbidden, false, "Sources, schedule args and resource values require script MANAGE");
    public static readonly ErrorCode DebuggingDisabled = new("403-7", "DEBUGGING_DISABLED", Status.Forbidden, false, "Script debugging is disabled on this server");
    public static readonly ErrorCode QuotaAboveDefault = new("403-8", "QUOTA_ABOVE_DEFAULT", Status.Forbidden, false, "Only an admin may set a project quota above the server default");
    public static readonly ErrorCode UserNotFound = new("404-1", "USER_NOT_FOUND", Status.NotFound, false, "User not found");
    public static readonly ErrorCode DocumentNotFound = new("404-2", "DOCUMENT_NOT_FOUND", Status.NotFound, false, "Document not found");
    public static readonly ErrorCode NoResults = new("404-3", "NO_RESULTS", Status.NotFound, false, "No results");
    public static readonly ErrorCode ProjectNotFound = new("404-4", "PROJECT_NOT_FOUND", Status.NotFound, false, "Project not found");
    public static readonly ErrorCode NoUsersFound = new("404-5", "NO_USERS_FOUND", Status.NotFound, false, "No users found");
    public static readonly ErrorCode IndexNotFound = new("404-6", "INDEX_NOT_FOUND", Status.NotFound, false, "No index registered for the specified field");
    public static readonly ErrorCode ListenNotFound = new("404-7", "LISTEN_NOT_FOUND", Status.NotFound, false, "Listen registration not found");
    public static readonly ErrorCode ProcedureNotFound = new("404-8", "PROCEDURE_NOT_FOUND", Status.NotFound, false, "Procedure not found");
    public static readonly ErrorCode TriggerNotFound = new("404-9", "TRIGGER_NOT_FOUND", Status.NotFound, false, "Trigger not found");
    public static readonly ErrorCode CollectionNotFound = new("404-11", "COLLECTION_NOT_FOUND", Status.NotFound, false, "Collection not found");
    public static readonly ErrorCode SchemaNotFound = new("404-12", "SCHEMA_NOT_FOUND", Status.NotFound, false, "The collection has no schema");
    public static readonly ErrorCode SnapshotNotFound = new("404-13", "SNAPSHOT_NOT_FOUND", Status.NotFound, false, "The snapshot does not exist: it was released or expired, or it belongs to another connection");
    public static readonly ErrorCode FileNotFound = new("404-14", "FILE_NOT_FOUND", Status.NotFound, false, "No such file or directory");
    public static readonly ErrorCode DebugSessionNotFound = new("404-15", "DEBUG_SESSION_NOT_FOUND", Status.NotFound, false, "No debug session with this id on this connection");
    public static readonly ErrorCode ResourceNotFound = new("404-16", "RESOURCE_NOT_FOUND", Status.NotFound, false, "Resource not found");
    public static readonly ErrorCode ScriptTimeout = new("408-1", "SCRIPT_TIMEOUT", Status.Error, false, "Script exceeded its time budget");
    public static readonly ErrorCode ScriptCancelled = new("408-2", "SCRIPT_CANCELLED", Status.Error, false, "Script was cancelled");
    public static readonly ErrorCode FaultNotReached = new("408-3", "FAULT_NOT_REACHED", Status.Error, false, "The armed fault point was not reached in time");
    public static readonly ErrorCode AuthenticationTimeout = new("408-4", "AUTHENTICATION_TIMEOUT", Status.Error, false, "The connection did not authenticate in time");
    public static readonly ErrorCode TransactionTooOld = new("408-5", "TRANSACTION_TOO_OLD", Status.Error, false, "The transaction was rolled back after reaching its maximum age");
    public static readonly ErrorCode AggregateTimeout = new("408-6", "AGGREGATE_TIMEOUT", Status.Error, false, "The aggregation exceeded its time budget");
    public static readonly ErrorCode UserAlreadyExists = new("409-1", "USER_ALREADY_EXISTS", Status.Error, false, "User already exists");
    public static readonly ErrorCode ProjectAlreadyExists = new("409-2", "PROJECT_ALREADY_EXISTS", Status.Error, false, "Project already exists");
    public static readonly ErrorCode TransactionAlreadyActive = new("409-3", "TRANSACTION_ALREADY_ACTIVE", Status.Error, false, "A transaction is already in progress for this connection");
    public static readonly ErrorCode NoActiveTransaction = new("409-4", "NO_ACTIVE_TRANSACTION", Status.Error, false, "No active transaction for this connection");
    public static readonly ErrorCode TransactionLockTimeout = new("409-5", "TRANSACTION_LOCK_TIMEOUT", Status.Error, false, "Could not acquire the collection lock in time; transaction aborted");
    public static readonly ErrorCode OperationNotAllowedInTransaction = new("409-6", "OPERATION_NOT_ALLOWED_IN_TRANSACTION", Status.Error, false, "Operation not allowed while a transaction is open");
    public static readonly ErrorCode TransactionAborted = new("409-7", "TRANSACTION_ABORTED", Status.Error, false, "Transaction aborted: a participant could not prepare");
    public static readonly ErrorCode DefinitionVersionConflict = new("409-8", "DEFINITION_VERSION_CONFLICT", Status.Error, false, "The definition was modified by someone else");
    public static readonly ErrorCode TransactionNotUsable = new("409-9", "TRANSACTION_NOT_USABLE", Status.Error, false, "The transaction was aborted and must be rolled back before continuing");
    public static readonly ErrorCode TransactionIndeterminate = new("409-10", "TRANSACTION_INDETERMINATE", Status.Error, false, "The transaction's outcome is indeterminate: part of it did not apply and recovery will re-drive it");
    public static readonly ErrorCode NameCollidesOnDisk = new("409-11", "NAME_COLLIDES_ON_DISK", Status.Error, false, "A name that differs only by case already exists and would share storage with it");
    public static readonly ErrorCode TransactionPreviousUnresolved = new("409-12", "TRANSACTION_PREVIOUS_UNRESOLVED", Status.Error, false, "A previous transaction on this connection is still being resolved on a participant; retry once it finishes");
    public static readonly ErrorCode TransactionSliceLost = new("409-13", "TRANSACTION_SLICE_LOST", Status.Error, false, "A participant no longer holds this transaction's buffered writes (it restarted or reaped the session); roll back and retry");
    public static readonly ErrorCode TransactionAlreadyCommitted = new("409-14", "TRANSACTION_ALREADY_COMMITTED", Status.Error, false, "The transaction already committed on its owner; it can no longer be rolled back");
    public static readonly ErrorCode PrimaryKeyRebuildRefused = new("409-15", "PRIMARY_KEY_REBUILD_REFUSED", Status.Error, false, "The primary-key index cannot be rebuilt from the page files");
    public static readonly ErrorCode TransactionIdleTimeout = new("409-16", "TRANSACTION_IDLE_TIMEOUT", Status.Error, false, "The transaction was rolled back after being idle too long");
    public static readonly ErrorCode SnapshotAborted = new("409-17", "SNAPSHOT_ABORTED", Status.Error, false, "The snapshot was aborted and holds nothing any more; start a new one");
    public static readonly ErrorCode DocumentAlreadyExists = new("409-18", "DOCUMENT_ALREADY_EXISTS", Status.Error, false, "A document with this _id already exists");
    public static readonly ErrorCode EntrypointRouteConflict = new("409-19", "ENTRYPOINT_ROUTE_CONFLICT", Status.Error, false, "Another entrypoint of the project already serves this method and path");
    public static readonly ErrorCode FileAlreadyExists = new("409-20", "FILE_ALREADY_EXISTS", Status.Error, false, "The file or directory already exists");
    public static readonly ErrorCode FileKindMismatch = new("409-21", "FILE_KIND_MISMATCH", Status.Error, false, "A directory is where a file is expected, or a file where a directory is");
    public static readonly ErrorCode DirectoryNotEmpty = new("409-22", "DIRECTORY_NOT_EMPTY", Status.Error, false, "The directory is not empty");
    public static readonly ErrorCode FileVersionConflict = new("409-23", "FILE_VERSION_CONFLICT", Status.Error, false, "The file was changed by someone else");
    public static readonly ErrorCode StaticMountPrefixConflict = new("409-24", "STATIC_MOUNT_PREFIX_CONFLICT", Status.Error, false, "Another static mount of the project already serves this path prefix");
    public static readonly ErrorCode DebugRunNotPaused = new("409-25", "DEBUG_RUN_NOT_PAUSED", Status.Error, false, "The run is not paused in this debug session");
    public static readonly ErrorCode DuplicateKey = new("409-26", "DUPLICATE_KEY", Status.Error, false, "Another document already has this value in a unique index");
    public static readonly ErrorCode ListenEnded = new("410-1", "LISTEN_ENDED", Status.NotFound, false, "The listen ended");
    public static readonly ErrorCode DebugSessionEnded = new("410-2", "DEBUG_SESSION_ENDED", Status.NotFound, false, "The debug session ended");
    public static readonly ErrorCode OutboundBacklog = new("413-1", "OUTBOUND_BACKLOG", Status.Error, false, "The connection's outbound buffer overflowed");
    public static readonly ErrorCode FileTooLarge = new("413-2", "FILE_TOO_LARGE", Status.Error, false, "The file would exceed the maximum file size");
    public static readonly ErrorCode ProjectFileQuotaExceeded = new("413-3", "PROJECT_FILE_QUOTA_EXCEEDED", Status.Error, false, "The project's files would exceed their quota");
    public static readonly ErrorCode ProjectDataQuotaExceeded = new("413-4", "PROJECT_DATA_QUOTA_EXCEEDED", Status.Error, false, "The project's documents are at their data quota");
    public static readonly ErrorCode NotCollectionOwner = new("421-1", "NOT_COLLECTION_OWNER", Status.Error, false, "This node is not the owner of the target collection");
    public static readonly ErrorCode TransactionReadSpansNodes = new("421-3", "TRANSACTION_READ_SPANS_NODES", Status.Error, false, "This read joins collections the transaction wrote on different nodes");
    public static readonly ErrorCode ErrorAuthenticating = new("500-1", "ERROR_AUTHENTICATING", Status.Error, false, "Error authenticating");
    public static readonly ErrorCode ErrorCreatingUser = new("500-2", "ERROR_CREATING_USER", Status.Error, false, "Error creating the user");
    public static readonly ErrorCode ErrorDeletingUser = new("500-3", "ERROR_DELETING_USER", Status.Error, false, "Error deleting the user");
    public static readonly ErrorCode ErrorSettingPassword = new("500-4", "ERROR_SETTING_PASSWORD", Status.Error, false, "Error setting the password");
    public static readonly ErrorCode ErrorChangingPermissions = new("500-5", "ERROR_CHANGING_PERMISSIONS", Status.Error, false, "Error changing the permissions");
    public static readonly ErrorCode ErrorSavingDocuments = new("500-6", "ERROR_SAVING_DOCUMENTS", Status.Error, false, "Error saving the documents");
    public static readonly ErrorCode ErrorSavingDocument = new("500-7", "ERROR_SAVING_DOCUMENT", Status.Error, false, "Error saving the document");
    public static readonly ErrorCode ErrorFindingDocument = new("500-8", "ERROR_FINDING_DOCUMENT", Status.Error, false, "Error finding the document");
    public static readonly ErrorCode ErrorAggregating = new("500-9", "ERROR_AGGREGATING", Status.Error, false, "Error processing the aggregation");
    public static readonly ErrorCode ErrorDeletingDocument = new("500-10", "ERROR_DELETING_DOCUMENT", Status.Error, false, "Error deleting the document");
    public static readonly ErrorCode ErrorCreatingProject = new("500-11", "ERROR_CREATING_PROJECT", Status.Error, false, "Error creating the project");
    public static readonly ErrorCode ErrorSettingProjectOwners = new("500-12", "ERROR_SETTING_PROJECT_OWNERS", Status.Error, false, "Error setting the project owners");
    public static readonly ErrorCode ErrorDroppingProject = new("500-13", "ERROR_DROPPING_PROJECT", Status.Error, false, "Error dropping the project");
    public static readonly ErrorCode ErrorListingProjects = new("500-14", "ERROR_LISTING_PROJECTS", Status.Error, false, "Error listing the projects");
    public static readonly ErrorCode ErrorCreatingCollection = new("500-15", "ERROR_CREATING_COLLECTION", Status.Error, false, "Error creating the collection");
    public static readonly ErrorCode ErrorDroppingCollection = new("500-16", "ERROR_DROPPING_COLLECTION", Status.Error, false, "Error dropping the collection");
    public static readonly ErrorCode ErrorListingCollections = new("500-17", "ERROR_LISTING_COLLECTIONS", Status.Error, false, "Error listing the collections");
    public static readonly ErrorCode ErrorCreatingIndex = new("500-18", "ERROR_CREATING_INDEX", Status.Error, false, "Error creating the index");
    public static readonly ErrorCode ErrorListingUsers = new("500-19", "ERROR_LISTING_USERS", Status.Error, false, "Error listing the users");
    public static readonly ErrorCode ErrorDroppingIndex = new("500-20", "ERROR_DROPPING_INDEX", Status.Error, false, "Error dropping the index");
    public static readonly ErrorCode ErrorReindexing = new("500-21", "ERROR_REINDEXING", Status.Error, false, "Error reindexing the collection");
    public static readonly ErrorCode ErrorGatheringProjectStats = new("500-22", "ERROR_GATHERING_PROJECT_STATS", Status.Error, false, "Error gathering the project stats");
    public static readonly ErrorCode ErrorListening = new("500-23", "ERROR_LISTENING", Status.Error, false, "Error processing the listen operation");
    public static readonly ErrorCode ErrorProcessingTransaction = new("500-24", "ERROR_PROCESSING_TRANSACTION", Status.Error, false, "Error processing the transaction operation");
    public static readonly ErrorCode ErrorSavingSchema = new("500-25", "ERROR_SAVING_SCHEMA", Status.Error, false, "Error saving the schema");
    public static readonly ErrorCode ErrorDeletingSchema = new("500-26", "ERROR_DELETING_SCHEMA", Status.Error, false, "Error deleting the schema");
    public static readonly ErrorCode ErrorSavingProcedure = new("500-27", "ERROR_SAVING_PROCEDURE", Status.Error, false, "Error saving the procedure");
    public static readonly ErrorCode ErrorDeletingProcedure = new("500-28", "ERROR_DELETING_PROCEDURE", Status.Error, false, "Error deleting the procedure");
    public static readonly ErrorCode ErrorSavingTrigger = new("500-29", "ERROR_SAVING_TRIGGER", Status.Error, false, "Error saving the trigger");
    public static readonly ErrorCode ErrorDeletingTrigger = new("500-30", "ERROR_DELETING_TRIGGER", Status.Error, false, "Error deleting the trigger");
    public static readonly ErrorCode ErrorSavingSchedule = new("500-31", "ERROR_SAVING_SCHEDULE", Status.Error, false, "Error saving the schedule");
    public static readonly ErrorCode ErrorDeletingSchedule = new("500-32", "ERROR_DELETING_SCHEDULE", Status.Error, false, "Error deleting the schedule");
    public static readonly ErrorCode TransactionHalfApplied = new("500-33", "TRANSACTION_HALF_APPLIED", Status.Error, false, "A committed transaction could not be fully applied; its collections are fenced until it is finished");
    public static readonly ErrorCode WriteLoggedNotApplied = new("500-34", "WRITE_LOGGED_NOT_APPLIED", Status.Error, false, "The write was logged durably but could not be applied; it is applied before the collection is next used, or at the next startup, so it may already have taken effect");
    public static readonly ErrorCode ErrorGatheringServerInfo = new("500-35", "ERROR_GATHERING_SERVER_INFO", Status.Error, false, "Error gathering the server info");
    public static readonly ErrorCode ErrorStartingSnapshot = new("500-36", "ERROR_STARTING_SNAPSHOT", Status.Error, false, "Error starting the snapshot");
    public static readonly ErrorCode ErrorReadingSnapshot = new("500-37", "ERROR_READING_SNAPSHOT", Status.Error, false, "Error reading the snapshot");
    public static readonly ErrorCode ErrorSavingEntrypoint = new("500-38", "ERROR_SAVING_ENTRYPOINT", Status.Error, false, "Error saving the entrypoint");
    public static readonly ErrorCode ErrorDeletingEntrypoint = new("500-39", "ERROR_DELETING_ENTRYPOINT", Status.Error, false, "Error deleting the entrypoint");
    public static readonly ErrorCode ErrorSavingMiddleware = new("500-40", "ERROR_SAVING_MIDDLEWARE", Status.Error, false, "Error saving the middleware");
    public static readonly ErrorCode ErrorDeletingMiddleware = new("500-41", "ERROR_DELETING_MIDDLEWARE", Status.Error, false, "Error deleting the middleware");
    public static readonly ErrorCode FileApplyPending = new("500-42", "FILE_APPLY_PENDING", Status.Error, false, "The file change was committed but could not be applied yet; it is applied on the next access to the project's files, or at the next startup");
    public static readonly ErrorCode ErrorAccessingFiles = new("500-43", "ERROR_ACCESSING_FILES", Status.Error, false, "Error accessing the project's files");
    public static readonly ErrorCode ErrorSavingStaticMount = new("500-44", "ERROR_SAVING_STATIC_MOUNT", Status.Error, false, "Error saving the static mount");
    public static readonly ErrorCode ErrorDeletingStaticMount = new("500-45", "ERROR_DELETING_STATIC_MOUNT", Status.Error, false, "Error deleting the static mount");
    public static readonly ErrorCode ErrorSavingSharedModule = new("500-46", "ERROR_SAVING_SHARED_MODULE", Status.Error, false, "Error saving the shared module");
    public static readonly ErrorCode ErrorDeletingSharedModule = new("500-47", "ERROR_DELETING_SHARED_MODULE", Status.Error, false, "Error deleting the shared module");
    public static readonly ErrorCode ErrorSavingResource = new("500-48", "ERROR_SAVING_RESOURCE", Status.Error, false, "Error saving the resource");
    public static readonly ErrorCode ErrorDeletingResource = new("500-49", "ERROR_DELETING_RESOURCE", Status.Error, false, "Error deleting the resource");
    public static readonly ErrorCode ErrorSettingProjectQuotas = new("500-50", "ERROR_SETTING_PROJECT_QUOTAS", Status.Error, false, "Error setting the project quotas");
    public static readonly ErrorCode ErrorListingProcedures = new("500-51", "ERROR_LISTING_PROCEDURES", Status.Error, false, "Error listing the procedures");
    public static readonly ErrorCode ErrorListingTriggers = new("500-52", "ERROR_LISTING_TRIGGERS", Status.Error, false, "Error listing the triggers");
    public static readonly ErrorCode ErrorListingSchedules = new("500-53", "ERROR_LISTING_SCHEDULES", Status.Error, false, "Error listing the schedules");
    public static readonly ErrorCode ErrorListingEntrypoints = new("500-54", "ERROR_LISTING_ENTRYPOINTS", Status.Error, false, "Error listing the entrypoints");
    public static readonly ErrorCode ErrorListingMiddlewares = new("500-55", "ERROR_LISTING_MIDDLEWARES", Status.Error, false, "Error listing the middlewares");
    public static readonly ErrorCode ErrorListingStaticMounts = new("500-56", "ERROR_LISTING_STATIC_MOUNTS", Status.Error, false, "Error listing the static mounts");
    public static readonly ErrorCode ErrorListingSharedModules = new("500-57", "ERROR_LISTING_SHARED_MODULES", Status.Error, false, "Error listing the shared modules");
    public static readonly ErrorCode ErrorListingResources = new("500-58", "ERROR_LISTING_RESOURCES", Status.Error, false, "Error listing the resources");
    public static readonly ErrorCode ErrorGettingSchema = new("500-59", "ERROR_GETTING_SCHEMA", Status.Error, false, "Error getting the schema");
    public static readonly ErrorCode ErrorCallingProcedure = new("500-60", "ERROR_CALLING_PROCEDURE", Status.Error, false, "Error calling the procedure");
    public static readonly ErrorCode InternalError = new("500-61", "INTERNAL_ERROR", Status.Error, false, "The server failed unexpectedly while handling the request");
    public static readonly ErrorCode ErrorListingScriptRuns = new("500-62", "ERROR_LISTING_SCRIPT_RUNS", Status.Error, false, "Error listing the script runs");
    public static readonly ErrorCode ErrorCancellingScriptRun = new("500-63", "ERROR_CANCELLING_SCRIPT_RUN", Status.Error, false, "Error cancelling the script run");
    public static readonly ErrorCode ErrorListingTriggerRuns = new("500-64", "ERROR_LISTING_TRIGGER_RUNS", Status.Error, false, "Error listing the trigger runs");
    public static readonly ErrorCode ErrorResolvingTriggerRun = new("500-65", "ERROR_RESOLVING_TRIGGER_RUN", Status.Error, false, "Error resolving the trigger run");
    public static readonly ErrorCode ErrorProcessingDebugOperation = new("500-66", "ERROR_PROCESSING_DEBUG_OPERATION", Status.Error, false, "Error processing the debug operation");
    public static readonly ErrorCode TooManyConnections = new("503-1", "TOO_MANY_CONNECTIONS", Status.Error, false, "Max number of connections reached");
    public static readonly ErrorCode NoQuorum = new("503-2", "NO_QUORUM", Status.Error, true, "Cluster does not have a write quorum");
    public static readonly ErrorCode ReplicationTimeout = new("503-3", "REPLICATION_TIMEOUT", Status.Error, false, "Timed out waiting for the replication quorum");
    public static readonly ErrorCode OwnerUnreachable = new("503-4", "OWNER_UNREACHABLE", Status.Error, true, "The collection's owner node is unreachable");
    public static readonly ErrorCode AdminSyncing = new("503-5", "ADMIN_SYNCING", Status.Error, true, "Admin coordinator is synchronizing, retry shortly");
    public static readonly ErrorCode TooManyRunningScripts = new("503-6", "TOO_MANY_RUNNING_SCRIPTS", Status.Error, false, "Too many scripts running, retry shortly");
    public static readonly ErrorCode ScriptOutcomeUnknown = new("503-7", "SCRIPT_OUTCOME_UNKNOWN", Status.Error, false, "The node the script was placed on did not report an outcome; it was not run again in case it already had");
    public static readonly ErrorCode WriteOutcomeUnknown = new("503-8", "WRITE_OUTCOME_UNKNOWN", Status.Error, false, "The collection's owner did not report an outcome; the write may already have been applied, so retrying is only safe for an idempotent write");
    public static readonly ErrorCode AdminCoordinatorUnavailable = new("503-9", "ADMIN_COORDINATOR_UNAVAILABLE", Status.Error, true, "The admin coordinator could not be resolved, retry shortly");
    public static readonly ErrorCode SchemaUnavailable = new("503-11", "SCHEMA_UNAVAILABLE", Status.Error, false, "The collection's schema could not be read, so the write cannot be validated; retry shortly");
    public static readonly ErrorCode CollectionNotReady = new("503-10", "COLLECTION_NOT_READY", Status.Error, true, "The collection has not reached this node yet, retry shortly");
    public static readonly ErrorCode ServerShuttingDown = new("503-13", "SERVER_SHUTTING_DOWN", Status.Error, false, "The server is shutting down, retry against another node or later");
    public static readonly ErrorCode TooManyUnauthenticatedConnections = new("503-14", "TOO_MANY_UNAUTHENTICATED_CONNECTIONS", Status.Error, false, "Too many unauthenticated connections from this address");
    public static readonly ErrorCode ListenBudgetExhausted = new("503-15", "LISTEN_BUDGET_EXHAUSTED", Status.Error, false, "The server holds the maximum bytes of listen registrations, retry later");
    public static readonly ErrorCode BackgroundBacklog = new("503-16", "BACKGROUND_BACKLOG", Status.Error, true, "The background index queue is full and nothing was written; retry shortly");
    public static readonly ErrorCode ResponseBudgetExhausted = new("503-17", "RESPONSE_BUDGET_EXHAUSTED", Status.Error, true, "The server holds the maximum bytes of unsent responses; retry shortly");
    public static readonly ErrorCode CollectionFenced = new("503-18", "COLLECTION_FENCED", Status.Error, true, "The collection is held by a committed transaction that has not finished applying; retry shortly");
    public static readonly ErrorCode WritesNotApplied = new("503-19", "WRITES_NOT_APPLIED", Status.Error, true, "The collection holds logged writes that could not be applied yet, so it cannot be read consistently; retry shortly");
    public static readonly ErrorCode AggregateBudgetExhausted = new("503-20", "AGGREGATE_BUDGET_EXHAUSTED", Status.Error, true, "The server holds the maximum bytes of running aggregations; retry shortly");
    public static readonly ErrorCode TransactionBudgetExhausted = new("503-21", "TRANSACTION_BUDGET_EXHAUSTED", Status.Error, true, "The server holds the maximum bytes of buffered transactions; the write was not buffered, retry shortly");
    public static readonly ErrorCode TooManySnapshots = new("503-22", "TOO_MANY_SNAPSHOTS", Status.Error, true, "The server holds the maximum number of open snapshots; retry shortly");
    public static readonly ErrorCode TooManyDebugSessions = new("503-23", "TOO_MANY_DEBUG_SESSIONS", Status.Error, true, "The server holds the maximum number of debug sessions; retry shortly");
    public static readonly ErrorCode TooManyServices = new("503-24", "TOO_MANY_SERVICES", Status.Error, false, "The node runs the maximum number of services; retry shortly");
    public static readonly ErrorCode ProjectServiceQuotaExceeded = new("503-25", "PROJECT_SERVICE_QUOTA_EXCEEDED", Status.Error, false, "The project runs the maximum number of services or service memory on this node; retry shortly");

    private static readonly FrozenDictionary<string, ErrorCode> ByCode = typeof(ErrorCode)
        .GetFields(System.Reflection.BindingFlags.Public | System.Reflection.BindingFlags.Static)
        .Where(field => field.FieldType == typeof(ErrorCode))
        .Select(field => (ErrorCode)field.GetValue(null)!)
        .ToFrozenDictionary(code => code.Code, StringComparer.Ordinal);

    private ErrorCode(string code, string name, Status status, bool isRetryable, string? message)
    {
        Code = code;
        Name = name;
        Status = status;
        IsRetryable = isRetryable;
        Message = message;
    }

    public string Code { get; }

    public string Name { get; }

    public Status Status { get; }

    public bool IsRetryable { get; }

    public string? Message { get; }

    public static IReadOnlyCollection<ErrorCode> All => ByCode.Values;

    public static ErrorCode? Of(string? rawCode) =>
        rawCode is not null && ByCode.TryGetValue(rawCode, out var code) ? code : null;

    public override string ToString() => $"{Name} ({Code})";
}
