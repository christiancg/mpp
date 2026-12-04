# DebugStoppedEvent

A run paused.

## event

`stopped`.

## sessionId

The session's id.

## runId

The paused run, for the requests that inspect or resume it.

## node

The node the run is on.

## kind

The run's kind, a `DebugRunKind`.

## procedure

The procedure the run started in.

## reason

Why it paused: `breakpoint`, `step`, `pause`, `debugger` or `exception`.

## breakpointIds

The breakpoints it stopped at.

## module

The module it stopped in.

## line

The 1-based line.

## column

The 1-based column.

## holdsLocks

Whether the run holds collection locks while it is paused, as a trigger or a before-write hook does.

## exceptionName

The thrown error's name, when `reason` is `exception`.

## exceptionMessage

The thrown error's message, when `reason` is `exception`.

## conditionError

Why a breakpoint's condition could not be evaluated.
