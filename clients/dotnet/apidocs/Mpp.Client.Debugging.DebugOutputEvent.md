A line a run wrote with `console.log`, or a logpoint's message.

@param SessionId the session's id
@param RunId the run
@param Category `console` or `logpoint`
@param Text the line
@param Raw the frame as the server sent it

## DebugOutputEvent(string, string, string, string, Document)
Creates the event.

@param SessionId the session's id
@param RunId the run
@param Category `console` or `logpoint`
@param Text the line
@param Raw the frame as the server sent it

## Category
Where the line came from: `console` or `logpoint`.

## Text
The line.
