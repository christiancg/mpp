A script running on the server.

@param RunId the id `ScriptRuns.CancelAsync` takes
@param NodeId the id of the cluster node it runs on, `local` on a standalone server
@param Kind `RUN_SCRIPT`, `CALL_PROCEDURE`, a trigger or a schedule
@param Project its project
@param Name the procedure, trigger or schedule name
@param Username who started it
@param AgeMs how long it has run in milliseconds
@param Raw the row as the server sent it

## ScriptRun(string, string, string, string, string, string, long, Document)
Creates the description.

@param RunId the run's id
@param NodeId the id of the cluster node it runs on, `local` on a standalone server
@param Kind the kind of run
@param Project its project
@param Name the procedure, trigger or schedule name
@param Username who started it
@param AgeMs how long it has run in milliseconds
@param Raw the row as the server sent it

## AgeMs
How long the run has lasted, in milliseconds.

## Project
The run's project, or null.

## Kind
The kind of run: `RUN_SCRIPT`, `CALL_PROCEDURE`, a trigger or a schedule.

## Name
The procedure, trigger or schedule name, or null for an ad-hoc script.

## NodeId
The id of the cluster node the run is on, `local` on a standalone server.

## Raw
The row as the server sent it.

## RunId
The id `ScriptRuns.CancelAsync` takes.

## Username
Who started the run, or null.
