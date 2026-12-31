A script running on the server.

@param runId the id `ScriptRuns.cancel` takes
@param nodeId the id of the cluster node it runs on, `local` on a standalone server
@param kind `RUN_SCRIPT`, `CALL_PROCEDURE`, a trigger or a schedule
@param project its project
@param name the procedure, trigger or schedule name
@param username who started it
@param ageMs how long it has run
@param raw the row as the server sent it
