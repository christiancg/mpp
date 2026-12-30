# BreakpointsSet

The reply to `DebugSession.setBreakpoints`.

## procedureName

The procedure.

## version

The procedure's version, or -1 when it does not exist.

## sourceHash

The sha-256 hex of the procedure's source, to compare with a local copy.

## breakpoints

Where each breakpoint landed, in the order they were sent.

## nodeIds

The ids of the nodes the session is installed on.
