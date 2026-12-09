# AsyncSharedModules

The server's shared modules: SimpleJS modules an admin saves once and shares with a list of projects, or with every
project. A script of a project a module is shared with imports it as `shared/<name>`.

The sync class `SharedModules` has the same members; its methods block and return the value directly.

## save

Saves a shared module. Saving an existing name replaces it; with `if_version`, only while the module is still at that
version, and `0` only while it doesn't exist. Admin only.

Returns:
    the module's new version

Raises:
    ForbiddenError: the caller is not an admin (`403-1`)
    NotFoundError: a listed project doesn't exist (`404-4`)
    ConflictError: an `if_version` that no longer holds (`409-8`)
    MppError: a `shared/` import that doesn't resolve (`400-18`), a refused import (`400-56`), or more than
    `maxSharedModules` (`400-57`)

## delete

Deletes a shared module by name; scripts that still import it fail when they run. Deleting a missing module is not
an error. Admin only.

## list

Lists the shared modules the caller can see. Any authenticated user can list.

Args:
    project: only the modules this project can import
    include_source: also return each module's source; a non-admin needs script `MANAGE` on `project`

Raises:
    ForbiddenError: the caller can't see `project` (`403-1`), or may not read the source (`403-6`)
    NotFoundError: `project` doesn't exist (`404-4`)
