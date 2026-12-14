The resources of one project. Obtained from `Project.Resources()`.

A resource is a named, versioned object every script of the project reaches through the built-in `resources` module: a `config` holds a JSON value, a `secret` a value the server seals and never returns, and a `service` a long-running module whose exported functions other scripts call, such as a connection pool. Saving or deleting one needs the script permission `Manage`, and listing them needs `Read`.

## DeleteAsync(string, CancellationToken)
Deletes a resource. Deleting a service stops its instances.

@param name the resource
@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@exception Mpp.Client.Errors.NotFoundException with code `404-16` when the project has no such resource
@exception Mpp.Client.Errors.ForbiddenException with code `403-5` when the resource is a service another user saved and the caller is neither an owner nor an admin

## ListAsync(IEnumerable<string>, bool, CancellationToken)
Lists the project's resources.

@param names the resources to list, or null for all of them
@param includeValues true to include each config's value and each service's source, which needs the script permission `Manage`; a secret's value is never included
@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@returns the resources
@exception Mpp.Client.Errors.ForbiddenException with code `403-6` when values were asked for without the permission to read them

## SaveAsync(ResourceDefinition, CancellationToken)
Saves a resource, creating it or replacing the stored one. A re-saved service restarts on its next call.

@param definition the resource
@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@returns the resource's new version
@exception System.ArgumentException when a service has no `Source` or has a `Value`, a config or secret has a `Source` or `Options`, or a config has no `Value`
@exception Mpp.Client.Errors.MppException with code `400-58` when the definition is not valid, such as a kind change or a secret created without a value, `400-59` when the project already has `maxResourcesPerProject` resources, `400-13` when a service's source cannot be parsed, or `500-48` when no resource key is loaded to seal a secret
@exception Mpp.Client.Errors.ForbiddenException with code `403-5` when the resource is a service another user saved and the caller is neither an owner nor an admin
@exception Mpp.Client.Errors.ConflictException with code `409-8` when `IfVersion` does not match the stored version
