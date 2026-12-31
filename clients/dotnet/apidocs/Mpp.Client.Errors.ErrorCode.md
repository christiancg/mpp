One entry of the server's error catalogue: code, name, reply status and whether a retry is safe.

The catalogue is shared by every MPP client (`clients/protocol/error-codes.json`). Codes read `NNN-N`, where the first number is the HTTP-like class: 400 invalid request, 401 authentication, 403 permission, 404 not found, 408 timeout, 409 conflict, 410 ended, 413 backlog, 421 not the owner, 500 server failure and 503 temporarily unavailable. The `ErrorCode` members are instances, not enumeration values.

## ValidationError
Code `400-1` (`VALIDATION_ERROR`). The request is not valid.

## DocumentTooLarge
Code `400-2` (`DOCUMENT_TOO_LARGE`). Document size exceeds maximum allowed size.

## DuplicateId
Code `400-3` (`DUPLICATE_ID`). Duplicate _id in bulk save request.

## CannotDeleteLastAdmin
Code `400-4` (`CANNOT_DELETE_LAST_ADMIN`). Cannot delete the last admin user.

## CannotDemoteLastAdmin
Code `400-5` (`CANNOT_DEMOTE_LAST_ADMIN`). Cannot demote the last admin user.

## CurrentPasswordIncorrect
Code `400-6` (`CURRENT_PASSWORD_INCORRECT`). Current password is incorrect.

## SchemaValidationFailed
Code `400-7` (`SCHEMA_VALIDATION_FAILED`). Document does not comply with the collection schema.

## InvalidSchema
Code `400-8` (`INVALID_SCHEMA`). The provided JSON schema is not valid.

## ScriptFailed
Code `400-9` (`SCRIPT_FAILED`). Script execution failed.

## ScriptTooLarge
Code `400-10` (`SCRIPT_TOO_LARGE`). Script exceeds the maximum allowed size.

## ScriptLimitExceeded
Code `400-11` (`SCRIPT_LIMIT_EXCEEDED`). Script exceeded a sandbox limit.

## ScriptMemoryExceeded
Code `400-12` (`SCRIPT_MEMORY_EXCEEDED`). Script exceeded its memory budget.

## InvalidSource
Code `400-13` (`INVALID_SOURCE`). The script source could not be parsed.

## InvalidTrigger
Code `400-14` (`INVALID_TRIGGER`). The trigger definition is not valid.

## ScriptResultTooLarge
Code `400-15` (`SCRIPT_RESULT_TOO_LARGE`). Script result exceeds the maximum allowed size.

## InvalidSchedule
Code `400-16` (`INVALID_SCHEDULE`). The schedule definition is not valid.

## TooManySchedules
Code `400-17` (`TOO_MANY_SCHEDULES`). The project has the maximum number of schedules.

## ImportNotFound
Code `400-18` (`IMPORT_NOT_FOUND`). The source imports a procedure or shared module that does not exist.

## ScriptNotAllowedInListen
Code `400-19` (`SCRIPT_NOT_ALLOWED_IN_LISTEN`). A SCRIPT operator is not allowed in a LISTEN pipeline.

## ScriptResultPending
Code `400-20` (`SCRIPT_RESULT_PENDING`). The script's result promise never settled.

## BeforeTriggerRejected
Code `400-21` (`BEFORE_TRIGGER_REJECTED`). A before trigger rejected this write.

## RequestTooLarge
Code `400-22` (`REQUEST_TOO_LARGE`). The request exceeds the maximum allowed size.

## SchemaValidationStepBudgetExceeded
Code `400-23` (`SCHEMA_VALIDATION_STEP_BUDGET_EXCEEDED`). Schema validation exceeded its step budget.

## SchemaTooComplex
Code `400-24` (`SCHEMA_TOO_COMPLEX`). The schema expands past the complexity limit.

## TooManyListens
Code `400-25` (`TOO_MANY_LISTENS`). Too many listen registrations.

