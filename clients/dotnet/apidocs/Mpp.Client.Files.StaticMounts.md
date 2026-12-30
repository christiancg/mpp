The static mounts of one project. Obtained from `Project.StaticMounts()`.

A static mount publishes a directory of the project's files over the HTTP listener: a `GET` or `HEAD` under its `PathPrefix` that no entrypoint answers is served from the directory, the mount with the longest matching prefix winning. A mount runs no script; its definer needs read access to the project's files. Saving or deleting one needs the script permission `Manage`, and listing them needs `Read`.

## DeleteAsync(string, CancellationToken)
Deletes a static mount. The server answers OK whether or not it existed, and never deletes the files it served.

@param name the mount
@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@exception Mpp.Client.Errors.ForbiddenException with code `403-5` when the mount belongs to another user and the caller is neither an owner nor an admin

## ListAsync(CancellationToken)
Lists the project's static mounts.

@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@returns the mounts, each with the URL path it is served under

## SaveAsync(StaticMountDefinition, CancellationToken)
Saves a static mount, creating it or replacing the stored one.

@param definition the mount
@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@returns the mount's new version
@exception Mpp.Client.Errors.MppException with code `400-53` when the name, the path prefix, the directory, the index or fallback file or the cache control is not valid, or `400-54` when the project already has `maxStaticMountsPerProject` mounts
@exception Mpp.Client.Errors.ConflictException with code `409-24` when another mount of the project already serves the same path prefix, or `409-8` when `IfVersion` does not match the stored version
