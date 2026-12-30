A run paused. It stays paused until `DebugSession.control` moves it on, the session detaches or the pause
limit releases it.

@param sessionId the session
@param runId the paused run
@param nodeId the id of the cluster node the run executes on, `local` on a standalone server
@param kind the run's kind, a `DebugRunKind` name
@param procedureName the procedure the run started from
@param reason why it paused: `breakpoint`, `step`, `pause`, `debugger` or `exception`
@param breakpointIds the breakpoints that matched
@param module the module it paused in
@param line the 1-based line
@param column the 1-based column
@param holdsLocks `true` when the run holds collection locks, so other writers wait for it
@param errorName the thrown error's name, when the reason is `exception`
@param errorMessage the thrown error's message, when the reason is `exception`
@param conditionError the error a breakpoint condition threw
