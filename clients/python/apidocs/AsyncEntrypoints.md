# AsyncEntrypoints

The HTTP entrypoints of a project: routes that run a stored procedure for an HTTP request.

The sync class `Entrypoints` has the same members; its methods block and return the value directly.

## save

Saves an entrypoint; it takes exactly one of `procedure_name` and an inline `procedure`.

An inline procedure is saved with the entrypoint. Its own `if_version` guards the stored procedure, and 0 refuses to replace
one (`409-8`); the entrypoint's `if_version` does not cover it.

Returns:
    the entrypoint's new version and the version of the procedure it runs

Raises:
    ValueError: neither or both of `procedure_name` and `procedure`
    ConflictError: another entrypoint of the project serves the same method and path (`409-19`)

## delete

Deletes an entrypoint by name; an inline procedure it saved stays.

## list

Lists the project's entrypoints.

## close_live_streams

Closes the open streams of the project's live entrypoints, or only those of the entrypoint named, across the cluster.
Needs admin, project ownership or script `MANAGE` on the project.

Returns:
    how many streams were closed

Raises:
    NotFoundError: the project does not exist (`404-4`)
