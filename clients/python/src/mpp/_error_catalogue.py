from enum import StrEnum


class ErrorCode(StrEnum):
    VALIDATION_ERROR = '400-1'
    DOCUMENT_TOO_LARGE = '400-2'
    DUPLICATE_ID = '400-3'
    CANNOT_DELETE_LAST_ADMIN = '400-4'
    CANNOT_DEMOTE_LAST_ADMIN = '400-5'
    CURRENT_PASSWORD_INCORRECT = '400-6'
    SCHEMA_VALIDATION_FAILED = '400-7'
    INVALID_SCHEMA = '400-8'
    SCRIPT_FAILED = '400-9'
    SCRIPT_TOO_LARGE = '400-10'
    SCRIPT_LIMIT_EXCEEDED = '400-11'
    SCRIPT_MEMORY_EXCEEDED = '400-12'
    INVALID_SOURCE = '400-13'
    INVALID_TRIGGER = '400-14'
    SCRIPT_RESULT_TOO_LARGE = '400-15'
    INVALID_SCHEDULE = '400-16'
    TOO_MANY_SCHEDULES = '400-17'
    IMPORT_NOT_FOUND = '400-18'
    SCRIPT_NOT_ALLOWED_IN_LISTEN = '400-19'
    SCRIPT_RESULT_PENDING = '400-20'
    BEFORE_TRIGGER_REJECTED = '400-21'
    REQUEST_TOO_LARGE = '400-22'
    SCHEMA_VALIDATION_STEP_BUDGET_EXCEEDED = '400-23'
    SCHEMA_TOO_COMPLEX = '400-24'
    TOO_MANY_LISTENS = '400-25'
    TRANSACTION_TOO_LARGE = '400-26'
    TOO_MANY_FILTER_OPERANDS = '400-27'
    MAP_RESULT_TOO_LARGE = '400-28'
    SCHEDULE_TIMEOUT_TOO_LARGE = '400-29'
    SCRIPT_ARRAY_TOO_LARGE = '400-30'
    SCHEMA_PATTERN_TOO_LONG = '400-31'
    TOO_MANY_TRIGGERS = '400-32'
    TOO_MANY_SCHEDULES_FOR_USER = '400-33'
    TOO_MANY_PROCEDURES = '400-34'
    SCHEDULE_INTERVAL_TOO_SMALL = '400-35'
    AGGREGATE_RESULT_TOO_LARGE = '400-36'
    LISTEN_REQUEST_TOO_LARGE = '400-37'
    TOO_MANY_LISTENS_FOR_USER = '400-38'
    TOO_MANY_SCHEMA_PATTERNS = '400-39'
    TOO_MANY_COLLECTIONS = '400-40'
    TOO_MANY_PROJECTS = '400-41'
    TOO_MANY_INDEXES = '400-42'
    INVALID_REQUEST = '400-43'
    TOO_MANY_DELETE_MATCHES = '400-44'
    TOO_MANY_UPDATE_MATCHES = '400-45'
    INVALID_ENTRYPOINT = '400-46'
    TOO_MANY_ENTRYPOINTS = '400-47'
    ENTRYPOINT_TIMEOUT_TOO_LARGE = '400-48'
    INVALID_MIDDLEWARE = '400-49'
    TOO_MANY_MIDDLEWARES = '400-50'
    INVALID_FILE_PATH = '400-51'
    INVALID_FILE_CONTENT = '400-52'
    INVALID_STATIC_MOUNT = '400-53'
    TOO_MANY_STATIC_MOUNTS = '400-54'
    DEBUG_EVALUATION_FAILED = '400-55'
    INVALID_SHARED_MODULE = '400-56'
    TOO_MANY_SHARED_MODULES = '400-57'
    INVALID_RESOURCE = '400-58'
    TOO_MANY_RESOURCES = '400-59'
    UPDATE_NOT_APPLICABLE = '400-60'
    INVALID_TEXT_SEARCH = '400-61'
    REGEX_STEP_BUDGET_EXCEEDED = '400-62'
    INVALID_PROJECT_QUOTA = '400-63'
    MUST_AUTHENTICATE_FIRST = '401-1'
    USER_NO_LONGER_EXISTS = '401-2'
    WRONG_CREDENTIALS = '401-3'
    TOO_MANY_FAILED_ATTEMPTS = '401-4'
    NO_PERMISSIONS = '403-1'
    SCRIPTS_DISABLED = '403-2'
    SCHEDULES_DISABLED = '403-9'
    FAULT_INJECTION_DISABLED = '403-3'
    PROCEDURE_BOUND_BY_OTHER_DEFINER = '403-4'
    DEFINITION_OWNED_BY_OTHER_DEFINER = '403-5'
    SOURCE_REQUIRES_MANAGE = '403-6'
    DEBUGGING_DISABLED = '403-7'
    QUOTA_ABOVE_DEFAULT = '403-8'
    USER_NOT_FOUND = '404-1'
    DOCUMENT_NOT_FOUND = '404-2'
    NO_RESULTS = '404-3'
    PROJECT_NOT_FOUND = '404-4'
    NO_USERS_FOUND = '404-5'
    INDEX_NOT_FOUND = '404-6'
    LISTEN_NOT_FOUND = '404-7'
    PROCEDURE_NOT_FOUND = '404-8'
    TRIGGER_NOT_FOUND = '404-9'
    COLLECTION_NOT_FOUND = '404-11'
    SCHEMA_NOT_FOUND = '404-12'
    SNAPSHOT_NOT_FOUND = '404-13'
    FILE_NOT_FOUND = '404-14'
    DEBUG_SESSION_NOT_FOUND = '404-15'
    RESOURCE_NOT_FOUND = '404-16'
    SCRIPT_TIMEOUT = '408-1'
    SCRIPT_CANCELLED = '408-2'
    FAULT_NOT_REACHED = '408-3'
    AUTHENTICATION_TIMEOUT = '408-4'
    TRANSACTION_TOO_OLD = '408-5'
    AGGREGATE_TIMEOUT = '408-6'
    USER_ALREADY_EXISTS = '409-1'
    PROJECT_ALREADY_EXISTS = '409-2'
    TRANSACTION_ALREADY_ACTIVE = '409-3'
    NO_ACTIVE_TRANSACTION = '409-4'
    TRANSACTION_LOCK_TIMEOUT = '409-5'
    OPERATION_NOT_ALLOWED_IN_TRANSACTION = '409-6'
    TRANSACTION_ABORTED = '409-7'
    DEFINITION_VERSION_CONFLICT = '409-8'
    TRANSACTION_NOT_USABLE = '409-9'
    TRANSACTION_INDETERMINATE = '409-10'
    NAME_COLLIDES_ON_DISK = '409-11'
    TRANSACTION_PREVIOUS_UNRESOLVED = '409-12'
    TRANSACTION_SLICE_LOST = '409-13'
    TRANSACTION_ALREADY_COMMITTED = '409-14'
    PRIMARY_KEY_REBUILD_REFUSED = '409-15'
    TRANSACTION_IDLE_TIMEOUT = '409-16'
    SNAPSHOT_ABORTED = '409-17'
    DOCUMENT_ALREADY_EXISTS = '409-18'
    ENTRYPOINT_ROUTE_CONFLICT = '409-19'
    FILE_ALREADY_EXISTS = '409-20'
    FILE_KIND_MISMATCH = '409-21'
    DIRECTORY_NOT_EMPTY = '409-22'
    FILE_VERSION_CONFLICT = '409-23'
    STATIC_MOUNT_PREFIX_CONFLICT = '409-24'
    DEBUG_RUN_NOT_PAUSED = '409-25'
    DUPLICATE_KEY = '409-26'
    LISTEN_ENDED = '410-1'
    DEBUG_SESSION_ENDED = '410-2'
    OUTBOUND_BACKLOG = '413-1'
    FILE_TOO_LARGE = '413-2'
    PROJECT_FILE_QUOTA_EXCEEDED = '413-3'
    PROJECT_DATA_QUOTA_EXCEEDED = '413-4'
    NOT_COLLECTION_OWNER = '421-1'
    TRANSACTION_READ_SPANS_NODES = '421-3'
    ERROR_AUTHENTICATING = '500-1'
    ERROR_CREATING_USER = '500-2'
    ERROR_DELETING_USER = '500-3'
    ERROR_SETTING_PASSWORD = '500-4'
    ERROR_CHANGING_PERMISSIONS = '500-5'
    ERROR_SAVING_DOCUMENTS = '500-6'
    ERROR_SAVING_DOCUMENT = '500-7'
    ERROR_FINDING_DOCUMENT = '500-8'
    ERROR_AGGREGATING = '500-9'
    ERROR_DELETING_DOCUMENT = '500-10'
    ERROR_CREATING_PROJECT = '500-11'
    ERROR_SETTING_PROJECT_OWNERS = '500-12'
    ERROR_DROPPING_PROJECT = '500-13'
    ERROR_LISTING_PROJECTS = '500-14'
    ERROR_CREATING_COLLECTION = '500-15'
    ERROR_DROPPING_COLLECTION = '500-16'
    ERROR_LISTING_COLLECTIONS = '500-17'
    ERROR_CREATING_INDEX = '500-18'
    ERROR_LISTING_USERS = '500-19'
    ERROR_DROPPING_INDEX = '500-20'
    ERROR_REINDEXING = '500-21'
    ERROR_GATHERING_PROJECT_STATS = '500-22'
    ERROR_LISTENING = '500-23'
    ERROR_PROCESSING_TRANSACTION = '500-24'
    ERROR_SAVING_SCHEMA = '500-25'
    ERROR_DELETING_SCHEMA = '500-26'
    ERROR_SAVING_PROCEDURE = '500-27'
    ERROR_DELETING_PROCEDURE = '500-28'
    ERROR_SAVING_TRIGGER = '500-29'
    ERROR_DELETING_TRIGGER = '500-30'
    ERROR_SAVING_SCHEDULE = '500-31'
    ERROR_DELETING_SCHEDULE = '500-32'
    TRANSACTION_HALF_APPLIED = '500-33'
    WRITE_LOGGED_NOT_APPLIED = '500-34'
    ERROR_GATHERING_SERVER_INFO = '500-35'
    ERROR_STARTING_SNAPSHOT = '500-36'
    ERROR_READING_SNAPSHOT = '500-37'
    ERROR_SAVING_ENTRYPOINT = '500-38'
    ERROR_DELETING_ENTRYPOINT = '500-39'
    ERROR_SAVING_MIDDLEWARE = '500-40'
    ERROR_DELETING_MIDDLEWARE = '500-41'
    FILE_APPLY_PENDING = '500-42'
    ERROR_ACCESSING_FILES = '500-43'
    ERROR_SAVING_STATIC_MOUNT = '500-44'
    ERROR_DELETING_STATIC_MOUNT = '500-45'
    ERROR_SAVING_SHARED_MODULE = '500-46'
    ERROR_DELETING_SHARED_MODULE = '500-47'
    ERROR_SAVING_RESOURCE = '500-48'
    ERROR_DELETING_RESOURCE = '500-49'
    ERROR_SETTING_PROJECT_QUOTAS = '500-50'
    ERROR_LISTING_PROCEDURES = '500-51'
    ERROR_LISTING_TRIGGERS = '500-52'
    ERROR_LISTING_SCHEDULES = '500-53'
    ERROR_LISTING_ENTRYPOINTS = '500-54'
    ERROR_LISTING_MIDDLEWARES = '500-55'
    ERROR_LISTING_STATIC_MOUNTS = '500-56'
    ERROR_LISTING_SHARED_MODULES = '500-57'
    ERROR_LISTING_RESOURCES = '500-58'
    ERROR_GETTING_SCHEMA = '500-59'
    ERROR_CALLING_PROCEDURE = '500-60'
    INTERNAL_ERROR = '500-61'
    ERROR_LISTING_SCRIPT_RUNS = '500-62'
    ERROR_CANCELLING_SCRIPT_RUN = '500-63'
    ERROR_LISTING_TRIGGER_RUNS = '500-64'
    ERROR_RESOLVING_TRIGGER_RUN = '500-65'
    ERROR_PROCESSING_DEBUG_OPERATION = '500-66'
    TOO_MANY_CONNECTIONS = '503-1'
    NO_QUORUM = '503-2'
    REPLICATION_TIMEOUT = '503-3'
    OWNER_UNREACHABLE = '503-4'
    ADMIN_SYNCING = '503-5'
    TOO_MANY_RUNNING_SCRIPTS = '503-6'
    SCRIPT_OUTCOME_UNKNOWN = '503-7'
    WRITE_OUTCOME_UNKNOWN = '503-8'
    ADMIN_COORDINATOR_UNAVAILABLE = '503-9'
    SCHEMA_UNAVAILABLE = '503-11'
    COLLECTION_NOT_READY = '503-10'
    SERVER_SHUTTING_DOWN = '503-13'
    TOO_MANY_UNAUTHENTICATED_CONNECTIONS = '503-14'
    LISTEN_BUDGET_EXHAUSTED = '503-15'
    BACKGROUND_BACKLOG = '503-16'
    RESPONSE_BUDGET_EXHAUSTED = '503-17'
    COLLECTION_FENCED = '503-18'
    WRITES_NOT_APPLIED = '503-19'
    AGGREGATE_BUDGET_EXHAUSTED = '503-20'
    TRANSACTION_BUDGET_EXHAUSTED = '503-21'
    TOO_MANY_SNAPSHOTS = '503-22'
    TOO_MANY_DEBUG_SESSIONS = '503-23'
    TOO_MANY_SERVICES = '503-24'
    PROJECT_SERVICE_QUOTA_EXCEEDED = '503-25'


