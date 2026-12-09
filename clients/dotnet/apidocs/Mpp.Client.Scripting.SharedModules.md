The server's shared modules. Obtained from `MppClient.SharedModules()`.

A shared module is a SimpleJS module, such as a driver or a utility library, that an admin saves once and shares with a list of projects or with every project; a script of any of those projects imports it with `import { connect } from "shared/postgres"`, and runs it with its own authority. Saving and deleting one is admin only; any authenticated user can list the ones shared with the projects they can see.

## DeleteAsync(string, CancellationToken)
Deletes a shared module. The server answers OK whether or not it existed; scripts that still import it fail when they run.

@param name the module
@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@exception Mpp.Client.Errors.ForbiddenException with code `403-1` when the caller is not an admin

## ListAsync(string, bool, CancellationToken)
Lists the shared modules.

@param project the project whose importable modules to list, or null for every module the caller can see: all of them for an admin, otherwise the ones shared with a project the caller can see or with every project
@param includeSource true to include each module's source; an admin can always ask for it, anyone else needs script `Manage` on `project`
@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@returns the modules
@exception System.ArgumentException when `project` is not a valid project name
@exception Mpp.Client.Errors.ForbiddenException with code `403-1` when the caller cannot see `project`, or `403-6` when the source was asked for without the permission to read it
@exception Mpp.Client.Errors.NotFoundException with code `404-4` when `project` does not exist

## SaveAsync(SharedModuleDefinition, CancellationToken)
Saves a shared module, creating it or replacing the stored one. A re-saved module is picked up by the next run that imports it.

@param definition the module
@param ct cancels the wait; a request already sent closes its connection, since its outcome is unknown
@returns the module's new version
@exception System.ArgumentException when the definition sets neither or both of `AllProjects` and a non-empty `Projects`
@exception Mpp.Client.Errors.ForbiddenException with code `403-1` when the caller is not an admin
@exception Mpp.Client.Errors.MppException with code `400-13` when the source cannot be parsed, `400-18` when a `shared/` import does not resolve, `400-56` when the module imports a procedure, the `script` module or a computed name, or `400-57` when the server already has `maxSharedModules` modules
@exception Mpp.Client.Errors.NotFoundException with code `404-4` when a project in `Projects` does not exist
@exception Mpp.Client.Errors.ConflictException with code `409-8` when `IfVersion` does not match the stored version
