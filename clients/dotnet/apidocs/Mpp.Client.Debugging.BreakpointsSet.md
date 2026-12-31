The reply to `DebugSession.SetBreakpointsAsync`: the procedure's breakpoints as placed.

@param ProcedureName the procedure
@param Version the procedure's version, -1 when it does not exist
@param SourceHash the SHA-256 of the source the lines refer to, or null
@param Breakpoints the placements, in request order
@param NodeIds the ids of the cluster nodes the session reaches

## BreakpointsSet(string, long, string, IReadOnlyList<PlacedBreakpoint>, IReadOnlyList<string>)
Creates the reply.

@param ProcedureName the procedure
@param Version the procedure's version
@param SourceHash the hash of its source, or null
@param Breakpoints the placements
@param NodeIds the ids of the cluster nodes the session reaches

## Breakpoints
The placements, in request order.

## NodeIds
The ids of the cluster nodes the session reaches.

## ProcedureName
The procedure the breakpoints belong to.

## SourceHash
The SHA-256 (hex) of the source the lines refer to, or null when the procedure does not exist.

## Version
The procedure's version, or -1 when it does not exist, in which case every breakpoint comes back unverified.
