# ScriptBreakpointsSet

The reply to `DebugSession.setScriptBreakpoints`.

## sourceHash

The sha-256 hex of the script's source. Stack frames of a run of that script report the module `main` with this hash
as their `sourceHash`.

## breakpoints

Where each breakpoint landed, in the order they were sent; a script that does not parse leaves every one unverified,
with the syntax error as its message.

## nodeIds

The ids of the nodes the session is installed on.
