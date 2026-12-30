# StaticMounts

The static mounts of one project: each serves a directory of the project's files over HTTP, on the server's `httpPort`
at `/{project}{pathPrefix}`.

Obtained from `Project.staticMounts()`. Saving and deleting need script `MANAGE`; listing needs `READ`.

## save

Creates or replaces a static mount. Two mounts of a project cannot share a path prefix: the second is refused with
`409-24`.

@param definition the mount
@returns its new version

## delete

Deletes a static mount. Deleting one that does not exist succeeds. Its directory and files stay.

@param name the mount to delete

## list

@returns the static mounts