ERROR_CODES = (
    ('VALIDATION_ERROR', '400-1', 'ERROR', False, None),
    ('DOCUMENT_TOO_LARGE', '400-2', 'ERROR', False, 'Document size exceeds maximum allowed size'),
    ('DUPLICATE_ID', '400-3', 'ERROR', False, 'Duplicate _id in bulk save request'),
    ('CANNOT_DELETE_LAST_ADMIN', '400-4', 'ERROR', False, 'Cannot delete the last admin user'),
    ('CANNOT_DEMOTE_LAST_ADMIN', '400-5', 'ERROR', False, 'Cannot demote the last admin user'),
    ('CURRENT_PASSWORD_INCORRECT', '400-6', 'ERROR', False, 'Current password is incorrect'),
    ('SCHEMA_VALIDATION_FAILED', '400-7', 'ERROR', False, 'Document does not comply with the collection schema'),
    ('INVALID_SCHEMA', '400-8', 'ERROR', False, 'The provided JSON schema is not valid'),
    ('SCRIPT_FAILED', '400-9', 'ERROR', False, 'Script execution failed'),
    ('SCRIPT_TOO_LARGE', '400-10', 'ERROR', False, 'Script exceeds the maximum allowed size'),
    ('SCRIPT_LIMIT_EXCEEDED', '400-11', 'ERROR', False, 'Script exceeded a sandbox limit'),
    ('SCRIPT_MEMORY_EXCEEDED', '400-12', 'ERROR', False, 'Script exceeded its memory budget'),
    ('INVALID_SOURCE', '400-13', 'ERROR', False, 'The script source could not be parsed'),
    ('INVALID_TRIGGER', '400-14', 'ERROR', False, 'The trigger definition is not valid'),
    ('SCRIPT_RESULT_TOO_LARGE', '400-15', 'ERROR', False, 'Script result exceeds the maximum allowed size'),
    ('INVALID_SCHEDULE', '400-16', 'ERROR', False, 'The schedule definition is not valid'),
    ('TOO_MANY_SCHEDULES', '400-17', 'ERROR', False, 'The project has the maximum number of schedules'),
    ('IMPORT_NOT_FOUND', '400-18', 'ERROR', False, 'The source imports a procedure or shared module that does not exist'),
    ('SCRIPT_NOT_ALLOWED_IN_LISTEN', '400-19', 'ERROR', False, 'A SCRIPT operator is not allowed in a LISTEN pipeline'),
    ('SCRIPT_RESULT_PENDING', '400-20', 'ERROR', False, "The script's result promise never settled"),
    ('BEFORE_TRIGGER_REJECTED', '400-21', 'ERROR', False, 'A before trigger rejected this write'),
    ('REQUEST_TOO_LARGE', '400-22', 'ERROR', False, 'The request exceeds the maximum allowed size'),
    ('SCHEMA_VALIDATION_STEP_BUDGET_EXCEEDED', '400-23', 'ERROR', False, 'Schema validation exceeded its step budget'),
    ('SCHEMA_TOO_COMPLEX', '400-24', 'ERROR', False, 'The schema expands past the complexity limit'),
    ('TOO_MANY_LISTENS', '400-25', 'ERROR', False, 'Too many listen registrations'),
    ('TRANSACTION_TOO_LARGE', '400-26', 'ERROR', False, 'The transaction would exceed its size limit'),
    ('TOO_MANY_FILTER_OPERANDS', '400-27', 'ERROR', False, 'The filter has more operands than allowed'),
    ('MAP_RESULT_TOO_LARGE', '400-28', 'ERROR', False, 'A MAP result exceeds the maximum document size'),
    ('SCHEDULE_TIMEOUT_TOO_LARGE', '400-29', 'ERROR', False, 'The schedule timeout exceeds the allowed maximum'),
    ('SCRIPT_ARRAY_TOO_LARGE', '400-30', 'ERROR', False, 'A script array exceeds the maximum length'),
    ('SCHEMA_PATTERN_TOO_LONG', '400-31', 'ERROR', False, 'A schema regular expression exceeds the maximum length'),
    ('TOO_MANY_TRIGGERS', '400-32', 'ERROR', False, 'The collection has the maximum number of triggers'),
    ('TOO_MANY_SCHEDULES_FOR_USER', '400-33', 'ERROR', False, 'The user has the maximum number of schedules'),
    ('TOO_MANY_PROCEDURES', '400-34', 'ERROR', False, 'The project has the maximum number of procedures'),
    ('SCHEDULE_INTERVAL_TOO_SMALL', '400-35', 'ERROR', False, 'The schedule interval is below the allowed minimum'),
    ('AGGREGATE_RESULT_TOO_LARGE', '400-36', 'ERROR', False, 'The aggregation result exceeds the maximum result size'),
    ('LISTEN_REQUEST_TOO_LARGE', '400-37', 'ERROR', False, 'The listen request exceeds the maximum size a listen may retain'),
    ('TOO_MANY_LISTENS_FOR_USER', '400-38', 'ERROR', False, 'The user has the maximum number of listen registrations'),
    ('TOO_MANY_SCHEMA_PATTERNS', '400-39', 'ERROR', False, 'The schema has more regular expressions than allowed'),
    ('TOO_MANY_COLLECTIONS', '400-40', 'ERROR', False, 'The project has the maximum number of collections'),
    ('TOO_MANY_PROJECTS', '400-41', 'ERROR', False, 'The server has the maximum number of projects'),
    ('TOO_MANY_INDEXES', '400-42', 'ERROR', False, 'The collection has the maximum number of indexes'),
    ('INVALID_REQUEST', '400-43', 'ERROR', False, 'The request is not valid'),
    ('TOO_MANY_DELETE_MATCHES', '400-44', 'ERROR', False, 'The delete condition matches more documents than allowed'),
    ('TOO_MANY_UPDATE_MATCHES', '400-45', 'ERROR', False, 'The update condition matches more documents than allowed'),
    ('INVALID_ENTRYPOINT', '400-46', 'ERROR', False, 'The entrypoint definition is not valid'),
    ('TOO_MANY_ENTRYPOINTS', '400-47', 'ERROR', False, 'The project has the maximum number of entrypoints'),
    ('ENTRYPOINT_TIMEOUT_TOO_LARGE', '400-48', 'ERROR', False, 'The entrypoint timeout exceeds the allowed maximum'),
    ('INVALID_MIDDLEWARE', '400-49', 'ERROR', False, 'The middleware definition is not valid'),
    ('TOO_MANY_MIDDLEWARES', '400-50', 'ERROR', False, 'The project has the maximum number of middlewares'),
    ('INVALID_FILE_PATH', '400-51', 'ERROR', False, 'The file path is not valid'),
    ('INVALID_FILE_CONTENT', '400-52', 'ERROR', False, 'The file content or its encoding is not valid'),
    ('INVALID_STATIC_MOUNT', '400-53', 'ERROR', False, 'The static mount definition is not valid'),
    ('TOO_MANY_STATIC_MOUNTS', '400-54', 'ERROR', False, 'The project has the maximum number of static mounts'),
    ('DEBUG_EVALUATION_FAILED', '400-55', 'ERROR', False, 'The expression could not be evaluated'),
    ('INVALID_SHARED_MODULE', '400-56', 'ERROR', False, 'The shared module definition is not valid'),
    ('TOO_MANY_SHARED_MODULES', '400-57', 'ERROR', False, 'The server has the maximum number of shared modules'),
    ('INVALID_RESOURCE', '400-58', 'ERROR', False, 'The resource definition is not valid'),
    ('TOO_MANY_RESOURCES', '400-59', 'ERROR', False, 'The project has the maximum number of resources'),
    ('UPDATE_NOT_APPLICABLE', '400-60', 'ERROR', False, "The update can't be applied to a matching document"),
    ('INVALID_TEXT_SEARCH', '400-61', 'ERROR', False, 'The REGEX pattern, its flags or the TEXT query is invalid'),
    ('REGEX_STEP_BUDGET_EXCEEDED', '400-62', 'ERROR', False, 'A REGEX filter ran out of steps or stack depth on one value'),
    ('INVALID_PROJECT_QUOTA', '400-63', 'ERROR', False, 'A project quota is unknown, not a whole number or negative'),
    ('MUST_AUTHENTICATE_FIRST', '401-1', 'UNAUTHENTICATED', False, 'Must authenticate first'),
    ('USER_NO_LONGER_EXISTS', '401-2', 'UNAUTHENTICATED', False, 'User no longer exists'),
    ('WRONG_CREDENTIALS', '401-3', 'ERROR', False, "The user doesn't exist or the wrong credentials have been provided"),
    ('TOO_MANY_FAILED_ATTEMPTS', '401-4', 'UNAUTHENTICATED', False, 'Too many failed authentication attempts on this connection'),
    ('NO_PERMISSIONS', '403-1', 'FORBIDDEN', False, 'Action is forbidden, no permissions'),
    ('SCRIPTS_DISABLED', '403-2', 'FORBIDDEN', False, 'Script execution is disabled on this server'),
    ('SCHEDULES_DISABLED', '403-9', 'FORBIDDEN', False, 'Schedules are disabled on this server'),
    ('FAULT_INJECTION_DISABLED', '403-3', 'FORBIDDEN', False, 'Fault injection is disabled on this server'),
    ('PROCEDURE_BOUND_BY_OTHER_DEFINER', '403-4', 'FORBIDDEN', False, 'Procedure is bound by a trigger, schedule, entrypoint, middleware or service that runs as another user'),
    ('DEFINITION_OWNED_BY_OTHER_DEFINER', '403-5', 'FORBIDDEN', False, 'The trigger, schedule, entrypoint, middleware, static mount or service belongs to another user; only that user, a project owner or an admin may change it'),
    ('SOURCE_REQUIRES_MANAGE', '403-6', 'FORBIDDEN', False, 'Sources, schedule args and resource values require script MANAGE'),
    ('DEBUGGING_DISABLED', '403-7', 'FORBIDDEN', False, 'Script debugging is disabled on this server'),
    ('QUOTA_ABOVE_DEFAULT', '403-8', 'FORBIDDEN', False, 'Only an admin may set a project quota above the server default'),
    ('USER_NOT_FOUND', '404-1', 'NOT_FOUND', False, 'User not found'),
    ('DOCUMENT_NOT_FOUND', '404-2', 'NOT_FOUND', False, 'Document not found'),
    ('NO_RESULTS', '404-3', 'NOT_FOUND', False, 'No results'),
    ('PROJECT_NOT_FOUND', '404-4', 'NOT_FOUND', False, 'Project not found'),
    ('NO_USERS_FOUND', '404-5', 'NOT_FOUND', False, 'No users found'),
    ('INDEX_NOT_FOUND', '404-6', 'NOT_FOUND', False, 'No index registered for the specified field'),
    ('LISTEN_NOT_FOUND', '404-7', 'NOT_FOUND', False, 'Listen registration not found'),
    ('PROCEDURE_NOT_FOUND', '404-8', 'NOT_FOUND', False, 'Procedure not found'),
    ('TRIGGER_NOT_FOUND', '404-9', 'NOT_FOUND', False, 'Trigger not found'),
    ('COLLECTION_NOT_FOUND', '404-11', 'NOT_FOUND', False, 'Collection not found'),
    ('SCHEMA_NOT_FOUND', '404-12', 'NOT_FOUND', False, 'The collection has no schema'),
    ('SNAPSHOT_NOT_FOUND', '404-13', 'NOT_FOUND', False, 'The snapshot does not exist: it was released or expired, or it belongs to another connection'),
    ('FILE_NOT_FOUND', '404-14', 'NOT_FOUND', False, 'No such file or directory'),
    ('DEBUG_SESSION_NOT_FOUND', '404-15', 'NOT_FOUND', False, 'No debug session with this id on this connection'),
    ('RESOURCE_NOT_FOUND', '404-16', 'NOT_FOUND', False, 'Resource not found'),
    ('SCRIPT_TIMEOUT', '408-1', 'ERROR', False, 'Script exceeded its time budget'),
    ('SCRIPT_CANCELLED', '408-2', 'ERROR', False, 'Script was cancelled'),
    ('FAULT_NOT_REACHED', '408-3', 'ERROR', False, 'The armed fault point was not reached in time'),
    ('AUTHENTICATION_TIMEOUT', '408-4', 'ERROR', False, 'The connection did not authenticate in time'),
    ('TRANSACTION_TOO_OLD', '408-5', 'ERROR', False, 'The transaction was rolled back after reaching its maximum age'),
    ('AGGREGATE_TIMEOUT', '408-6', 'ERROR', False, 'The aggregation exceeded its time budget'),
    ('USER_ALREADY_EXISTS', '409-1', 'ERROR', False, 'User already exists'),
    ('PROJECT_ALREADY_EXISTS', '409-2', 'ERROR', False, 'Project already exists'),
    ('TRANSACTION_ALREADY_ACTIVE', '409-3', 'ERROR', False, 'A transaction is already in progress for this connection'),
    ('NO_ACTIVE_TRANSACTION', '409-4', 'ERROR', False, 'No active transaction for this connection'),
    ('TRANSACTION_LOCK_TIMEOUT', '409-5', 'ERROR', False, 'Could not acquire the collection lock in time; transaction aborted'),
    ('OPERATION_NOT_ALLOWED_IN_TRANSACTION', '409-6', 'ERROR', False, 'Operation not allowed while a transaction is open'),
    ('TRANSACTION_ABORTED', '409-7', 'ERROR', False, 'Transaction aborted: a participant could not prepare'),
    ('DEFINITION_VERSION_CONFLICT', '409-8', 'ERROR', False, 'The definition was modified by someone else'),
    ('TRANSACTION_NOT_USABLE', '409-9', 'ERROR', False, 'The transaction was aborted and must be rolled back before continuing'),
    ('TRANSACTION_INDETERMINATE', '409-10', 'ERROR', False, "The transaction's outcome is indeterminate: part of it did not apply and recovery will re-drive it"),
    ('NAME_COLLIDES_ON_DISK', '409-11', 'ERROR', False, 'A name that differs only by case already exists and would share storage with it'),
    ('TRANSACTION_PREVIOUS_UNRESOLVED', '409-12', 'ERROR', False, 'A previous transaction on this connection is still being resolved on a participant; retry once it finishes'),
    ('TRANSACTION_SLICE_LOST', '409-13', 'ERROR', False, "A participant no longer holds this transaction's buffered writes (it restarted or reaped the session); roll back and retry"),
    ('TRANSACTION_ALREADY_COMMITTED', '409-14', 'ERROR', False, 'The transaction already committed on its owner; it can no longer be rolled back'),
    ('PRIMARY_KEY_REBUILD_REFUSED', '409-15', 'ERROR', False, 'The primary-key index cannot be rebuilt from the page files'),
    ('TRANSACTION_IDLE_TIMEOUT', '409-16', 'ERROR', False, 'The transaction was rolled back after being idle too long'),
    ('SNAPSHOT_ABORTED', '409-17', 'ERROR', False, 'The snapshot was aborted and holds nothing any more; start a new one'),
    ('DOCUMENT_ALREADY_EXISTS', '409-18', 'ERROR', False, 'A document with this _id already exists'),
    ('ENTRYPOINT_ROUTE_CONFLICT', '409-19', 'ERROR', False, 'Another entrypoint of the project already serves this method and path'),
    ('FILE_ALREADY_EXISTS', '409-20', 'ERROR', False, 'The file or directory already exists'),
    ('FILE_KIND_MISMATCH', '409-21', 'ERROR', False, 'A directory is where a file is expected, or a file where a directory is'),
    ('DIRECTORY_NOT_EMPTY', '409-22', 'ERROR', False, 'The directory is not empty'),
    ('FILE_VERSION_CONFLICT', '409-23', 'ERROR', False, 'The file was changed by someone else'),
    ('STATIC_MOUNT_PREFIX_CONFLICT', '409-24', 'ERROR', False, 'Another static mount of the project already serves this path prefix'),
    ('DEBUG_RUN_NOT_PAUSED', '409-25', 'ERROR', False, 'The run is not paused in this debug session'),
    ('DUPLICATE_KEY', '409-26', 'ERROR', False, 'Another document already has this value in a unique index'),
    ('LISTEN_ENDED', '410-1', 'NOT_FOUND', False, 'The listen ended'),
    ('DEBUG_SESSION_ENDED', '410-2', 'NOT_FOUND', False, 'The debug session ended'),
    ('OUTBOUND_BACKLOG', '413-1', 'ERROR', False, "The connection's outbound buffer overflowed"),
    ('FILE_TOO_LARGE', '413-2', 'ERROR', False, 'The file would exceed the maximum file size'),
    ('PROJECT_FILE_QUOTA_EXCEEDED', '413-3', 'ERROR', False, "The project's files would exceed their quota"),
    ('PROJECT_DATA_QUOTA_EXCEEDED', '413-4', 'ERROR', False, "The project's documents are at their data quota"),
    ('NOT_COLLECTION_OWNER', '421-1', 'ERROR', False, 'This node is not the owner of the target collection'),
    ('TRANSACTION_READ_SPANS_NODES', '421-3', 'ERROR', False, 'This read joins collections the transaction wrote on different nodes'),
    ('ERROR_AUTHENTICATING', '500-1', 'ERROR', False, 'Error authenticating'),
    ('ERROR_CREATING_USER', '500-2', 'ERROR', False, 'Error creating the user'),
    ('ERROR_DELETING_USER', '500-3', 'ERROR', False, 'Error deleting the user'),
    ('ERROR_SETTING_PASSWORD', '500-4', 'ERROR', False, 'Error setting the password'),
    ('ERROR_CHANGING_PERMISSIONS', '500-5', 'ERROR', False, 'Error changing the permissions'),
    ('ERROR_SAVING_DOCUMENTS', '500-6', 'ERROR', False, 'Error saving the documents'),
    ('ERROR_SAVING_DOCUMENT', '500-7', 'ERROR', False, 'Error saving the document'),
    ('ERROR_FINDING_DOCUMENT', '500-8', 'ERROR', False, 'Error finding the document'),
    ('ERROR_AGGREGATING', '500-9', 'ERROR', False, 'Error processing the aggregation'),
    ('ERROR_DELETING_DOCUMENT', '500-10', 'ERROR', False, 'Error deleting the document'),
    ('ERROR_CREATING_PROJECT', '500-11', 'ERROR', False, 'Error creating the project'),
    ('ERROR_SETTING_PROJECT_OWNERS', '500-12', 'ERROR', False, 'Error setting the project owners'),
    ('ERROR_DROPPING_PROJECT', '500-13', 'ERROR', False, 'Error dropping the project'),
    ('ERROR_LISTING_PROJECTS', '500-14', 'ERROR', False, 'Error listing the projects'),
    ('ERROR_CREATING_COLLECTION', '500-15', 'ERROR', False, 'Error creating the collection'),
    ('ERROR_DROPPING_COLLECTION', '500-16', 'ERROR', False, 'Error dropping the collection'),
    ('ERROR_LISTING_COLLECTIONS', '500-17', 'ERROR', False, 'Error listing the collections'),
    ('ERROR_CREATING_INDEX', '500-18', 'ERROR', False, 'Error creating the index'),
    ('ERROR_LISTING_USERS', '500-19', 'ERROR', False, 'Error listing the users'),
    ('ERROR_DROPPING_INDEX', '500-20', 'ERROR', False, 'Error dropping the index'),
    ('ERROR_REINDEXING', '500-21', 'ERROR', False, 'Error reindexing the collection'),
    ('ERROR_GATHERING_PROJECT_STATS', '500-22', 'ERROR', False, 'Error gathering the project stats'),
    ('ERROR_LISTENING', '500-23', 'ERROR', False, 'Error processing the listen operation'),
    ('ERROR_PROCESSING_TRANSACTION', '500-24', 'ERROR', False, 'Error processing the transaction operation'),
    ('ERROR_SAVING_SCHEMA', '500-25', 'ERROR', False, 'Error saving the schema'),
    ('ERROR_DELETING_SCHEMA', '500-26', 'ERROR', False, 'Error deleting the schema'),
    ('ERROR_SAVING_PROCEDURE', '500-27', 'ERROR', False, 'Error saving the procedure'),
    ('ERROR_DELETING_PROCEDURE', '500-28', 'ERROR', False, 'Error deleting the procedure'),
    ('ERROR_SAVING_TRIGGER', '500-29', 'ERROR', False, 'Error saving the trigger'),
    ('ERROR_DELETING_TRIGGER', '500-30', 'ERROR', False, 'Error deleting the trigger'),
    ('ERROR_SAVING_SCHEDULE', '500-31', 'ERROR', False, 'Error saving the schedule'),
    ('ERROR_DELETING_SCHEDULE', '500-32', 'ERROR', False, 'Error deleting the schedule'),
    ('TRANSACTION_HALF_APPLIED', '500-33', 'ERROR', False, 'A committed transaction could not be fully applied; its collections are fenced until it is finished'),
    ('WRITE_LOGGED_NOT_APPLIED', '500-34', 'ERROR', False, 'The write was logged durably but could not be applied; it is applied before the collection is next used, or at the next startup, so it may already have taken effect'),
    ('ERROR_GATHERING_SERVER_INFO', '500-35', 'ERROR', False, 'Error gathering the server info'),
    ('ERROR_STARTING_SNAPSHOT', '500-36', 'ERROR', False, 'Error starting the snapshot'),
    ('ERROR_READING_SNAPSHOT', '500-37', 'ERROR', False, 'Error reading the snapshot'),
    ('ERROR_SAVING_ENTRYPOINT', '500-38', 'ERROR', False, 'Error saving the entrypoint'),
    ('ERROR_DELETING_ENTRYPOINT', '500-39', 'ERROR', False, 'Error deleting the entrypoint'),
    ('ERROR_SAVING_MIDDLEWARE', '500-40', 'ERROR', False, 'Error saving the middleware'),
    ('ERROR_DELETING_MIDDLEWARE', '500-41', 'ERROR', False, 'Error deleting the middleware'),
    ('FILE_APPLY_PENDING', '500-42', 'ERROR', False, "The file change was committed but could not be applied yet; it is applied on the next access to the project's files, or at the next startup"),
    ('ERROR_ACCESSING_FILES', '500-43', 'ERROR', False, "Error accessing the project's files"),
    ('ERROR_SAVING_STATIC_MOUNT', '500-44', 'ERROR', False, 'Error saving the static mount'),
    ('ERROR_DELETING_STATIC_MOUNT', '500-45', 'ERROR', False, 'Error deleting the static mount'),
    ('ERROR_SAVING_SHARED_MODULE', '500-46', 'ERROR', False, 'Error saving the shared module'),
    ('ERROR_DELETING_SHARED_MODULE', '500-47', 'ERROR', False, 'Error deleting the shared module'),
    ('ERROR_SAVING_RESOURCE', '500-48', 'ERROR', False, 'Error saving the resource'),
    ('ERROR_DELETING_RESOURCE', '500-49', 'ERROR', False, 'Error deleting the resource'),
    ('ERROR_SETTING_PROJECT_QUOTAS', '500-50', 'ERROR', False, 'Error setting the project quotas'),
    ('ERROR_LISTING_PROCEDURES', '500-51', 'ERROR', False, 'Error listing the procedures'),
    ('ERROR_LISTING_TRIGGERS', '500-52', 'ERROR', False, 'Error listing the triggers'),
    ('ERROR_LISTING_SCHEDULES', '500-53', 'ERROR', False, 'Error listing the schedules'),
    ('ERROR_LISTING_ENTRYPOINTS', '500-54', 'ERROR', False, 'Error listing the entrypoints'),
    ('ERROR_LISTING_MIDDLEWARES', '500-55', 'ERROR', False, 'Error listing the middlewares'),
    ('ERROR_LISTING_STATIC_MOUNTS', '500-56', 'ERROR', False, 'Error listing the static mounts'),
    ('ERROR_LISTING_SHARED_MODULES', '500-57', 'ERROR', False, 'Error listing the shared modules'),
    ('ERROR_LISTING_RESOURCES', '500-58', 'ERROR', False, 'Error listing the resources'),
    ('ERROR_GETTING_SCHEMA', '500-59', 'ERROR', False, 'Error getting the schema'),
    ('ERROR_CALLING_PROCEDURE', '500-60', 'ERROR', False, 'Error calling the procedure'),
    ('INTERNAL_ERROR', '500-61', 'ERROR', False, 'The server failed unexpectedly while handling the request'),
    ('ERROR_LISTING_SCRIPT_RUNS', '500-62', 'ERROR', False, 'Error listing the script runs'),
    ('ERROR_CANCELLING_SCRIPT_RUN', '500-63', 'ERROR', False, 'Error cancelling the script run'),
    ('ERROR_LISTING_TRIGGER_RUNS', '500-64', 'ERROR', False, 'Error listing the trigger runs'),
    ('ERROR_RESOLVING_TRIGGER_RUN', '500-65', 'ERROR', False, 'Error resolving the trigger run'),
    ('ERROR_PROCESSING_DEBUG_OPERATION', '500-66', 'ERROR', False, 'Error processing the debug operation'),
    ('TOO_MANY_CONNECTIONS', '503-1', 'ERROR', False, 'Max number of connections reached'),
    ('NO_QUORUM', '503-2', 'ERROR', True, 'Cluster does not have a write quorum'),
    ('REPLICATION_TIMEOUT', '503-3', 'ERROR', False, 'Timed out waiting for the replication quorum'),
    ('OWNER_UNREACHABLE', '503-4', 'ERROR', True, "The collection's owner node is unreachable"),
    ('ADMIN_SYNCING', '503-5', 'ERROR', True, 'Admin coordinator is synchronizing, retry shortly'),
    ('TOO_MANY_RUNNING_SCRIPTS', '503-6', 'ERROR', False, 'Too many scripts running, retry shortly'),
    ('SCRIPT_OUTCOME_UNKNOWN', '503-7', 'ERROR', False, 'The node the script was placed on did not report an outcome; it was not run again in case it already had'),
    ('WRITE_OUTCOME_UNKNOWN', '503-8', 'ERROR', False, "The collection's owner did not report an outcome; the write may already have been applied, so retrying is only safe for an idempotent write"),
    ('ADMIN_COORDINATOR_UNAVAILABLE', '503-9', 'ERROR', True, 'The admin coordinator could not be resolved, retry shortly'),
    ('SCHEMA_UNAVAILABLE', '503-11', 'ERROR', False, "The collection's schema could not be read, so the write cannot be validated; retry shortly"),
    ('COLLECTION_NOT_READY', '503-10', 'ERROR', True, 'The collection has not reached this node yet, retry shortly'),
    ('SERVER_SHUTTING_DOWN', '503-13', 'ERROR', False, 'The server is shutting down, retry against another node or later'),
    ('TOO_MANY_UNAUTHENTICATED_CONNECTIONS', '503-14', 'ERROR', False, 'Too many unauthenticated connections from this address'),
    ('LISTEN_BUDGET_EXHAUSTED', '503-15', 'ERROR', False, 'The server holds the maximum bytes of listen registrations, retry later'),
    ('BACKGROUND_BACKLOG', '503-16', 'ERROR', True, 'The background index queue is full and nothing was written; retry shortly'),
    ('RESPONSE_BUDGET_EXHAUSTED', '503-17', 'ERROR', True, 'The server holds the maximum bytes of unsent responses; retry shortly'),
    ('COLLECTION_FENCED', '503-18', 'ERROR', True, 'The collection is held by a committed transaction that has not finished applying; retry shortly'),
    ('WRITES_NOT_APPLIED', '503-19', 'ERROR', True, 'The collection holds logged writes that could not be applied yet, so it cannot be read consistently; retry shortly'),
    ('AGGREGATE_BUDGET_EXHAUSTED', '503-20', 'ERROR', True, 'The server holds the maximum bytes of running aggregations; retry shortly'),
    ('TRANSACTION_BUDGET_EXHAUSTED', '503-21', 'ERROR', True, 'The server holds the maximum bytes of buffered transactions; the write was not buffered, retry shortly'),
    ('TOO_MANY_SNAPSHOTS', '503-22', 'ERROR', True, 'The server holds the maximum number of open snapshots; retry shortly'),
    ('TOO_MANY_DEBUG_SESSIONS', '503-23', 'ERROR', True, 'The server holds the maximum number of debug sessions; retry shortly'),
    ('TOO_MANY_SERVICES', '503-24', 'ERROR', False, 'The node runs the maximum number of services; retry shortly'),
    ('PROJECT_SERVICE_QUOTA_EXCEEDED', '503-25', 'ERROR', False, 'The project runs the maximum number of services or service memory on this node; retry shortly'),
)
