The server's error codes, `NNN-N`: the range is HTTP-like (4xx client, 5xx server, 503 temporarily
unavailable) and the number is sequential.

## VALIDATION_ERROR

`400-1`.

## DOCUMENT_TOO_LARGE

`400-2`: Document size exceeds maximum allowed size.

## DUPLICATE_ID

`400-3`: Duplicate _id in bulk save request.

## CANNOT_DELETE_LAST_ADMIN

`400-4`: Cannot delete the last admin user.

## CANNOT_DEMOTE_LAST_ADMIN

`400-5`: Cannot demote the last admin user.

## CURRENT_PASSWORD_INCORRECT

`400-6`: Current password is incorrect.

## SCHEMA_VALIDATION_FAILED

`400-7`: Document does not comply with the collection schema.

## INVALID_SCHEMA

`400-8`: The provided JSON schema is not valid.

## SCRIPT_FAILED

`400-9`: Script execution failed.

## SCRIPT_TOO_LARGE

`400-10`: Script exceeds the maximum allowed size.

## SCRIPT_LIMIT_EXCEEDED

`400-11`: Script exceeded a sandbox limit.

## SCRIPT_MEMORY_EXCEEDED

`400-12`: Script exceeded its memory budget.

## INVALID_SOURCE

`400-13`: The script source could not be parsed.

## INVALID_TRIGGER

`400-14`: The trigger definition is not valid.

## SCRIPT_RESULT_TOO_LARGE

`400-15`: Script result exceeds the maximum allowed size.

## INVALID_SCHEDULE

`400-16`: The schedule definition is not valid.

## TOO_MANY_SCHEDULES

`400-17`: The project has the maximum number of schedules.

## IMPORT_NOT_FOUND

`400-18`: The source imports a procedure or shared module that does not exist.

## SCRIPT_NOT_ALLOWED_IN_LISTEN

`400-19`: A SCRIPT operator is not allowed in a LISTEN pipeline.

## SCRIPT_RESULT_PENDING

`400-20`: The script's result promise never settled.

## BEFORE_TRIGGER_REJECTED

`400-21`: A before trigger rejected this write.

## REQUEST_TOO_LARGE

`400-22`: The request exceeds the maximum allowed size.

## SCHEMA_VALIDATION_STEP_BUDGET_EXCEEDED

`400-23`: Schema validation exceeded its step budget.

## SCHEMA_TOO_COMPLEX

`400-24`: The schema expands past the complexity limit.

## TOO_MANY_LISTENS

`400-25`: Too many listen registrations.

## TRANSACTION_TOO_LARGE

`400-26`: The transaction would exceed its size limit.

## TOO_MANY_FILTER_OPERANDS

`400-27`: The filter has more operands than allowed.

## MAP_RESULT_TOO_LARGE

`400-28`: A MAP result exceeds the maximum document size.

## SCHEDULE_TIMEOUT_TOO_LARGE

`400-29`: The schedule timeout exceeds the allowed maximum.

## SCRIPT_ARRAY_TOO_LARGE

`400-30`: A script array exceeds the maximum length.

## SCHEMA_PATTERN_TOO_LONG

`400-31`: A schema regular expression exceeds the maximum length.

## TOO_MANY_TRIGGERS

`400-32`: The collection has the maximum number of triggers.

## TOO_MANY_SCHEDULES_FOR_USER

`400-33`: The user has the maximum number of schedules.

## TOO_MANY_PROCEDURES

`400-34`: The project has the maximum number of procedures.

## SCHEDULE_INTERVAL_TOO_SMALL

`400-35`: The schedule interval is below the allowed minimum.

## AGGREGATE_RESULT_TOO_LARGE

`400-36`: The aggregation result exceeds the maximum result size.

## LISTEN_REQUEST_TOO_LARGE

`400-37`: The listen request exceeds the maximum size a listen may retain.

## TOO_MANY_LISTENS_FOR_USER

`400-38`: The user has the maximum number of listen registrations.

## TOO_MANY_SCHEMA_PATTERNS

`400-39`: The schema has more regular expressions than allowed.

## TOO_MANY_COLLECTIONS

`400-40`: The project has the maximum number of collections.

## TOO_MANY_PROJECTS

`400-41`: The server has the maximum number of projects.

## TOO_MANY_INDEXES

`400-42`: The collection has the maximum number of indexes.

## INVALID_REQUEST

`400-43`: The request is not valid.

## TOO_MANY_DELETE_MATCHES

`400-44`: The delete condition matches more documents than allowed.

