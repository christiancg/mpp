# AsyncScriptRuns

The scripts running on the node.

The sync class `ScriptRuns` has the same members; its methods block and return the value directly.

## list

Lists the running scripts.

## cancel

Cancels a running script.

Returns:
    whether a script with that run id was cancelled

## close_live_streams

Closes every open live-entrypoint stream on the server, whatever its project.

Returns:
    how many streams were closed
