The answer to `DebugSession.setBreakpoints`: the procedure's breakpoints as placed.

@param procedureName the procedure
@param version the procedure's version, `-1` when it does not exist yet
@param sourceHash the SHA-256 of the source the lines refer to
@param breakpoints every breakpoint, in request order
@param nodeIds the ids of the cluster nodes that hold the session

## procedureExists()

@return `false` when the breakpoints wait for a procedure that is not saved yet
