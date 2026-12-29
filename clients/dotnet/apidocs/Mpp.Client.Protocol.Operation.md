One operation of the wire protocol: its name, scope and rules.

The catalogue is shared by every MPP client (`clients/protocol/operations.json`). The `Operation` members are instances, not enumeration values.

## BulkSave
The `BULK_SAVE` operation. Inserts or replaces many documents.

## Save
The `SAVE` operation. Inserts or replaces one document.

## FindById
The `FIND_BY_ID` operation. Reads one document by its `_id`.

## Aggregate
The `AGGREGATE` operation. Runs a query pipeline on a collection.

## Delete
The `DELETE` operation. Deletes a document.

## CreateProject
The `CREATE_PROJECT` operation. Creates a project.

## DropProject
The `DROP_PROJECT` operation. Drops a project.

## ListProjects
The `LIST_PROJECTS` operation. Lists the projects.

## CreateCollection
The `CREATE_COLLECTION` operation. Creates a collection.

## DropCollection
The `DROP_COLLECTION` operation. Drops a collection.

## ListCollections
The `LIST_COLLECTIONS` operation. Lists a project's collections.

## CreateIndex
The `CREATE_INDEX` operation. Creates field indexes.

## DropIndex
The `DROP_INDEX` operation. Drops a field index.

## Reindex
The `REINDEX` operation. Rebuilds field indexes, or the primary-key index.

## SaveSchema
The `SAVE_SCHEMA` operation. Saves a collection's schema.

## DeleteSchema
The `DELETE_SCHEMA` operation. Deletes a collection's schema.

## GetSchema
The `GET_SCHEMA` operation. Reads a collection's schema.

## CloseConnection
The `CLOSE_CONNECTION` operation. Closes the connection.

## ServerInfo
The `SERVER_INFO` operation. Reads the server's state and version.

## Authenticate
The `AUTHENTICATE` operation. Authenticates the connection.

## CreateUser
The `CREATE_USER` operation. Creates a user.

## DeleteUser
The `DELETE_USER` operation. Deletes a user.

## ChangePermissions
The `CHANGE_PERMISSIONS` operation. Replaces a user's permissions.

## SetProjectOwners
The `SET_PROJECT_OWNERS` operation. Replaces a project's owners.

## SetProjectQuotas
The `SET_PROJECT_QUOTAS` operation. Changes a project's quotas.

## ListUsers
The `LIST_USERS` operation. Lists users.

## SetPassword
The `SET_PASSWORD` operation. Sets a user's password.

## GetProjectStats
The `GET_PROJECT_STATS` operation. Reads project statistics.

## Listen
The `LISTEN` operation. Registers a listenable query.

## StopListen
The `STOP_LISTEN` operation. Stops a listen.

## StartTransaction
The `START_TRANSACTION` operation. Starts a transaction on the connection.

## CommitTransaction
The `COMMIT_TRANSACTION` operation. Commits the connection's transaction.

## RollbackTransaction
The `ROLLBACK_TRANSACTION` operation. Rolls back the connection's transaction.

## ResolveTransaction
The `RESOLVE_TRANSACTION` operation. Forces the outcome of a distributed transaction.

## ListTransactions
The `LIST_TRANSACTIONS` operation. Lists unresolved distributed transactions.

## RunScript
The `RUN_SCRIPT` operation. Runs a script.

## SaveProcedure
The `SAVE_PROCEDURE` operation. Saves a procedure.

## DeleteProcedure
The `DELETE_PROCEDURE` operation. Deletes a procedure.

## ListProcedures
The `LIST_PROCEDURES` operation. Lists a project's procedures.

## CallProcedure
The `CALL_PROCEDURE` operation. Calls a procedure.

## SaveTrigger
The `SAVE_TRIGGER` operation. Saves a trigger.

## DeleteTrigger
The `DELETE_TRIGGER` operation. Deletes a trigger.

## ListTriggers
The `LIST_TRIGGERS` operation. Lists triggers.

## SaveSchedule
The `SAVE_SCHEDULE` operation. Saves a schedule.

## DeleteSchedule
The `DELETE_SCHEDULE` operation. Deletes a schedule.

## ListSchedules
The `LIST_SCHEDULES` operation. Lists a project's schedules.

## SaveEntrypoint
The `SAVE_ENTRYPOINT` operation. Saves an entrypoint.

