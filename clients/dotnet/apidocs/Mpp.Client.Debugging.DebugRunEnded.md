A run the session saw finished.

@param SessionId the session's id
@param RunId the run
@param Outcome `ok`, `error` or `cancelled`
@param Raw the frame as the server sent it

## DebugRunEnded(string, string, string, Document)
Creates the event.

@param SessionId the session's id
@param RunId the run
@param Outcome how it finished
@param Raw the frame as the server sent it

## Outcome
How the run finished: `ok`, `error` or `cancelled`.
