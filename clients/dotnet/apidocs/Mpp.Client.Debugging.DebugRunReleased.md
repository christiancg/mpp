The server let a paused run go on without the debugger.

@param SessionId the session's id
@param RunId the run
@param Reason `pauseLimit`, `detached` or `sessionEnded`
@param Raw the frame as the server sent it

## DebugRunReleased(string, string, string, Document)
Creates the event.

@param SessionId the session's id
@param RunId the run
@param Reason why it was released
@param Raw the frame as the server sent it

## Reason
Why the run was released: `pauseLimit` (it stayed paused longer than `scriptDebugMaxPauseMs`), `detached` or `sessionEnded`.
