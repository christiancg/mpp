# DebugBreakpoint

A breakpoint to place in a procedure.

## line

The 1-based line; the breakpoint lands on the first statement at or after it.

## condition

An expression; the run stops only when it is truthy.

## hitCondition

How many hits to skip, such as `>= 2`.

## logMessage

Turns the breakpoint into a logpoint: the message, with `{expression}` parts evaluated, is sent as an `output` event
and the run does not stop.
