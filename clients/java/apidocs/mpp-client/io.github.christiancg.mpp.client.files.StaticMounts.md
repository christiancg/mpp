The static mounts of one project, each serving a directory of the project's files as they are over the HTTP listener, at
`/{project}{pathPrefix}`. Saving and deleting one needs script MANAGE on the project, listing them READ. Obtained from
`Project.staticMounts()`.

## StaticMounts(ClientContext, String)

Internal: use `Project.staticMounts()`.

@param context the client's internal context
@param project the project

## save(StaticMountDefinition)

Creates the mount, or replaces the one with the same name.

@param mount the mount
@return its new version
@throws io.github.christiancg.mpp.client.error.ConflictException with `STATIC_MOUNT_PREFIX_CONFLICT` when another mount of
the project serves the same path prefix

## delete(String)

@param name the mount; the files it served stay

## list()

@return the project's mounts
