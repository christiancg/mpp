A pending or dead-lettered trigger run.

@param runId the id `TriggerRuns.resolve` takes
@param status `PENDING`, `DEAD_LETTERED` or `STAGED`
@param project the project
@param collection the collection
@param triggerName the trigger's name
@param procedureName the procedure it runs
@param event the write event
@param attempts attempts made so far
@param lastError the last failure
@param raw the row as the server sent it
