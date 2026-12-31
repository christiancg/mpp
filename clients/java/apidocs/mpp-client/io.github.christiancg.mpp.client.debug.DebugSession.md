A remote debugger attached to one project, from `Project.debug`. The session owns a dedicated connection: every
request goes over it, and closing it ends the session on the server, which releases its paused runs. Close it
with `detach` or try-with-resources.

## id()

@return the server's id for the session

## nodeIds()

@return the ids of the cluster nodes that hold the session

## isActive()

@return `true` until the session is detached or ended or its connection is lost

## configure(DebugOptions)

Changes which runs the session pauses. A field left out of the options keeps its value.

@param options the run kinds and the pause-on-throw flag
@return the ids of the cluster nodes that hold the session

## setBreakpoints(String, List)

Replaces every breakpoint of one procedure. A procedure that does not exist yet keeps them for when it is saved.

@param procedureName the procedure
@param breakpoints the breakpoints
@return the breakpoints as placed

## clearBreakpoints(String)

@param procedureName the procedure
@return the procedure's now empty set

## setScriptBreakpoints(String, List)

Replaces every breakpoint of one ad-hoc script, named by its full source. They pause any `runScript` of the project
whose script is exactly that text; an empty list removes them. A session holds breakpoints in at most 64 scripts.

@param script the script's full source
@param breakpoints the breakpoints
@return the breakpoints as placed, with the SHA-256 the server keys them by

## control(String, DebugAction)

Moves a paused run on, or pauses a running one.

@param runId the run
@param action what to do

## pause()

Pauses the next run of the session that reaches a statement.

## stackTrace(String)

@param runId a paused run
@return its whole stack

## stackTrace(String, int, int)

@param runId a paused run
@param startFrame the first frame to return, `0` for the innermost
@param levels how many frames to return, `0` for all
@return the page of the stack

## scopes(String, int)

@param runId a paused run
@param frameId a frame of its stack
@return the frame's scopes

## variables(String, long)

@param runId a paused run
@param variablesReference a scope's or a value's handle
@return its variables

## variables(String, long, VariablesFilter, int, int)

@param runId a paused run
@param variablesReference a scope's or a value's handle
@param filter which children to page through
@param start the first child
@param count how many children
@return the page of children

## evaluate(String, int, String)

Evaluates an expression in a paused frame. An expression that throws or does not parse raises `400-55`.

@param runId a paused run
@param frameId a frame of its stack
@param expression a SimpleJS expression
@return its value

## source(String, String)

@param runId a paused run
@param module a module it executes, such as `procedures/pricing`
@return the module's source

## detach()

Ends the session and closes its connection. Paused runs are released. Detaching twice does nothing.
