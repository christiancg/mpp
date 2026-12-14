# Resources

The resources of one project: named, versioned objects every script of the project reaches through the `resources`
module. A resource's `kind` decides what it holds: a `config` any JSON value, a `secret` a value sealed on the server
and never returned, a `service` a long-running module whose exported functions other scripts call.

Obtained from `Project.resources()`. Saving and deleting need script `MANAGE`; listing needs `READ`.

## save

Creates or replaces a resource. A resource never changes kind: saving another kind under an existing name is refused
with `400-58`, so delete it first. Saving a service makes you its definer, and it runs as you.

@param definition the resource
@returns its new version

## delete

Deletes a resource. Deleting a service stops its instances.

@param name the resource to delete
@throws NotFoundError (`404-16`) when there is no such resource

## list

Lists the resources. A row of a kind this client does not know comes back as an `OtherResourceInfo`.

@param options optional: the names to list, and whether to include values
@returns the resources
@throws ForbiddenError (`403-6`) when `includeValues` is asked without script `MANAGE`
