A shared module, as `SharedModules.ListAsync` describes it.

@param Name the module's name
@param Description its description
@param AllProjects whether it is shared with every project
@param Projects the projects it is shared with that the caller can see
@param Version its version
@param Enabled whether it can be imported
@param SourceHash the SHA-256 of its source, when the caller may read the source
@param Source its source, when requested
@param CreatedAt when it was first saved
@param UpdatedAt when it was last saved
@param UpdatedBy who saved it last
@param Raw the row as the server sent it

## SharedModuleInfo(string, string, bool, IReadOnlyList<string>, long, bool, string, string, DateTimeOffset, DateTimeOffset, string, Document)
Creates the description.

@param Name the module's name
@param Description its description
@param AllProjects whether it is shared with every project
@param Projects the projects it is shared with that the caller can see
@param Version its version
@param Enabled whether it can be imported
@param SourceHash the SHA-256 of its source, when the caller may read the source
@param Source its source, when requested
@param CreatedAt when it was first saved
@param UpdatedAt when it was last saved
@param UpdatedBy who saved it last
@param Raw the row as the server sent it

## AllProjects
Whether the module is shared with every project.

## CreatedAt
When the module was first saved.

## Description
The module's description, or null.

## Enabled
Whether the module can be imported.

## Name
The module's name.

## Projects
The projects the module is shared with; for a caller who is not an admin, only the ones they can see.

## Raw
The row as the server sent it.

## Source
The module's source, or null when it was not requested.

## SourceHash
The SHA-256 of the module's source, or null when the caller may not read the source: only admins and users with script `Manage` on a project the module is shared with may.

## UpdatedAt
When the module was last saved.

## UpdatedBy
Who saved the module last, or null.

## Version
The module's version, which `IfVersion` takes.