## TOO_MANY_UPDATE_MATCHES

`400-45`: The update condition matches more documents than allowed.

## INVALID_ENTRYPOINT

`400-46`: The entrypoint definition is not valid.

## TOO_MANY_ENTRYPOINTS

`400-47`: The project has the maximum number of entrypoints.

## ENTRYPOINT_TIMEOUT_TOO_LARGE

`400-48`: The entrypoint timeout exceeds the allowed maximum.

## INVALID_MIDDLEWARE

`400-49`: The middleware definition is not valid.

## TOO_MANY_MIDDLEWARES

`400-50`: The project has the maximum number of middlewares.

## INVALID_FILE_PATH

`400-51`: The file path is not valid.

## INVALID_FILE_CONTENT

`400-52`: The file content or its encoding is not valid.

## INVALID_STATIC_MOUNT

`400-53`: The static mount definition is not valid.

## TOO_MANY_STATIC_MOUNTS

`400-54`: The project has the maximum number of static mounts.

## DEBUG_EVALUATION_FAILED

`400-55`: The expression could not be evaluated.

## INVALID_SHARED_MODULE

`400-56`: The shared module definition is not valid.

## TOO_MANY_SHARED_MODULES

`400-57`: The server has the maximum number of shared modules.

## INVALID_RESOURCE

`400-58`: The resource definition is not valid.

## TOO_MANY_RESOURCES

`400-59`: The project has the maximum number of resources.

## UPDATE_NOT_APPLICABLE

`400-60`: The update can't be applied to a matching document.

## INVALID_TEXT_SEARCH

`400-61`: The REGEX pattern, its flags or the TEXT query is invalid.

## REGEX_STEP_BUDGET_EXCEEDED

`400-62`: A REGEX filter ran out of steps or stack depth on one value.

## INVALID_PROJECT_QUOTA

`400-63`: A project quota is unknown, not a whole number or negative.

## MUST_AUTHENTICATE_FIRST

`401-1`: Must authenticate first.

## USER_NO_LONGER_EXISTS

`401-2`: User no longer exists.

## WRONG_CREDENTIALS

`401-3`: The user doesn't exist or the wrong credentials have been provided.

## TOO_MANY_FAILED_ATTEMPTS

`401-4`: Too many failed authentication attempts on this connection.

## NO_PERMISSIONS

`403-1`: Action is forbidden, no permissions.

## SCRIPTS_DISABLED

`403-2`: Script execution is disabled on this server.

## SCHEDULES_DISABLED

`403-9`: Schedules are disabled on this server.

## FAULT_INJECTION_DISABLED

`403-3`: Fault injection is disabled on this server.

## PROCEDURE_BOUND_BY_OTHER_DEFINER

`403-4`: Procedure is bound by a trigger, schedule, entrypoint, middleware or service that runs as another user.

## DEFINITION_OWNED_BY_OTHER_DEFINER

`403-5`: The trigger, schedule, entrypoint, middleware, static mount or service belongs to another user; only that user, a project owner or an admin may change it.

## SOURCE_REQUIRES_MANAGE

`403-6`: Sources, schedule args and resource values require script MANAGE.

## DEBUGGING_DISABLED

`403-7`: Script debugging is disabled on this server.

## QUOTA_ABOVE_DEFAULT

`403-8`: Only an admin may set a project quota above the server default.

## USER_NOT_FOUND

`404-1`: User not found.

## DOCUMENT_NOT_FOUND

`404-2`: Document not found.

## NO_RESULTS

`404-3`: No results.

## PROJECT_NOT_FOUND

`404-4`: Project not found.

## NO_USERS_FOUND

`404-5`: No users found.

## INDEX_NOT_FOUND

`404-6`: No index registered for the specified field.

## LISTEN_NOT_FOUND

`404-7`: Listen registration not found.

## PROCEDURE_NOT_FOUND

`404-8`: Procedure not found.

## TRIGGER_NOT_FOUND

`404-9`: Trigger not found.

## COLLECTION_NOT_FOUND

`404-11`: Collection not found.

## SCHEMA_NOT_FOUND

`404-12`: The collection has no schema.

## SNAPSHOT_NOT_FOUND

`404-13`: The snapshot does not exist: it was released or expired, or it belongs to another connection.

## FILE_NOT_FOUND

`404-14`: No such file or directory.

## DEBUG_SESSION_NOT_FOUND

`404-15`: No debug session with this id on this connection.

## RESOURCE_NOT_FOUND

`404-16`: Resource not found.

## SCRIPT_TIMEOUT

