A run paused. While it stays paused, `StackTraceAsync`, `ScopesAsync`, `VariablesAsync`, `EvaluateAsync` and `SourceAsync` inspect it and `ControlAsync` resumes it.

@param SessionId the session's id
@param RunId the run, which every inspection and control call takes
@param NodeId the id of the cluster node the run is on
@param Kind the kind of run, such as `CALL_PROCEDURE` or `ENTRYPOINT`
@param ProcedureName the procedure the run started from
@param Reason `breakpoint`, `step`, `pause`, `debugger` or `exception`
@param BreakpointIds the breakpoints that were hit
@param Module the module it stopped in, such as `procedures/pricing`
@param Line the 1-based line
@param Column the 1-based column
@param HoldsLocks whether the run holds collection locks while paused
@param ErrorName the thrown error's name, when the reason is `exception`
@param ErrorMessage the thrown error's message, when the reason is `exception`
@param ConditionError the error a breakpoint condition threw, or null
@param Raw the frame as the server sent it

## DebugStoppedEvent(string, string, string, string, string, string, IReadOnlyList<int>, string, int, int, bool, string, string, string, Document)
Creates the event.

@param SessionId the session's id
@param RunId the run
@param NodeId the id of the cluster node the run is on
@param Kind the kind of run
@param ProcedureName the procedure the run started from
@param Reason why it stopped
@param BreakpointIds the breakpoints that were hit
@param Module the module it stopped in
@param Line the 1-based line
@param Column the 1-based column
@param HoldsLocks whether the run holds collection locks
@param ErrorName the thrown error's name, or null
@param ErrorMessage the thrown error's message, or null
@param ConditionError the error a breakpoint condition threw, or null
@param Raw the frame as the server sent it

## BreakpointIds
The ids of the breakpoints that were hit, empty unless the reason is `breakpoint`.

## Column
The 1-based column.

## ConditionError
The error a breakpoint's condition threw, which stops the run as if the condition held; null otherwise.

## ErrorMessage
The thrown error's message when the reason is `exception`, or null.

## ErrorName
The thrown error's name when the reason is `exception`, such as `TypeError`, or null.

## HoldsLocks
Whether the run holds collection locks while paused, as a before trigger does; other writes to those collections wait until it resumes.

## Kind
The kind of run: `RUN_SCRIPT`, `CALL_PROCEDURE`, `TRIGGER`, `SCHEDULE`, `BEFORE_TRIGGER`, `ENTRYPOINT` or `MIDDLEWARE`.

## Line
The 1-based line.

## Module
The module the run stopped in, such as `procedures/pricing`.

## NodeId
The id of the cluster node the run is on, `local` on a standalone server.

## ProcedureName
The procedure the run started from, or null for an ad-hoc script.

## Reason
Why the run stopped: `breakpoint`, `step`, `pause`, `debugger` (a `debugger` statement) or `exception`.
