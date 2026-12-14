# AsyncResources

The resources of a project: named, versioned values its scripts read through the `resources` module. A `config`
holds any JSON value, a `secret` a value the server seals and never returns, and a `service` a long-running module,
one instance per node, whose exported functions other scripts call.

The sync class `Resources` has the same members; its methods block and return the value directly.

## save

Saves a resource. Saving an existing name replaces it; with `if_version`, only while the resource is still at that
version, and `0` only while it doesn't exist. A resource never changes kind. Saving a service makes the caller its
definer. Needs script `MANAGE` on the project.

Returns:
    the resource's new version

Raises:
    ForbiddenError: scripting is disabled (`403-2`), or the service is someone else's (`403-5`)
    NotFoundError: the project doesn't exist (`404-4`)
    ConflictError: an `if_version` that no longer holds (`409-8`), or a name that collides on disk with another
    resource's (`409-11`)
    MppError: an invalid definition, such as a kind change or a missing or too large value (`400-58`), more than
    `maxResourcesPerProject` (`400-59`), a service that doesn't parse (`400-13`) or whose imports don't resolve
    (`400-18`), or a secret the server could not seal (`500-48`)

## delete

Deletes a resource by name; deleting a service stops its instances. Needs script `MANAGE` on the project.

Raises:
    NotFoundError: no resource with that name (`404-16`)
    ForbiddenError: the service is someone else's (`403-5`)

## list

Lists the project's resources. A secret's value is never listed, to anyone. Needs `READ` on the project.

Args:
    names: only the resources with these names
    include_values: also return each config's value and each service's source; needs script `MANAGE`

Raises:
    ForbiddenError: `include_values` without script `MANAGE` (`403-6`)
