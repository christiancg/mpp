The reply to `DebugSession.SetScriptBreakpointsAsync`: the ad-hoc script's breakpoints as placed.

@param SourceHash the SHA-256 of the script, which the server keys its breakpoints by
@param Breakpoints the placements, in request order
@param NodeIds the ids of the cluster nodes the session reaches

## ScriptBreakpointsSet(string, IReadOnlyList<PlacedBreakpoint>, IReadOnlyList<string>)
Creates the reply.

@param SourceHash the SHA-256 of the script
@param Breakpoints the placements
@param NodeIds the ids of the cluster nodes the session reaches

## Breakpoints
The placements, in request order.

## NodeIds
The ids of the cluster nodes the session reaches.

## SourceHash
The SHA-256 (hex) of the script, the `SourceHash` its run's `main` frames report.
