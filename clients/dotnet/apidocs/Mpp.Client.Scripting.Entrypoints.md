The HTTP entrypoints of one project. Obtained from `Project.Entrypoints()`.

An entrypoint maps an HTTP method and path to a stored procedure, so a plain HTTP client can run it on the server's `httpPort`. It runs with its definer's permissions. Saving one needs the script permission `Manage`.

## CloseLiveStreamsAsync(string, CancellationToken)
Closes the open streams of the project's live entrypoints, on every node of a cluster. Each stream gets an `end` event and its connection closes. A browser's `EventSource` reconnects after its `retry` delay, so to keep a client away, disable or delete the entrypoint first. Needs an admin, an owner of the project or the script permission `Manage`.

@param entrypointName the live entrypoint whose streams to close, or null for every live entrypoint of the project
@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@returns how many streams were told to end; 0 when none was open. A node that does not answer is left out of the count
@exception Mpp.Client.Errors.ForbiddenException with code `403-1` when the caller may not manage the project's scripts
@exception Mpp.Client.Errors.NotFoundException with code `404-4` when the project does not exist

## DeleteAsync(string, CancellationToken)
Deletes an entrypoint. The server answers OK whether or not it existed, and never deletes its procedure.

@param name the entrypoint
@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@exception Mpp.Client.Errors.ForbiddenException with code `403-5` when the entrypoint runs as another user and the caller is neither an owner nor an admin

## ListAsync(CancellationToken)
Lists the entrypoints.

@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@returns the entrypoints

## SaveAsync(EntrypointDefinition, CancellationToken)
Saves an entrypoint, creating it or replacing the stored one. An inline `Procedure` is saved first as an ordinary procedure, and stays saved if the entrypoint cannot be written.

@param definition the entrypoint; exactly one of `ProcedureName` and `Procedure` must be set
@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@returns the new version and the version of the procedure it runs
@exception System.ArgumentException when both or neither of `ProcedureName` and `Procedure` are set
@exception Mpp.Client.Errors.ConflictException with code `409-19` when another entrypoint of the project already serves the same method and path, or `409-8` when `IfVersion`, or the inline procedure's own, does not match the stored version