## TransactionTooLarge
Code `400-26` (`TRANSACTION_TOO_LARGE`). The transaction would exceed its size limit.

## TooManyFilterOperands
Code `400-27` (`TOO_MANY_FILTER_OPERANDS`). The filter has more operands than allowed.

## MapResultTooLarge
Code `400-28` (`MAP_RESULT_TOO_LARGE`). A MAP result exceeds the maximum document size.

## ScheduleTimeoutTooLarge
Code `400-29` (`SCHEDULE_TIMEOUT_TOO_LARGE`). The schedule timeout exceeds the allowed maximum.

## ScriptArrayTooLarge
Code `400-30` (`SCRIPT_ARRAY_TOO_LARGE`). A script array exceeds the maximum length.

## SchemaPatternTooLong
Code `400-31` (`SCHEMA_PATTERN_TOO_LONG`). A schema regular expression exceeds the maximum length.

## TooManyTriggers
Code `400-32` (`TOO_MANY_TRIGGERS`). The collection has the maximum number of triggers.

## TooManySchedulesForUser
Code `400-33` (`TOO_MANY_SCHEDULES_FOR_USER`). The user has the maximum number of schedules.

## TooManyProcedures
Code `400-34` (`TOO_MANY_PROCEDURES`). The project has the maximum number of procedures.

## ScheduleIntervalTooSmall
Code `400-35` (`SCHEDULE_INTERVAL_TOO_SMALL`). The schedule interval is below the allowed minimum.

## AggregateResultTooLarge
Code `400-36` (`AGGREGATE_RESULT_TOO_LARGE`). The aggregation result exceeds the maximum result size.

## ListenRequestTooLarge
Code `400-37` (`LISTEN_REQUEST_TOO_LARGE`). The listen request exceeds the maximum size a listen may retain.

## TooManyListensForUser
Code `400-38` (`TOO_MANY_LISTENS_FOR_USER`). The user has the maximum number of listen registrations.

## TooManySchemaPatterns
Code `400-39` (`TOO_MANY_SCHEMA_PATTERNS`). The schema has more regular expressions than allowed.

## TooManyCollections
Code `400-40` (`TOO_MANY_COLLECTIONS`). The project has the maximum number of collections.

## TooManyProjects
Code `400-41` (`TOO_MANY_PROJECTS`). The server has the maximum number of projects.

## TooManyIndexes
Code `400-42` (`TOO_MANY_INDEXES`). The collection has the maximum number of indexes.

## InvalidRequest
Code `400-43` (`INVALID_REQUEST`). The request is not valid.

## TooManyDeleteMatches
Code `400-44` (`TOO_MANY_DELETE_MATCHES`). The delete condition matches more documents than allowed.

## TooManyUpdateMatches
Code `400-45` (`TOO_MANY_UPDATE_MATCHES`). The update condition matches more documents than allowed.

## InvalidEntrypoint
Code `400-46` (`INVALID_ENTRYPOINT`). The entrypoint definition is not valid.

## TooManyEntrypoints
Code `400-47` (`TOO_MANY_ENTRYPOINTS`). The project has the maximum number of entrypoints.

## EntrypointTimeoutTooLarge
Code `400-48` (`ENTRYPOINT_TIMEOUT_TOO_LARGE`). The entrypoint timeout exceeds the allowed maximum.

## InvalidMiddleware
Code `400-49` (`INVALID_MIDDLEWARE`). The middleware definition is not valid.

## TooManyMiddlewares
Code `400-50` (`TOO_MANY_MIDDLEWARES`). The project has the maximum number of middlewares.

## InvalidFilePath
Code `400-51` (`INVALID_FILE_PATH`). The file path is not valid.

## InvalidFileContent
Code `400-52` (`INVALID_FILE_CONTENT`). The file content or its encoding is not valid.

## InvalidStaticMount
Code `400-53` (`INVALID_STATIC_MOUNT`). The static mount definition is not valid.

## TooManyStaticMounts
Code `400-54` (`TOO_MANY_STATIC_MOUNTS`). The project has the maximum number of static mounts.

