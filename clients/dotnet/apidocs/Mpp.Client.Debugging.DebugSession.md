A remote debugger attached to a project's scripts, from `Project.DebugAsync`. `await using` detaches it at the end of the block.

A session uses its own connection, never a pooled one, and the server ends the session when that connection closes. Runs of the project's procedures, triggers, schedules, entrypoints and middlewares that run as the attaching user (any user's, for a project owner or an admin) pause at its breakpoints. A paused run's frame and variable handles are valid only until it resumes; using one afterwards is refused with `409-25`.

## ConfigureAsync(IReadOnlyList<DebugRunKind>, bool?, CancellationToken)
Changes which runs the session stops.

@param kinds the kinds of run to stop, or null to keep the current ones
@param pauseOnThrow whether to stop where a run throws, or null to keep the current setting
@param ct cancels the wait
@returns the ids of the cluster nodes the session reaches

## ControlAsync(string, DebugAction, CancellationToken)
Resumes, steps, pauses or releases a run.

@param runId the run, from `DebugStoppedEvent.RunId`
@param action what to do
@param ct cancels the wait
@returns a task that completes when the server accepted it
@exception Mpp.Client.Errors.ConflictException with code `409-25` when the run is not paused in this session

## DetachAsync(CancellationToken)
Detaches the session, which releases its paused runs, and closes its connection. Detaching a session that already ended does nothing.

@param ct cancels the wait
@returns a task that completes when the session is detached

## DisposeAsync()
Detaches the session, ignoring a refusal or a lost connection.

@returns a task that completes when the session is detached

## EvaluateAsync(string, int, string, CancellationToken)
Evaluates an expression in a paused frame.

@param runId the run
@param frameId the frame, from `StackFrame.Id`
@param expression the JavaScript expression
@param ct cancels the wait
@returns the value
@exception Mpp.Client.Errors.MppException with code `400-55` when the expression throws or does not parse

## Id
The session's id.

## IsActive
Whether the session is still attached: false once it is detached, ended by the server or its connection is lost.

## NodeIds
The ids of the cluster nodes the session reaches, as the last reply reported them.

## PauseAsync(CancellationToken)
Pauses the next run of the project that reaches a statement, with reason `pause`.

@param ct cancels the wait
@returns a task that completes when the server accepted it

## ScopesAsync(string, int, CancellationToken)
Lists the scopes of a paused frame.

@param runId the run
@param frameId the frame, from `StackFrame.Id`
@param ct cancels the wait
@returns the scopes, innermost first

## SetBreakpointsAsync(string, IEnumerable<Breakpoint>, CancellationToken)
Replaces a procedure's breakpoints. An empty set clears them. Breakpoints of a procedure that does not exist come back unverified.

@param procedureName the procedure, which can be a library other procedures import
@param breakpoints the breakpoints
@param ct cancels the wait
@returns the breakpoints as placed

## SetScriptBreakpointsAsync(string, IEnumerable<Breakpoint>, CancellationToken)
Replaces the breakpoints of an ad-hoc script, named by its full source. A `RunScriptAsync` of exactly that text pauses at them. An empty set clears them, and a session holds breakpoints in at most 64 scripts.

@param script the script's full source
@param breakpoints the breakpoints
@param ct cancels the wait
@returns the breakpoints as placed, with the hash the server keys them by

## SourceAsync(string, string, CancellationToken)
Reads the source of a module a paused run executes.

@param runId the run
@param module the module, such as `procedures/pricing`
@param ct cancels the wait
@returns the source

## StackTraceAsync(string, int, int, CancellationToken)
Reads a paused run's stack.

@param runId the run
@param startFrame the first frame to return, 0 for the innermost
@param levels how many frames to return, 0 for all
@param ct cancels the wait
@returns the frames, innermost first

## VariablesAsync(string, int, VariablesOptions, CancellationToken)
Lists the variables of a scope, or the children of a value.

@param runId the run
@param variablesReference a handle from `DebugScope`, `DebugVariable` or `DebugEvaluation`
@param options which children to return, or null for all
@param ct cancels the wait
@returns the variables
