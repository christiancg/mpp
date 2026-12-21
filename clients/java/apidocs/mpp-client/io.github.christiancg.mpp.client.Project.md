One project of the server. Obtained from `MppClient.project(name)`; nothing is sent until a method is called.

## name()

@return the project's name

## create()

Creates the project.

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

@return this project's part of `GET_PROJECT_STATS`: totals, per-collection memory and, for an admin, owner or script
`MANAGE` holder, its open live streams (`liveStreams`)

## setOwners(List)

Replaces the project's owners. Admin only.

@param owners existing usernames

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

@return the project's stored procedures

## schedules()

@return the project's scheduled procedures

## entrypoints()

@return the project's HTTP entrypoints

## middlewares()

@return the project's HTTP middlewares

## files()

@return the project's files: a tree of folders and files read and written over the wire

## mounts()

@return the project's static mounts: folders of its files served as they are over the HTTP listener

## resources()

@return the project's resources: configs, secrets and services its scripts reach through the `resources` module

## debug(DebugListener)

Attaches a remote debugger that pauses every kind of run of the project's procedures. See `debug(DebugOptions,
DebugListener)`.

@param listener receives the session's events
@return the session, on its own connection

## debug(DebugOptions, DebugListener)

Attaches a remote debugger to the project's procedures on a dedicated connection. Runs as this client's user pause
at the session's breakpoints; a project owner or admin pauses every user's runs.

@param options the run kinds to pause and whether a thrown exception pauses
@param listener receives the session's events
@return the session, on its own connection

## listTriggers()

@return every trigger of every collection in the project
