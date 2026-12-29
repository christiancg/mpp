# AsyncStaticMounts

The static mounts of a project: URL path prefixes under the project's HTTP root that serve a directory of the project's
files as they are, with no procedure in between.

The sync class `StaticMounts` has the same members; its methods block and return the value directly.

## save

Saves a static mount. Saving an existing name replaces it; with `if_version`, only while the mount is still at that
version. Needs script `MANAGE` on the project.

Returns:
    the mount's new version

Raises:
    ConflictError: another mount of the project serves the same path prefix (`409-24`), or an `if_version` that no
    longer holds (`409-8`)
    MppError: an invalid prefix, directory or file name (`400-53`), or more than `maxStaticMountsPerProject` (`400-54`)

## delete

Deletes a static mount by name; the files it served stay. Deleting a missing mount is not an error. Needs script
`MANAGE` on the project.

## list

Lists the project's static mounts, each with the URL path it is served at. Needs `READ` on the project.
