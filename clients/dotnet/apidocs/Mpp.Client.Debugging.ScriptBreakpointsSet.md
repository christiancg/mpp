The reply to `DebugSession.SetScriptBreakpointsAsync`: the ad-hoc script's breakpoints as placed.

@param ScriptHash the SHA-256 of the script, which the server keys its breakpoints by
@param Breakpoints the placements, in request order
@param Nodes the cluster nodes the session reaches

## ScriptBreakpointsSet(string, IReadOnlyList<BreakpointPlacement>, IReadOnlyList<string>)
Creates the reply.

@param ScriptHash the SHA-256 of the script
@param Breakpoints the placements
@param Nodes the cluster nodes the session reaches

## Breakpoints
The placements, in request order.

## Nodes
The cluster nodes the session reaches.

## ScriptHash
The SHA-256 (hex) of the script, the `SourceHash` its run's `main` frames report.