## DebugEvaluationFailed
Code `400-55` (`DEBUG_EVALUATION_FAILED`). The expression could not be evaluated.

## InvalidSharedModule
Code `400-56` (`INVALID_SHARED_MODULE`). The shared module definition is not valid.

## TooManySharedModules
Code `400-57` (`TOO_MANY_SHARED_MODULES`). The server has the maximum number of shared modules.

## InvalidResource
Code `400-58` (`INVALID_RESOURCE`). The resource definition is not valid.

## TooManyResources
Code `400-59` (`TOO_MANY_RESOURCES`). The project has the maximum number of resources.

## UpdateNotApplicable
Code `400-60` (`UPDATE_NOT_APPLICABLE`). The update can't be applied to a matching document.

## InvalidTextSearch
Code `400-61` (`INVALID_TEXT_SEARCH`). The REGEX pattern, its flags or the TEXT query is invalid.

## RegexStepBudgetExceeded
Code `400-62` (`REGEX_STEP_BUDGET_EXCEEDED`). A REGEX filter ran out of steps or stack depth on one value.

## InvalidProjectQuota
Code `400-63` (`INVALID_PROJECT_QUOTA`). A project quota is unknown, not a whole number or negative.

## MustAuthenticateFirst
Code `401-1` (`MUST_AUTHENTICATE_FIRST`). Must authenticate first.

## UserNoLongerExists
Code `401-2` (`USER_NO_LONGER_EXISTS`). User no longer exists.

## WrongCredentials
Code `401-3` (`WRONG_CREDENTIALS`). The user doesn't exist or the wrong credentials have been provided.

## TooManyFailedAttempts
Code `401-4` (`TOO_MANY_FAILED_ATTEMPTS`). Too many failed authentication attempts on this connection.

## NoPermissions
Code `403-1` (`NO_PERMISSIONS`). Action is forbidden, no permissions.

## ScriptsDisabled
Code `403-2` (`SCRIPTS_DISABLED`). Script execution is disabled on this server.

## SchedulesDisabled
Code `403-9` (`SCHEDULES_DISABLED`). Schedules are disabled on this server.

## FaultInjectionDisabled
Code `403-3` (`FAULT_INJECTION_DISABLED`). Fault injection is disabled on this server.

## ProcedureBoundByOtherDefiner
Code `403-4` (`PROCEDURE_BOUND_BY_OTHER_DEFINER`). Procedure is bound by a trigger, schedule, entrypoint, middleware or service that runs as another user.

## DefinitionOwnedByOtherDefiner
Code `403-5` (`DEFINITION_OWNED_BY_OTHER_DEFINER`). The trigger, schedule, entrypoint, middleware, static mount or service belongs to another user; only that user, a project owner or an admin may change it.

## SourceRequiresManage
Code `403-6` (`SOURCE_REQUIRES_MANAGE`). Sources, schedule args and resource values require script MANAGE.

## DebuggingDisabled
Code `403-7` (`DEBUGGING_DISABLED`). Script debugging is disabled on this server.

## QuotaAboveDefault
Code `403-8` (`QUOTA_ABOVE_DEFAULT`). Only an admin may set a project quota above the server default.

## UserNotFound
Code `404-1` (`USER_NOT_FOUND`). User not found.

## DocumentNotFound
Code `404-2` (`DOCUMENT_NOT_FOUND`). Document not found.

## NoResults
Code `404-3` (`NO_RESULTS`). No results.

## ProjectNotFound
Code `404-4` (`PROJECT_NOT_FOUND`). Project not found.

## NoUsersFound
Code `404-5` (`NO_USERS_FOUND`). No users found.

## IndexNotFound
Code `404-6` (`INDEX_NOT_FOUND`). No index registered for the specified field.

## ListenNotFound
Code `404-7` (`LISTEN_NOT_FOUND`). Listen registration not found.

## ProcedureNotFound
Code `404-8` (`PROCEDURE_NOT_FOUND`). Procedure not found.