`408-1`: Script exceeded its time budget.

## SCRIPT_CANCELLED

`408-2`: Script was cancelled.

## FAULT_NOT_REACHED

`408-3`: The armed fault point was not reached in time.

## AUTHENTICATION_TIMEOUT

`408-4`: The connection did not authenticate in time.

## TRANSACTION_TOO_OLD

`408-5`: The transaction was rolled back after reaching its maximum age.

## AGGREGATE_TIMEOUT

`408-6`: The aggregation exceeded its time budget.

## USER_ALREADY_EXISTS

`409-1`: User already exists.

## PROJECT_ALREADY_EXISTS

`409-2`: Project already exists.

## TRANSACTION_ALREADY_ACTIVE

`409-3`: A transaction is already in progress for this connection.

## NO_ACTIVE_TRANSACTION

`409-4`: No active transaction for this connection.

## TRANSACTION_LOCK_TIMEOUT

`409-5`: Could not acquire the collection lock in time; transaction aborted.

## OPERATION_NOT_ALLOWED_IN_TRANSACTION

`409-6`: Operation not allowed while a transaction is open.

## TRANSACTION_ABORTED

`409-7`: Transaction aborted: a participant could not prepare.

## DEFINITION_VERSION_CONFLICT

`409-8`: The definition was modified by someone else.

## TRANSACTION_NOT_USABLE

`409-9`: The transaction was aborted and must be rolled back before continuing.

## TRANSACTION_INDETERMINATE

`409-10`: The transaction's outcome is indeterminate: part of it did not apply and recovery will re-drive it.

## NAME_COLLIDES_ON_DISK

`409-11`: A name that differs only by case already exists and would share storage with it.

## TRANSACTION_PREVIOUS_UNRESOLVED

`409-12`: A previous transaction on this connection is still being resolved on a participant; retry once it finishes.

## TRANSACTION_SLICE_LOST

`409-13`: A participant no longer holds this transaction's buffered writes (it restarted or reaped the session); roll back and retry.

## TRANSACTION_ALREADY_COMMITTED

`409-14`: The transaction already committed on its owner; it can no longer be rolled back.

## PRIMARY_KEY_REBUILD_REFUSED

`409-15`: The primary-key index cannot be rebuilt from the page files.

## TRANSACTION_IDLE_TIMEOUT

`409-16`: The transaction was rolled back after being idle too long.

## SNAPSHOT_ABORTED

`409-17`: The snapshot was aborted and holds nothing any more; start a new one.

## DOCUMENT_ALREADY_EXISTS

`409-18`: A document with this _id already exists.

## ENTRYPOINT_ROUTE_CONFLICT

`409-19`: Another entrypoint of the project already serves this method and path.

## FILE_ALREADY_EXISTS

`409-20`: The file or directory already exists.

## FILE_KIND_MISMATCH

`409-21`: A directory is where a file is expected, or a file where a directory is.

## DIRECTORY_NOT_EMPTY

`409-22`: The directory is not empty.

## FILE_VERSION_CONFLICT

`409-23`: The file was changed by someone else.

## STATIC_MOUNT_PREFIX_CONFLICT

`409-24`: Another static mount of the project already serves this path prefix.

## DEBUG_RUN_NOT_PAUSED

`409-25`: The run is not paused in this debug session.

## DUPLICATE_KEY

`409-26`: Another document already has this value in a unique index.

## LISTEN_ENDED

`410-1`: The listen ended.

## DEBUG_SESSION_ENDED

`410-2`: The debug session ended.

## OUTBOUND_BACKLOG

`413-1`: The connection's outbound buffer overflowed.

## FILE_TOO_LARGE

`413-2`: The file would exceed the maximum file size.

## PROJECT_FILE_QUOTA_EXCEEDED

`413-3`: The project's files would exceed their quota.

## PROJECT_DATA_QUOTA_EXCEEDED

`413-4`: The project's documents are at their data quota.

## NOT_COLLECTION_OWNER

`421-1`: This node is not the owner of the target collection.

## TRANSACTION_READ_SPANS_NODES

`421-3`: This read joins collections the transaction wrote on different nodes.

## ERROR_AUTHENTICATING

`500-1`: Error authenticating.

## ERROR_CREATING_USER

`500-2`: Error creating the user.

## ERROR_DELETING_USER

`500-3`: Error deleting the user.

## ERROR_SETTING_PASSWORD

`500-4`: Error setting the password.

## ERROR_CHANGING_PERMISSIONS

`500-5`: Error changing the permissions.

