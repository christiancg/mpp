An event the server pushes to a debug session. The known events arrive as the subclasses `DebugStoppedEvent`, `DebugContinuedEvent`, `DebugOutputEvent`, `DebugEndedEvent` and `DebugReleasedEvent`; any other arrives as a plain `DebugEvent`.

@param SessionId the session's id
@param Event the event's wire name, such as `stopped`
@param RunId the run it is about, or null
@param Raw the frame as the server sent it

## DebugEvent(string, string, string, Document)
Creates the event.

@param SessionId the session's id
@param Event the event's wire name
@param RunId the run it is about, or null
@param Raw the frame as the server sent it

## Event
The event's wire name: `stopped`, `continued`, `output`, `ended` or `released`.

## Raw
The frame as the server sent it.

## RunId
The run the event is about, or null.

## SessionId
The session's id.