## TriggerNotFound
Code `404-9` (`TRIGGER_NOT_FOUND`). Trigger not found.

## CollectionNotFound
Code `404-11` (`COLLECTION_NOT_FOUND`). Collection not found.

## SchemaNotFound
Code `404-12` (`SCHEMA_NOT_FOUND`). The collection has no schema.

## SnapshotNotFound
Code `404-13` (`SNAPSHOT_NOT_FOUND`). The snapshot does not exist: it was released or expired, or it belongs to another connection.

## FileNotFound
Code `404-14` (`FILE_NOT_FOUND`). No such file or directory.

## DebugSessionNotFound
Code `404-15` (`DEBUG_SESSION_NOT_FOUND`). No debug session with this id on this connection.

## ResourceNotFound
Code `404-16` (`RESOURCE_NOT_FOUND`). Resource not found.

## ScriptTimeout
Code `408-1` (`SCRIPT_TIMEOUT`). Script exceeded its time budget.

## ScriptCancelled
Code `408-2` (`SCRIPT_CANCELLED`). Script was cancelled.

## FaultNotReached
Code `408-3` (`FAULT_NOT_REACHED`). The armed fault point was not reached in time.

## AuthenticationTimeout
Code `408-4` (`AUTHENTICATION_TIMEOUT`). The connection did not authenticate in time.

## TransactionTooOld
Code `408-5` (`TRANSACTION_TOO_OLD`). The transaction was rolled back after reaching its maximum age.

## AggregateTimeout
Code `408-6` (`AGGREGATE_TIMEOUT`). The aggregation exceeded its time budget.

## UserAlreadyExists
Code `409-1` (`USER_ALREADY_EXISTS`). User already exists.

## ProjectAlreadyExists
Code `409-2` (`PROJECT_ALREADY_EXISTS`). Project already exists.

## TransactionAlreadyActive
Code `409-3` (`TRANSACTION_ALREADY_ACTIVE`). A transaction is already in progress for this connection.

## NoActiveTransaction
Code `409-4` (`NO_ACTIVE_TRANSACTION`). No active transaction for this connection.

## TransactionLockTimeout
Code `409-5` (`TRANSACTION_LOCK_TIMEOUT`). Could not acquire the collection lock in time; transaction aborted.

## OperationNotAllowedInTransaction
Code `409-6` (`OPERATION_NOT_ALLOWED_IN_TRANSACTION`). Operation not allowed while a transaction is open.

## TransactionAborted
Code `409-7` (`TRANSACTION_ABORTED`). Transaction aborted: a participant could not prepare.

## DefinitionVersionConflict
Code `409-8` (`DEFINITION_VERSION_CONFLICT`). The definition was modified by someone else.

## TransactionNotUsable
Code `409-9` (`TRANSACTION_NOT_USABLE`). The transaction was aborted and must be rolled back before continuing.

## TransactionIndeterminate
Code `409-10` (`TRANSACTION_INDETERMINATE`). The transaction's outcome is indeterminate: part of it did not apply and recovery will re-drive it.

## NameCollidesOnDisk
Code `409-11` (`NAME_COLLIDES_ON_DISK`). A name that differs only by case already exists and would share storage with it.

## TransactionPreviousUnresolved
Code `409-12` (`TRANSACTION_PREVIOUS_UNRESOLVED`). A previous transaction on this connection is still being resolved on a participant; retry once it finishes.

## TransactionSliceLost
Code `409-13` (`TRANSACTION_SLICE_LOST`). A participant no longer holds this transaction's buffered writes (it restarted or reaped the session); roll back and retry.

## TransactionAlreadyCommitted
Code `409-14` (`TRANSACTION_ALREADY_COMMITTED`). The transaction already committed on its owner; it can no longer be rolled back.

## PrimaryKeyRebuildRefused
Code `409-15` (`PRIMARY_KEY_REBUILD_REFUSED`). The primary-key index cannot be rebuilt from the page files.

