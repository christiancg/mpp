A breakpoint to place on a line of a procedure. Pass a set of them to `DebugSession.SetBreakpointsAsync`.

@param Line the 1-based line; the server moves it to the first statement at or after it

## Breakpoint(int)
Creates a breakpoint.

@param Line the 1-based line

## Condition
An expression evaluated in the paused frame; the run stops only when it is truthy. Null always stops.

## HitCondition
How many hits to let through before stopping, such as `>= 2`, `== 3` or `% 2`. Null stops on every hit.

## Line
The 1-based line.

## LogMessage
A message logged instead of stopping, as a `DebugOutputEvent` event with category `logpoint`; `{expression}` parts are evaluated. Null makes it an ordinary breakpoint.
