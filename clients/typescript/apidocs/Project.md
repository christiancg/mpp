# Project

One project of the server. Obtained from `MppClient.project(name)`; the name is validated
locally, and nothing is sent until a method is called.

## name

The project's name.

## create

Creates the project. A project that already exists is refused with `409-2`.

@param quotas optional overrides of the server's default quotas; only the quotas named are sent, and none at all
when it is empty. A project owner who is not an admin may only stay at or below each default.
@throws MppError (`400-63`) when a quota is unknown, not a whole number or negative
@throws ForbiddenError (`403-8`) when a non-admin sets a quota above the server default

## drop

Drops the project with every collection, procedure and schedule in it.

## listCollections

@returns the names of the project's collections

## collection

Names a collection of this project.

Without a codec, documents are plain objects: `T` describes them for the compiler only, and reads return
`Stored<T>`, which adds `_id`. With a codec, `encode` runs before every write and `decode` after every read.

@param name 3-64 characters from `A-Z a-z 0-9 _ -`
@param codec optional mapping between your type and stored documents
@returns the collection

## stats

@returns the statistics of every project the user can see, one row each under `projects`, and for an admin the node-wide
sections

## setOwners

Replaces the project's owners. Admin only.

@param owners the usernames that own the project

## setQuotas

Changes the project's quotas. Admin or project owner. The quotas named replace their overrides, `null` resets one to
the server default, and the quotas left out keep what they had. At least one quota must be named. Lowering a quota
below what the project already uses deletes nothing: it only refuses what would go past it.

@param quotas the quotas to change, `null` for the ones to reset
@returns every quota as it now applies to the project
@throws MppError (`400-63`) when no quota is named, or one is unknown, not a whole number or negative
@throws ForbiddenError (`403-8`) when a non-admin sets a quota above the server default

## runScript

Runs a SimpleJS script against the project.

@param script the script source
@param args optional arguments, visible to the script
@returns the script's value, its logs and its run id

## procedures

@returns the project's procedures

## schedules

@returns the project's scheduled procedures

## entrypoints

@returns the project's HTTP entrypoints

## middlewares

@returns the project's HTTP middlewares

## files

@returns the project's files

## staticMounts

@returns the project's static mounts, which serve its files over HTTP

## resources

@returns the project's resources: configs, secrets and services its scripts reach through the `resources` module

## debug

Attaches a debugger to the project on a connection of its own.

@param options the run kinds to stop, `pauseOnThrow`, and the `onEvent` and `onEnded` handlers
@returns the attached session
@throws ForbiddenError (`403-7`) when debugging is disabled on the server
@throws UnavailableError (`503-23`) when the server holds the maximum number of sessions

## listTriggers

@returns every trigger on every collection of the project