## ERROR_SAVING_DOCUMENTS

`500-6`: Error saving the documents.

## ERROR_SAVING_DOCUMENT

`500-7`: Error saving the document.

## ERROR_FINDING_DOCUMENT

`500-8`: Error finding the document.

## ERROR_AGGREGATING

`500-9`: Error processing the aggregation.

## ERROR_DELETING_DOCUMENT

`500-10`: Error deleting the document.

## ERROR_CREATING_PROJECT

`500-11`: Error creating the project.

## ERROR_SETTING_PROJECT_OWNERS

`500-12`: Error setting the project owners.

## ERROR_DROPPING_PROJECT

`500-13`: Error dropping the project.

## ERROR_LISTING_PROJECTS

`500-14`: Error listing the projects.

## ERROR_CREATING_COLLECTION

`500-15`: Error creating the collection.

## ERROR_DROPPING_COLLECTION

`500-16`: Error dropping the collection.

## ERROR_LISTING_COLLECTIONS

`500-17`: Error listing the collections.

## ERROR_CREATING_INDEX

`500-18`: Error creating the index.

## ERROR_LISTING_USERS

`500-19`: Error listing the users.

## ERROR_DROPPING_INDEX

`500-20`: Error dropping the index.

## ERROR_REINDEXING

`500-21`: Error reindexing the collection.

## ERROR_GATHERING_PROJECT_STATS

`500-22`: Error gathering the project stats.

## ERROR_LISTENING

`500-23`: Error processing the listen operation.

## ERROR_PROCESSING_TRANSACTION

`500-24`: Error processing the transaction operation.

## ERROR_SAVING_SCHEMA

`500-25`: Error saving the schema.

## ERROR_DELETING_SCHEMA

`500-26`: Error deleting the schema.

## ERROR_SAVING_PROCEDURE

`500-27`: Error saving the procedure.

## ERROR_DELETING_PROCEDURE

`500-28`: Error deleting the procedure.

## ERROR_SAVING_TRIGGER

`500-29`: Error saving the trigger.

## ERROR_DELETING_TRIGGER

`500-30`: Error deleting the trigger.

## ERROR_SAVING_SCHEDULE

`500-31`: Error saving the schedule.

## ERROR_DELETING_SCHEDULE

`500-32`: Error deleting the schedule.

## TRANSACTION_HALF_APPLIED

`500-33`: A committed transaction could not be fully applied; its collections are fenced until it is finished.

## WRITE_LOGGED_NOT_APPLIED

`500-34`: The write was logged durably but could not be applied; it is applied before the collection is next used, or at the next startup, so it may already have taken effect.

## ERROR_GATHERING_SERVER_INFO

`500-35`: Error gathering the server info.

## ERROR_STARTING_SNAPSHOT

`500-36`: Error starting the snapshot.

## ERROR_READING_SNAPSHOT

`500-37`: Error reading the snapshot.

## ERROR_SAVING_ENTRYPOINT

`500-38`: Error saving the entrypoint.

## ERROR_DELETING_ENTRYPOINT

`500-39`: Error deleting the entrypoint.

## ERROR_SAVING_MIDDLEWARE

`500-40`: Error saving the middleware.

## ERROR_DELETING_MIDDLEWARE

`500-41`: Error deleting the middleware.

## FILE_APPLY_PENDING

`500-42`: The file change was committed but could not be applied yet; it is applied on the next access to the project's files, or at the next startup.

## ERROR_ACCESSING_FILES

`500-43`: Error accessing the project's files.

## ERROR_SAVING_STATIC_MOUNT

`500-44`: Error saving the static mount.

## ERROR_DELETING_STATIC_MOUNT

`500-45`: Error deleting the static mount.

## ERROR_SAVING_SHARED_MODULE

`500-46`: Error saving the shared module.

## ERROR_DELETING_SHARED_MODULE

`500-47`: Error deleting the shared module.

## ERROR_SAVING_RESOURCE

`500-48`: Error saving the resource.

## ERROR_DELETING_RESOURCE

`500-49`: Error deleting the resource.

## ERROR_SETTING_PROJECT_QUOTAS

`500-50`: Error setting the project quotas.

## ERROR_LISTING_PROCEDURES

`500-51`: Error listing the procedures.

## ERROR_LISTING_TRIGGERS

`500-52`: Error listing the triggers.

## ERROR_LISTING_SCHEDULES

`500-53`: Error listing the schedules.

## ERROR_LISTING_ENTRYPOINTS

`500-54`: Error listing the entrypoints.