## TransactionIdleTimeout
Code `409-16` (`TRANSACTION_IDLE_TIMEOUT`). The transaction was rolled back after being idle too long.

## SnapshotAborted
Code `409-17` (`SNAPSHOT_ABORTED`). The snapshot was aborted and holds nothing any more; start a new one.

## DocumentAlreadyExists
Code `409-18` (`DOCUMENT_ALREADY_EXISTS`). A document with this _id already exists.

## EntrypointRouteConflict
Code `409-19` (`ENTRYPOINT_ROUTE_CONFLICT`). Another entrypoint of the project already serves this method and path.

## FileAlreadyExists
Code `409-20` (`FILE_ALREADY_EXISTS`). The file or directory already exists.

## FileKindMismatch
Code `409-21` (`FILE_KIND_MISMATCH`). A directory is where a file is expected, or a file where a directory is.

## DirectoryNotEmpty
Code `409-22` (`DIRECTORY_NOT_EMPTY`). The directory is not empty.

## FileVersionConflict
Code `409-23` (`FILE_VERSION_CONFLICT`). The file was changed by someone else.

## StaticMountPrefixConflict
Code `409-24` (`STATIC_MOUNT_PREFIX_CONFLICT`). Another static mount of the project already serves this path prefix.

## DebugRunNotPaused
Code `409-25` (`DEBUG_RUN_NOT_PAUSED`). The run is not paused in this debug session.

## DuplicateKey
Code `409-26` (`DUPLICATE_KEY`). Another document already has this value in a unique index.

## ListenEnded
Code `410-1` (`LISTEN_ENDED`). The listen ended.

## DebugSessionEnded
Code `410-2` (`DEBUG_SESSION_ENDED`). The debug session ended.

## OutboundBacklog
Code `413-1` (`OUTBOUND_BACKLOG`). The connection's outbound buffer overflowed.

## FileTooLarge
Code `413-2` (`FILE_TOO_LARGE`). The file would exceed the maximum file size.

## ProjectFileQuotaExceeded
Code `413-3` (`PROJECT_FILE_QUOTA_EXCEEDED`). The project's files would exceed their quota.

## ProjectDataQuotaExceeded
Code `413-4` (`PROJECT_DATA_QUOTA_EXCEEDED`). The project's documents are at their data quota.

## NotCollectionOwner
Code `421-1` (`NOT_COLLECTION_OWNER`). This node is not the owner of the target collection.

## TransactionReadSpansNodes
Code `421-3` (`TRANSACTION_READ_SPANS_NODES`). This read joins collections the transaction wrote on different nodes.

## ErrorAuthenticating
Code `500-1` (`ERROR_AUTHENTICATING`). Error authenticating.

## ErrorCreatingUser
Code `500-2` (`ERROR_CREATING_USER`). Error creating the user.

## ErrorDeletingUser
Code `500-3` (`ERROR_DELETING_USER`). Error deleting the user.

## ErrorSettingPassword
Code `500-4` (`ERROR_SETTING_PASSWORD`). Error setting the password.

## ErrorChangingPermissions
Code `500-5` (`ERROR_CHANGING_PERMISSIONS`). Error changing the permissions.

## ErrorSavingDocuments
Code `500-6` (`ERROR_SAVING_DOCUMENTS`). Error saving the documents.

## ErrorSavingDocument
Code `500-7` (`ERROR_SAVING_DOCUMENT`). Error saving the document.

## ErrorFindingDocument
Code `500-8` (`ERROR_FINDING_DOCUMENT`). Error finding the document.

## ErrorAggregating
Code `500-9` (`ERROR_AGGREGATING`). Error processing the aggregation.

## ErrorDeletingDocument
Code `500-10` (`ERROR_DELETING_DOCUMENT`). Error deleting the document.

## ErrorCreatingProject
Code `500-11` (`ERROR_CREATING_PROJECT`). Error creating the project.

