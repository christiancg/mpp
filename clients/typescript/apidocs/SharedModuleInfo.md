# SharedModuleInfo

A shared module, as `SharedModules.list` returns it.

## name

Its name.

## description

Its description.

## allProjects

Whether it is shared with every project.

## projects

The projects it is shared with, of those the user can see; empty when it is shared with every project.

## version

Its version.

## enabled

Whether scripts can import it.

## sourceHash

A hash of its source, sent only to a user who may read the source.

## source

Its source, when asked for.

## createdAt

When it was first saved, in milliseconds since the epoch.

## updatedAt

When it was last saved, in milliseconds since the epoch.

## updatedBy

The user who last saved it.

## raw

The row as the server sent it.
