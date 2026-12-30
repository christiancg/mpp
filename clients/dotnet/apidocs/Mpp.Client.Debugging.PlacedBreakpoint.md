Where the server placed one breakpoint.

@param Id the id `DebugStoppedEvent.BreakpointIds` reports
@param Line the line it was placed on
@param Verified whether a statement was found for it
@param Message why it is not verified, or null

## PlacedBreakpoint(int, int, bool, string)
Creates the placement.

@param Id the breakpoint's id
@param Line the line it was placed on
@param Verified whether a statement was found for it
@param Message why it is not verified, or null

## Id
The id `DebugStoppedEvent.BreakpointIds` reports.

## Line
The line the breakpoint was placed on, which can be after the one asked for.

## Message
Why the breakpoint is not verified, or null.

## Verified
Whether a statement was found at or after the line.