## ErrorSettingProjectOwners
Code `500-12` (`ERROR_SETTING_PROJECT_OWNERS`). Error setting the project owners.

## ErrorDroppingProject
Code `500-13` (`ERROR_DROPPING_PROJECT`). Error dropping the project.

## ErrorListingProjects
Code `500-14` (`ERROR_LISTING_PROJECTS`). Error listing the projects.

## ErrorCreatingCollection
Code `500-15` (`ERROR_CREATING_COLLECTION`). Error creating the collection.

## ErrorDroppingCollection
Code `500-16` (`ERROR_DROPPING_COLLECTION`). Error dropping the collection.

## ErrorListingCollections
Code `500-17` (`ERROR_LISTING_COLLECTIONS`). Error listing the collections.

## ErrorCreatingIndex
Code `500-18` (`ERROR_CREATING_INDEX`). Error creating the index.

## ErrorListingUsers
Code `500-19` (`ERROR_LISTING_USERS`). Error listing the users.

## ErrorDroppingIndex
Code `500-20` (`ERROR_DROPPING_INDEX`). Error dropping the index.

## ErrorReindexing
Code `500-21` (`ERROR_REINDEXING`). Error reindexing the collection.

## ErrorGatheringProjectStats
Code `500-22` (`ERROR_GATHERING_PROJECT_STATS`). Error gathering the project stats.

## ErrorListening
Code `500-23` (`ERROR_LISTENING`). Error processing the listen operation.

## ErrorProcessingTransaction
Code `500-24` (`ERROR_PROCESSING_TRANSACTION`). Error processing the transaction operation.

## ErrorSavingSchema
Code `500-25` (`ERROR_SAVING_SCHEMA`). Error saving the schema.

## ErrorDeletingSchema
Code `500-26` (`ERROR_DELETING_SCHEMA`). Error deleting the schema.

## ErrorSavingProcedure
Code `500-27` (`ERROR_SAVING_PROCEDURE`). Error saving the procedure.

## ErrorDeletingProcedure
Code `500-28` (`ERROR_DELETING_PROCEDURE`). Error deleting the procedure.

## ErrorSavingTrigger
Code `500-29` (`ERROR_SAVING_TRIGGER`). Error saving the trigger.

## ErrorDeletingTrigger
Code `500-30` (`ERROR_DELETING_TRIGGER`). Error deleting the trigger.

## ErrorSavingSchedule
Code `500-31` (`ERROR_SAVING_SCHEDULE`). Error saving the schedule.

## ErrorDeletingSchedule
Code `500-32` (`ERROR_DELETING_SCHEDULE`). Error deleting the schedule.

## TransactionHalfApplied
Code `500-33` (`TRANSACTION_HALF_APPLIED`). A committed transaction could not be fully applied; its collections are fenced until it is finished.

## WriteLoggedNotApplied
Code `500-34` (`WRITE_LOGGED_NOT_APPLIED`). The write was logged durably but could not be applied; it is applied before the collection is next used, or at the next startup, so it may already have taken effect.

## ErrorGatheringServerInfo
Code `500-35` (`ERROR_GATHERING_SERVER_INFO`). Error gathering the server info.

## ErrorStartingSnapshot
Code `500-36` (`ERROR_STARTING_SNAPSHOT`). Error starting the snapshot.

## ErrorReadingSnapshot
Code `500-37` (`ERROR_READING_SNAPSHOT`). Error reading the snapshot.

## ErrorSavingEntrypoint
Code `500-38` (`ERROR_SAVING_ENTRYPOINT`). Error saving the entrypoint.

## ErrorDeletingEntrypoint
Code `500-39` (`ERROR_DELETING_ENTRYPOINT`). Error deleting the entrypoint.

## ErrorSavingMiddleware
Code `500-40` (`ERROR_SAVING_MIDDLEWARE`). Error saving the middleware.

## ErrorDeletingMiddleware
Code `500-41` (`ERROR_DELETING_MIDDLEWARE`). Error deleting the middleware.

