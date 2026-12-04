# DebugFrame

One frame of a paused run's stack.

## id

The frame's id, for `scopes` and `evaluate`.

## name

The function's name.

## module

The module the frame runs in, such as `procedures/pricing`.

## line

The 1-based line.

## column

The 1-based column.

## sourceHash

The sha-256 hex of the module's source, when it is a stored procedure.
