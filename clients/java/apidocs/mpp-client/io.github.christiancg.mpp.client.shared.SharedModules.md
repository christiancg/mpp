The shared modules of the server: SimpleJS modules stored once and imported, as `shared/{name}`, by the procedures,
triggers, hooks and other scripts of the projects each one is shared with. Saving and deleting one is reserved to
admin users; any authenticated user lists the ones shared with the projects they can see. Obtained from
`MppClient.sharedModules()`.

```java
client.sharedModules().save(SharedModuleDefinition.builder("money", "export const cents = n => Math.round(n * 100);")
        .sharedWith("shop", "billing").build());
```

## SharedModules(ClientContext)

Internal: use `MppClient.sharedModules()`.

@param context the client's internal context

## save(SharedModuleDefinition)

Creates the module, or replaces the one with the same name. Admin only.

@param module the module
@return its new version
@throws io.github.christiancg.mpp.client.error.ConflictException with `PROCEDURE_VERSION_CONFLICT` when `ifVersion`
does not match the stored version
@throws io.github.christiancg.mpp.client.error.ForbiddenException with `NO_PERMISSIONS` when the user is not an admin

## delete(String)

Deletes the module, whether or not it exists. Admin only.

@param name the module

## list()

@return the modules shared with a project the user can see, without their source

## list(boolean)

@param includeSource whether to include each module's source, which only an admin may ask for without naming a
project
@return the modules shared with a project the user can see

## listFor(String)

@param project the project
@return the modules shared with the project, without their source
@throws io.github.christiancg.mpp.client.error.NotFoundException with `PROJECT_NOT_FOUND` when the project does not
exist

## listFor(String, boolean)

@param project the project
@param includeSource whether to include each module's source, which needs script MANAGE on the project
@return the modules shared with the project
@throws io.github.christiancg.mpp.client.error.ForbiddenException with `SOURCE_REQUIRES_MANAGE` when the source is
asked for without script MANAGE on the project
