One project. Obtained from `MppClient.Project`.

A handle sends nothing when created; every method borrows a pooled connection for the length of one request.

## Collection(string)
Returns a collection whose documents are `Document` values.

@param name the collection name: 3 to 64 characters from `A-Z a-z 0-9 _ -`
@returns the collection handle
@exception System.ArgumentException when the name is not valid

## Collection<T>(string, IDocumentCodec<T>)
Returns a collection whose documents are mapped to `T`.

@typeparam T the type documents are mapped to
@param name the collection name: 3 to 64 characters from `A-Z a-z 0-9 _ -`
@param codec how `T` maps to and from a document; when null, a `JsonCodec<T>` over `ClientSettings.Json`
@returns the collection handle
@exception System.ArgumentException when the name is not valid, or `T` does not map to a JSON object

## CreateAsync(CancellationToken)
Creates the project.

@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@exception Mpp.Client.Errors.ConflictException with code `409-2` when it already exists

## CreateAsync(IReadOnlyDictionary<ProjectQuota, long>, CancellationToken)
Creates the project with its own quotas. Quotas left out follow the server default; an empty map sends none.

@param quotas the project's limits, each a whole number of at least 0
@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@exception System.ArgumentOutOfRangeException when a limit is negative
@exception Mpp.Client.Errors.ConflictException with code `409-2` when it already exists
@exception Mpp.Client.Errors.ForbiddenException with code `403-8` when a user who is not an admin sets a limit above the server default
@exception Mpp.Client.Errors.MppException with code `400-63` when the server refuses a limit

## DebugAsync(DebugOptions, CancellationToken)
Attaches a remote debugger to the project's scripts on a dedicated connection. Runs that reach one of its breakpoints pause and are reported to `DebugOptions.OnEvent` as `DebugStoppedEvent`.

@param options the kinds of run to stop and the event callbacks, or null to stop every kind and report nothing
@param ct cancels the attach
@returns the session; dispose it to detach
@exception Mpp.Client.Errors.ForbiddenException with code `403-7` when debugging is disabled on the server, or `403-1` without the script permission
@exception Mpp.Client.Errors.UnavailableException with code `503-23` when the server holds the maximum number of sessions

## DropAsync(CancellationToken)
Drops the project with every collection, index, schema, procedure, trigger and schedule in it.

@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@exception Mpp.Client.Errors.NotFoundException with code `404-4` when it does not exist

## Entrypoints()
Returns the project's HTTP entrypoints.

@returns the entrypoints facade

## Files()
Returns the project's files.

@returns the files facade

## ListCollectionsAsync(CancellationToken)
Lists the project's collections.

@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@returns the collection names

## ListTriggersAsync(CancellationToken)
Lists the triggers of every collection in the project.

@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@returns the triggers, each with its `Collection`

## Middlewares()
Returns the project's HTTP middlewares.

@returns the middlewares facade

## StaticMounts()
Returns the project's static mounts.

@returns the static mounts facade

## Procedures()
Returns the project's procedures.

@returns the procedures facade

## Resources()
Returns the project's resources: configs, secrets and services its scripts reach through the `resources` module.

@returns the resources facade

## RunScriptAsync(string, Document, CancellationToken)
Runs a script on the server's embedded JavaScript engine (`RUN_SCRIPT`). It needs the script permission and `scriptsEnabled` on the server.

@param script the script source
@param args the value the script imports as `args`, or null for none
@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@returns the script's value and log lines
@exception Mpp.Client.Errors.ForbiddenException with code `403-2` when scripts are disabled on the server

## Schedules()
Returns the project's scheduled procedures.

@returns the schedules facade

## SetOwnersAsync(IEnumerable<string>, CancellationToken)
Replaces the project's owners. Admin only.

@param owners the user names of the new owners
@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown

## SetQuotasAsync(IReadOnlyDictionary<ProjectQuota, long?>, CancellationToken)
Changes the project's quotas (`SET_PROJECT_QUOTAS`). Admin or project owner. Quotas left out keep their value; a null value drops the override, so that quota follows the server default again.

@param quotas the limits to change, each a whole number of at least 0 or null to reset it; at least one
@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@returns every quota as it is now in effect
@exception System.ArgumentException when no quota is named
@exception System.ArgumentOutOfRangeException when a limit is negative
@exception Mpp.Client.Errors.ForbiddenException with code `403-8` when an owner who is not an admin sets a limit above the server default, or `403-1` for anyone else
@exception Mpp.Client.Errors.NotFoundException with code `404-4` when the project does not exist

## StatsAsync(CancellationToken)
Reads the statistics of every project the user can see (`GET_PROJECT_STATS`), one entry each under `projects`. For an admin, an owner or a user with the script permission `Manage`, this project's entry also carries `liveStreams`: the open streams of its live entrypoints, in total and per entrypoint, across the cluster. It also carries `quotas`: per quota, by its camelCase name, the `limit`, `unlimited`, `overridden` and the current `used`, which is absent when it could not be read.

@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@returns the statistics as the server reports them

## Name
The project's name.
