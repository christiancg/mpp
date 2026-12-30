A run the session saw finished.

@param SessionId the session's id
@param RunId the run
@param Outcome `OK`, `ERROR` or `CANCELLED`
@param Raw the frame as the server sent it

## DebugEndedEvent(string, string, string, Document)
Creates the event.

@param SessionId the session's id
@param RunId the run
@param Outcome how it finished
@param Raw the frame as the server sent it

## Outcome
How the run finished: `OK`, `ERROR` or `CANCELLED`.
