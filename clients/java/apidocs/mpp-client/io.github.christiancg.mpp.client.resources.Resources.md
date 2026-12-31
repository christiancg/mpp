The resources of one project: named, versioned objects its scripts reach through the `resources` module. A `CONFIG`
holds any JSON value, a `SECRET` a value sealed on the server and never sent back, and a `SERVICE` a long-running module
whose exported functions other scripts call. Saving and deleting one needs script MANAGE on the project, listing them
READ. Obtained from `Project.resources()`.

```java
shop.resources().save(ResourceDefinition.secret("stripeKey", "sk_live_123").build());
shop.resources().save(ResourceDefinition.service("pgPool", source)
        .options(ServiceOptions.builder().callTimeoutMs(5000).build()).build());
```

## Resources(ClientContext, String)

Internal: use `Project.resources()`.

@param context the client's internal context
@param project the project

## save(ResourceDefinition)

Creates the resource, or replaces the one with the same name. A resource never changes kind: delete it first.

@param resource the resource
@return its new version
@throws io.github.christiancg.mpp.client.error.MppException with `INVALID_RESOURCE` when the definition is not valid
or names an existing resource of another kind, or `TOO_MANY_RESOURCES` when the project is full
@throws io.github.christiancg.mpp.client.error.ConflictException with `DEFINITION_VERSION_CONFLICT` when `ifVersion`
does not match the stored version
@throws io.github.christiancg.mpp.client.error.ForbiddenException with `DEFINITION_OWNED_BY_OTHER_DEFINER` when the
service was saved by someone else and the user is neither an owner nor an admin

## delete(String)

Deletes the resource; deleting a service stops its instances.

@param name the resource
@throws io.github.christiancg.mpp.client.error.NotFoundException with `RESOURCE_NOT_FOUND` when it does not exist

## list()

@return the project's resources, without config values or service sources

## list(boolean)

@param includeValues whether to include each config's value and each service's source, which needs script MANAGE on
the project; a secret's value is never returned
@return the project's resources
@throws io.github.christiancg.mpp.client.error.ForbiddenException with `SOURCE_REQUIRES_MANAGE` when values are asked
for without script MANAGE

## list(List, boolean)

@param names the resources to list; the others are left out
@param includeValues whether to include each config's value and each service's source, which needs script MANAGE on
the project; a secret's value is never returned
@return the named resources that exist
@throws io.github.christiancg.mpp.client.error.ForbiddenException with `SOURCE_REQUIRES_MANAGE` when values are asked
for without script MANAGE
