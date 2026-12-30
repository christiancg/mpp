# DebugSession

A remote debugger attached to one project, from `Project.debug(options)`. Every run of the project's scripts that
runs as the attaching user (any run, for a project owner or an admin) stops at the session's breakpoints. The
session has its own connection, which keeps the process alive until `detach`; `await using` detaches at the end of
the block.

## id

The session's id.

## project

The project the session debugs.

## nodeIds

The ids of the cluster nodes the session is installed on, as the last reply reported them.

## isActive

Whether the session is still attached.

## configure

Changes which runs the session stops and whether a thrown error pauses a run.

@param settings the run kinds and `pauseOnThrow`; an omitted field keeps the server's default
@returns the ids of the nodes the session is installed on

## setBreakpoints

Replaces the breakpoints of one procedure; an empty list clears them.

@param procedureName the procedure
@param breakpoints the lines, each with an optional condition, hit condition or log message
@returns where each breakpoint landed, and the procedure's version and source hash

## setScriptBreakpoints

Replaces the breakpoints of an ad-hoc script, identified by its source: any `RUN_SCRIPT` of the session's project
whose source is exactly this text stops at them. An empty list clears them. A session holds the breakpoints of at most
64 scripts.

@param script the script's full source, as it will be sent to `runScript`
@param breakpoints the lines, each with an optional condition, hit condition or log message
@returns where each breakpoint landed, and the sha-256 hex of the source
@throws MppError when the session already holds the breakpoints of 64 other scripts

## control

Resumes, steps or releases a paused run, or pauses a running one.

@param runId the run, from a `stopped` event
@param action what to do
@throws ConflictError (`409-25`) when the run is not paused in this session

## pause

Pauses the next run that reaches a statement.

## stackTrace

@param runId a paused run
@param options the first frame and how many frames; `levels` 0 means all
@returns the frames, innermost first, and the total count

## scopes

@param runId a paused run
@param frameId a frame from `stackTrace`
@returns the frame's scopes

## variables

@param runId a paused run
@param variablesReference a scope's or a variable's reference
@param options an optional `indexed`/`named` filter and a page of indexed children
@returns the children

## evaluate

Evaluates an expression in a frame.

@param runId a paused run
@param frameId a frame from `stackTrace`
@param expression the expression
@returns the value as text, its type and a reference to its children
@throws MppError (`400-55`) when the expression threw or did not parse

## source

@param runId a paused run
@param module a module name such as `procedures/pricing`
@returns the module's source and its sha-256 hash

## detach

Ends the session and closes its connection; paused runs resume. Detaching twice does nothing.

## Symbol.asyncDispose

Detaches.