## FileApplyPending
Code `500-42` (`FILE_APPLY_PENDING`). The file change was committed but could not be applied yet; it is applied on the next access to the project's files, or at the next startup.

## ErrorAccessingFiles
Code `500-43` (`ERROR_ACCESSING_FILES`). Error accessing the project's files.

## ErrorSavingStaticMount
Code `500-44` (`ERROR_SAVING_STATIC_MOUNT`). Error saving the static mount.

## ErrorDeletingStaticMount
Code `500-45` (`ERROR_DELETING_STATIC_MOUNT`). Error deleting the static mount.

## ErrorSavingSharedModule
Code `500-46` (`ERROR_SAVING_SHARED_MODULE`). Error saving the shared module.

## ErrorDeletingSharedModule
Code `500-47` (`ERROR_DELETING_SHARED_MODULE`). Error deleting the shared module.

## ErrorSavingResource
Code `500-48` (`ERROR_SAVING_RESOURCE`). Error saving the resource.

## ErrorDeletingResource
Code `500-49` (`ERROR_DELETING_RESOURCE`). Error deleting the resource.

## ErrorSettingProjectQuotas
Code `500-50` (`ERROR_SETTING_PROJECT_QUOTAS`). Error setting the project quotas.

## ErrorListingProcedures
Code `500-51` (`ERROR_LISTING_PROCEDURES`). Error listing the procedures.

## ErrorListingTriggers
Code `500-52` (`ERROR_LISTING_TRIGGERS`). Error listing the triggers.

## ErrorListingSchedules
Code `500-53` (`ERROR_LISTING_SCHEDULES`). Error listing the schedules.

## ErrorListingEntrypoints
Code `500-54` (`ERROR_LISTING_ENTRYPOINTS`). Error listing the entrypoints.

## ErrorListingMiddlewares
Code `500-55` (`ERROR_LISTING_MIDDLEWARES`). Error listing the middlewares.

## ErrorListingStaticMounts
Code `500-56` (`ERROR_LISTING_STATIC_MOUNTS`). Error listing the static mounts.

## ErrorListingSharedModules
Code `500-57` (`ERROR_LISTING_SHARED_MODULES`). Error listing the shared modules.

## ErrorListingResources
Code `500-58` (`ERROR_LISTING_RESOURCES`). Error listing the resources.

## ErrorGettingSchema
Code `500-59` (`ERROR_GETTING_SCHEMA`). Error getting the schema.

## ErrorCallingProcedure
Code `500-60` (`ERROR_CALLING_PROCEDURE`). Error calling the procedure.

## InternalError
Code `500-61` (`INTERNAL_ERROR`). The server failed unexpectedly while handling the request.

## ErrorListingScriptRuns
Code `500-62` (`ERROR_LISTING_SCRIPT_RUNS`). Error listing the script runs.

## ErrorCancellingScriptRun
Code `500-63` (`ERROR_CANCELLING_SCRIPT_RUN`). Error cancelling the script run.

## ErrorListingTriggerRuns
Code `500-64` (`ERROR_LISTING_TRIGGER_RUNS`). Error listing the trigger runs.

## ErrorResolvingTriggerRun
Code `500-65` (`ERROR_RESOLVING_TRIGGER_RUN`). Error resolving the trigger run.

## ErrorProcessingDebugOperation
Code `500-66` (`ERROR_PROCESSING_DEBUG_OPERATION`). Error processing the debug operation.

## TooManyConnections
Code `503-1` (`TOO_MANY_CONNECTIONS`). Max number of connections reached.

## NoQuorum
Code `503-2` (`NO_QUORUM`). Cluster does not have a write quorum. Safe to retry.

## ReplicationTimeout
Code `503-3` (`REPLICATION_TIMEOUT`). Timed out waiting for the replication quorum.

## OwnerUnreachable
Code `503-4` (`OWNER_UNREACHABLE`). The collection's owner node is unreachable. Safe to retry.

## AdminSyncing
Code `503-5` (`ADMIN_SYNCING`). Admin coordinator is synchronizing, retry shortly. Safe to retry.

