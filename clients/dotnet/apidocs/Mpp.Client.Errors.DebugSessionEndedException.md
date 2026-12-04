The server ended a debug session (`410-2`), for example because it is shutting down. Reported to `DebugOptions.OnEnded`.

## DebugSessionEndedException()
Creates an exception with a default message.

## DebugSessionEndedException(string)
Creates an exception with a message.

@param message the message

## DebugSessionEndedException(string, Exception)
Creates an exception with a message and the exception that caused it.

@param message the message
@param innerException the cause, or null

## DebugSessionEndedException(string, string, Status?, string, Exception)
Creates an exception from a server refusal.

@param message the message
@param rawCode the server's error code such as `404-4`, or null
@param status the reply's status, or null
@param operation the operation that was refused, or null
@param innerException the cause, or null
