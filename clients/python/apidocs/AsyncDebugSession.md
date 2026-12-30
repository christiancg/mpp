# AsyncDebugSession

A script debug session attached with `debug`. Every request travels on the session's own connection; detaching
releases the paused runs and closes that connection.

The sync class `DebugSession` has the same members; its methods block and return the value directly.

## id

The server's id of the session.

## node_ids

The ids of the cluster nodes the session reached when it was last attached or configured.

## is_active

Whether the session can still be used: not detached, not ended and its connection still open.

## configure

Changes the run kinds that can pause and whether a run pauses where it throws; returns the ids of the nodes reached.

## set_breakpoints

Replaces the breakpoints of one procedure (an empty list clears them) and returns where each one was placed.

## set_script_breakpoints

Replaces the breakpoints of one ad-hoc script, named by its full source (an empty list clears them), and returns where
each one was placed with the SHA-256 the server keys them by. A `run_script` of exactly that text pauses at them; a
session holds breakpoints in at most 64 scripts.

## control

Resumes, steps or releases a paused run, or pauses a running one, with a `DebugAction`.

## pause

Pauses the given run, or without a run id the next run of the session that reaches a statement.

## stack_trace

Returns the frames of a paused run, from `start_frame` and at most `levels` of them (0 for all).

## scopes

Returns the scopes of a frame of a paused run.

## variables

Returns the variables behind a `variables_reference`, optionally only the `indexed` or `named` ones (`filter_`) and a page
of them.

## evaluate

Evaluates an expression in a frame of a paused run. An expression that throws or does not parse raises `400-55`.

## source

Returns the source of a module of a paused run, such as `procedures/pricing`.

## detach

Detaches the session and closes its connection. Detaching twice, or after the session ended, sends nothing.

## __aenter__

Returns the session itself.

## __aexit__

Detaches the session.