## TooManyRunningScripts
Code `503-6` (`TOO_MANY_RUNNING_SCRIPTS`). Too many scripts running, retry shortly.

## ScriptOutcomeUnknown
Code `503-7` (`SCRIPT_OUTCOME_UNKNOWN`). The node the script was placed on did not report an outcome; it was not run again in case it already had.

## WriteOutcomeUnknown
Code `503-8` (`WRITE_OUTCOME_UNKNOWN`). The collection's owner did not report an outcome; the write may already have been applied, so retrying is only safe for an idempotent write.

## AdminCoordinatorUnavailable
Code `503-9` (`ADMIN_COORDINATOR_UNAVAILABLE`). The admin coordinator could not be resolved, retry shortly. Safe to retry.

## SchemaUnavailable
Code `503-11` (`SCHEMA_UNAVAILABLE`). The collection's schema could not be read, so the write cannot be validated; retry shortly.

## CollectionNotReady
Code `503-10` (`COLLECTION_NOT_READY`). The collection has not reached this node yet, retry shortly. Safe to retry.

## ServerShuttingDown
Code `503-13` (`SERVER_SHUTTING_DOWN`). The server is shutting down, retry against another node or later.

## TooManyUnauthenticatedConnections
Code `503-14` (`TOO_MANY_UNAUTHENTICATED_CONNECTIONS`). Too many unauthenticated connections from this address.

## ListenBudgetExhausted
Code `503-15` (`LISTEN_BUDGET_EXHAUSTED`). The server holds the maximum bytes of listen registrations, retry later.

## BackgroundBacklog
Code `503-16` (`BACKGROUND_BACKLOG`). The background index queue is full and nothing was written; retry shortly. Safe to retry.

## ResponseBudgetExhausted
Code `503-17` (`RESPONSE_BUDGET_EXHAUSTED`). The server holds the maximum bytes of unsent responses; retry shortly. Safe to retry.

## CollectionFenced
Code `503-18` (`COLLECTION_FENCED`). The collection is held by a committed transaction that has not finished applying; retry shortly. Safe to retry.

## WritesNotApplied
Code `503-19` (`WRITES_NOT_APPLIED`). The collection holds logged writes that could not be applied yet, so it cannot be read consistently; retry shortly. Safe to retry.

## AggregateBudgetExhausted
Code `503-20` (`AGGREGATE_BUDGET_EXHAUSTED`). The server holds the maximum bytes of running aggregations; retry shortly. Safe to retry.

## TransactionBudgetExhausted
Code `503-21` (`TRANSACTION_BUDGET_EXHAUSTED`). The server holds the maximum bytes of buffered transactions; the write was not buffered, retry shortly. Safe to retry.

## TooManySnapshots
Code `503-22` (`TOO_MANY_SNAPSHOTS`). The server holds the maximum number of open snapshots; retry shortly. Safe to retry.

## TooManyDebugSessions
Code `503-23` (`TOO_MANY_DEBUG_SESSIONS`). The server holds the maximum number of debug sessions; retry shortly. Safe to retry.

## TooManyServices
Code `503-24` (`TOO_MANY_SERVICES`). The node runs the maximum number of services; retry shortly.

## ProjectServiceQuotaExceeded
Code `503-25` (`PROJECT_SERVICE_QUOTA_EXCEEDED`). The project runs the maximum number of services or service memory on this node; retry shortly.

## Of(string)
Looks a code up in the catalogue.

@param rawCode the code such as `409-2`, or null
@returns the entry, or null when the code is not in the catalogue

## All
Every entry of the catalogue.

## Code
The code, such as `409-2`.

## IsRetryable
Whether the server marks a request refused with this code as safe to send again. The `RetryPolicy` retries only these.

## Message
The server's default message for the code, or null when it has none.

## Name
The code's name in the catalogue, such as `PROJECT_ALREADY_EXISTS`.

## Status
The status the server puts on a reply with this code.
