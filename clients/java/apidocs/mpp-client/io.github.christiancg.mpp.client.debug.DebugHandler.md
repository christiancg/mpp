Receives the pushed events of a debug session. Every method runs on the session's dispatcher thread; a method
that throws is reported to `onError` and the session goes on.

## onEvent(DebugEvent)

@param event a `DebugStoppedEvent`, `DebugContinuedEvent`, `DebugOutputEvent`, `DebugEndedEvent`,
`DebugReleasedEvent` or `DebugUnknownEvent`

## onEnded(DebugSessionEndedException)

Called once when the server ends the session on its own, for example because it is shutting down.

@param reason the server's `410-2` frame

## onError(Throwable)

Called when a handler method threw or the session's connection was lost. A lost connection ends the session:
attach again to resume.

@param error what went wrong