## ERROR_LISTING_MIDDLEWARES

`500-55`: Error listing the middlewares.

## ERROR_LISTING_STATIC_MOUNTS

`500-56`: Error listing the static mounts.

## ERROR_LISTING_SHARED_MODULES

`500-57`: Error listing the shared modules.

## ERROR_LISTING_RESOURCES

`500-58`: Error listing the resources.

## ERROR_GETTING_SCHEMA

`500-59`: Error getting the schema.

## ERROR_CALLING_PROCEDURE

`500-60`: Error calling the procedure.

## INTERNAL_ERROR

`500-61`: The server failed unexpectedly while handling the request.

## ERROR_LISTING_SCRIPT_RUNS

`500-62`: Error listing the script runs.

## ERROR_CANCELLING_SCRIPT_RUN

`500-63`: Error cancelling the script run.

## ERROR_LISTING_TRIGGER_RUNS

`500-64`: Error listing the trigger runs.

## ERROR_RESOLVING_TRIGGER_RUN

`500-65`: Error resolving the trigger run.

## ERROR_PROCESSING_DEBUG_OPERATION

`500-66`: Error processing the debug operation.

## TOO_MANY_CONNECTIONS

`503-1`: Max number of connections reached.

## NO_QUORUM

`503-2`: Cluster does not have a write quorum. Retryable.

## REPLICATION_TIMEOUT

`503-3`: Timed out waiting for the replication quorum.

## OWNER_UNREACHABLE

`503-4`: The collection's owner node is unreachable. Retryable.

## ADMIN_SYNCING

`503-5`: Admin coordinator is synchronizing, retry shortly. Retryable.

## TOO_MANY_RUNNING_SCRIPTS

`503-6`: Too many scripts running, retry shortly.

## SCRIPT_OUTCOME_UNKNOWN

`503-7`: The node the script was placed on did not report an outcome; it was not run again in case it already had.

## WRITE_OUTCOME_UNKNOWN

`503-8`: The collection's owner did not report an outcome; the write may already have been applied, so retrying is only safe for an idempotent write.

## ADMIN_COORDINATOR_UNAVAILABLE

`503-9`: The admin coordinator could not be resolved, retry shortly. Retryable.

## SCHEMA_UNAVAILABLE

`503-11`: The collection's schema could not be read, so the write cannot be validated; retry shortly.

## COLLECTION_NOT_READY

`503-10`: The collection has not reached this node yet, retry shortly. Retryable.

## SERVER_SHUTTING_DOWN

`503-13`: The server is shutting down, retry against another node or later.

## TOO_MANY_UNAUTHENTICATED_CONNECTIONS

`503-14`: Too many unauthenticated connections from this address.

## LISTEN_BUDGET_EXHAUSTED

`503-15`: The server holds the maximum bytes of listen registrations, retry later.

## BACKGROUND_BACKLOG

`503-16`: The background index queue is full and nothing was written; retry shortly. Retryable.

## RESPONSE_BUDGET_EXHAUSTED

`503-17`: The server holds the maximum bytes of unsent responses; retry shortly. Retryable.

## COLLECTION_FENCED

`503-18`: The collection is held by a committed transaction that has not finished applying; retry shortly. Retryable.

## WRITES_NOT_APPLIED

`503-19`: The collection holds logged writes that could not be applied yet, so it cannot be read consistently; retry shortly. Retryable.

## AGGREGATE_BUDGET_EXHAUSTED

`503-20`: The server holds the maximum bytes of running aggregations; retry shortly. Retryable.

## TRANSACTION_BUDGET_EXHAUSTED

`503-21`: The server holds the maximum bytes of buffered transactions; the write was not buffered, retry shortly. Retryable.

## TOO_MANY_SNAPSHOTS

`503-22`: The server holds the maximum number of open snapshots; retry shortly. Retryable.

## TOO_MANY_DEBUG_SESSIONS

`503-23`: The server holds the maximum number of debug sessions; retry shortly. Retryable.

## TOO_MANY_SERVICES

`503-24`: The node runs the maximum number of services; retry shortly.

## PROJECT_SERVICE_QUOTA_EXCEEDED

`503-25`: The project runs the maximum number of services or service memory on this node; retry shortly. Not
retried by the client: the run may have written.

## code()

@return the code, `NNN-N`

## status()

@return the `status` sent with it

## isRetryable()

@return `true` when resending the request is always safe

## message()

@return the server's default message

## fromCode(String)

@param code a code, `NNN-N`
@return its constant, empty when unknown
