A pending or dead-lettered trigger run.

@param TriggerRunId the id `TriggerRuns.ResolveAsync` takes
@param Status `PENDING` or `DEAD_LETTERED`
@param Project the project
@param Collection the collection
@param TriggerName the trigger's name
@param ProcedureName the procedure it runs
@param Event the write event
@param Attempts the attempts made so far
@param LastError the last failure
@param Raw the row as the server sent it

## TriggerRun(string, string, string, string, string, string, string, long, string, Document)
Creates the description.

@param TriggerRunId the run's id
@param Status `PENDING` or `DEAD_LETTERED`
@param Project the project
@param Collection the collection
@param TriggerName the trigger's name
@param ProcedureName the procedure it runs
@param Event the write event
@param Attempts the attempts made so far
@param LastError the last failure
@param Raw the row as the server sent it

## Attempts
The attempts made so far.

## Collection
The collection, or null.

## Project
The project, or null.

## Event
The write event that fired the trigger, or null.

## LastError
The last failure, or null.

## ProcedureName
The procedure the trigger runs, or null.

## Raw
The row as the server sent it.

## TriggerRunId
The id `TriggerRuns.ResolveAsync` takes.

## Status
`PENDING` or `DEAD_LETTERED`.

## TriggerName
The trigger's name, or null.
