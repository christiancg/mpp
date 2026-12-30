One project of the server. Obtained from `MppClient.project(name)`; nothing is sent until a method is called.

## name()

@return the project's name

## create()

Creates the project.

## create(ProjectQuotaChanges)

Creates the project with quota overrides; the quotas it does not name keep the server's defaults. An empty
`ProjectQuotaChanges` creates it like `create()`. Only an admin may set a quota above the server default (`403-8`).

@param quotas the overrides, from `ProjectQuotaChanges.create()`

## drop()

Drops the project with every collection, procedure and schedule in it.

## listCollections()

@return the names of the project's collections

## collection(String)

@param collection the collection's name
@return the collection, mapping documents as `Document`

## collection(String, Class)

Maps documents to a POJO or record through Jackson. A property named `id` maps to `_id` unless the type
also declares `_id`.

@param collection the collection's name
@param type the class documents map to
@param <T> the mapped type
@return the typed collection

## collection(String, DocumentCodec)

@param collection the collection's name
@param codec maps between documents and `T`
@param <T> the mapped type
@return the typed collection

## stats()

@return the stats of `GET_PROJECT_STATS`: memory, totals and one row per project under `projects`, with its collections
and, for an admin, owner or script `MANAGE` holder, its open live streams (`liveStreams`)

## setOwners(List)

Replaces the project's owners. Admin only.

@param owners existing usernames

## setQuotas(ProjectQuotaChanges)

Changes the project's quota overrides: a `set` replaces one, a `reset` returns it to the server default and every quota
not named keeps its current value. An admin or a project owner; only an admin may raise one above the server default
(`403-8`). A quota lowered under what the project already holds refuses new work only, nothing is removed.

@param quotas at least one change
@return every quota's effective limit after the change, without `used`
@throws IllegalArgumentException when `quotas` names no quota

## quotas()

Reads the project's quotas from `GET_PROJECT_STATS`.

@return every quota's effective limit with what the project uses, empty when the reply holds no entry for the project

## runScript(String)

Runs a SimpleJS program scoped to this project.

@param script the program
@return its result, logs and run id

## runScript(String, Document)

Runs a SimpleJS program scoped to this project.

@param script the program
@param args the value the script imports as `args`
@return its result, logs and run id

## procedures()

@return the project's procedures

## schedules()

@return the project's scheduled procedures

## entrypoints()

@return the project's HTTP entrypoints

## middlewares()

@return the project's HTTP middlewares

## files()

@return the project's files: a tree of directories and files read and written over the wire

## staticMounts()

@return the project's static mounts: directories of its files served as they are over the HTTP listener

## resources()

@return the project's resources: configs, secrets and services its scripts reach through the `resources` module

## debug(DebugHandler)

Attaches a remote debugger that pauses every kind of run of the project's procedures. See `debug(DebugOptions,
DebugHandler)`.

@param handler receives the session's events
@return the session, on its own connection

## debug(DebugOptions, DebugHandler)

Attaches a remote debugger to the project's procedures on a dedicated connection. Runs as this client's user pause
at the session's breakpoints; a project owner or admin pauses every user's runs.

@param options the run kinds to pause and whether a thrown exception pauses
@param handler receives the session's events
@return the session, on its own connection

## listTriggers()

@return every trigger of every collection in the project
