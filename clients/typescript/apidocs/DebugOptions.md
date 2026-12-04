# DebugOptions

The settings and the handlers of a debug session.

## onEvent

Called for every event the server pushes, in order; an async handler finishes before the next event starts.

@param event the event
@param session the session that received it

## onEnded

Called once when the session ends.

@param reason `undefined` after `detach` or a client close, `DebugSessionEndedError` when the server ended it, or
the connection's failure