## DeleteEntrypoint
The `DELETE_ENTRYPOINT` operation. Deletes an entrypoint.

## ListEntrypoints
The `LIST_ENTRYPOINTS` operation. Lists a project's entrypoints.

## SaveMiddleware
The `SAVE_MIDDLEWARE` operation. Saves a middleware.

## DeleteMiddleware
The `DELETE_MIDDLEWARE` operation. Deletes a middleware.

## ListMiddlewares
The `LIST_MIDDLEWARES` operation. Lists a project's middlewares.

## SaveStaticMount
The `SAVE_STATIC_MOUNT` operation. Saves a static mount.

## DeleteStaticMount
The `DELETE_STATIC_MOUNT` operation. Deletes a static mount.

## ListStaticMounts
The `LIST_STATIC_MOUNTS` operation. Lists a project's static mounts.

## SaveSharedModule
The `SAVE_SHARED_MODULE` operation. Saves a shared module.

## DeleteSharedModule
The `DELETE_SHARED_MODULE` operation. Deletes a shared module.

## ListSharedModules
The `LIST_SHARED_MODULES` operation. Lists the shared modules.

## SaveResource
The `SAVE_RESOURCE` operation. Saves a resource.

## DeleteResource
The `DELETE_RESOURCE` operation. Deletes a resource.

## ListResources
The `LIST_RESOURCES` operation. Lists a project's resources.

## WriteFile
The `WRITE_FILE` operation. Writes, creates or appends to a project file.

## ReadFile
The `READ_FILE` operation. Reads a window of a project file.

## StatFile
The `STAT_FILE` operation. Describes a project file or directory.

## ListFiles
The `LIST_FILES` operation. Lists a page of a project directory.

## DeleteFile
The `DELETE_FILE` operation. Deletes a project file or directory.

## MoveFile
The `MOVE_FILE` operation. Moves or renames a project file or directory.

## MakeDirectory
The `MAKE_DIRECTORY` operation. Creates a project directory.

## ListScriptRuns
The `LIST_SCRIPT_RUNS` operation. Lists the running scripts.

## CancelScriptRun
The `CANCEL_SCRIPT_RUN` operation. Cancels a running script.

## CloseLiveStreams
The `CLOSE_LIVE_STREAMS` operation. Closes the open streams of live entrypoints.

## DebugAttach
The `DEBUG_ATTACH` operation. Attaches a debug session to a project.

## DebugConfigure
The `DEBUG_CONFIGURE` operation. Changes which runs a debug session stops.

## DebugSetBreakpoints
The `DEBUG_SET_BREAKPOINTS` operation. Replaces a procedure's or an ad-hoc script's breakpoints.

## DebugControl
The `DEBUG_CONTROL` operation. Resumes, steps, pauses or releases a run.

## DebugStackTrace
The `DEBUG_STACK_TRACE` operation. Reads a paused run's stack.

## DebugScopes
The `DEBUG_SCOPES` operation. Lists the scopes of a paused frame.

## DebugVariables
The `DEBUG_VARIABLES` operation. Lists variables of a paused run.

## DebugEvaluate
The `DEBUG_EVALUATE` operation. Evaluates an expression in a paused frame.

## DebugSource
The `DEBUG_SOURCE` operation. Reads the source of a module a paused run executes.

## DebugDetach
The `DEBUG_DETACH` operation. Detaches a debug session.

## TestTrigger
The `TEST_TRIGGER` operation. Runs a trigger against a sample document without writing it.

## ListTriggerRuns
The `LIST_TRIGGER_RUNS` operation. Lists pending and dead-lettered trigger runs.

## ResolveTriggerRun
The `RESOLVE_TRIGGER_RUN` operation. Replays or discards a trigger run.

## Of(string)
Looks an operation up by its wire name.

@param name the wire name such as `SAVE`, or null
@returns the operation, or null when there is none

## AdminOnly
Whether only an admin user may send the operation.

## All
Every operation.

## AllowedInTransaction
Whether the operation may be sent while a transaction is open.

## IsRead
Whether the operation only reads: `FIND_BY_ID`, `AGGREGATE`, `SERVER_INFO`, `READ_FILE`, `STAT_FILE` and the `LIST_` and `GET_` operations.

## Name
The wire name, such as `FIND_BY_ID`.

## Scope
What the request names: a project, a collection, both or neither.
