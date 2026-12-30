# AsyncProject

One project of the server, obtained from `client.project(name)`.

The sync class `Project` has the same members; its methods block and return the value directly.

## name

The project's name.

## create

Creates the project. `quotas` overrides some of its quotas from the start; the rest follow the server defaults.

Args:
    quotas: a whole number of at least 0 per `ProjectQuota` to override

Raises:
    ConflictError: it already exists (`409-2`)
    MppError: a quota is not a whole number of at least 0 (`400-63`)
    ForbiddenError: a quota is above the server default and the caller is not an admin (`403-8`)

## drop

Drops the project with every collection, procedure, schedule, entrypoint, middleware, static mount and file in it.

## list_collections

Lists the project's collections.

## collection

Returns one collection of this project.

With only a name, documents are plain dicts. With a dataclass `model`, documents map through
`DataclassCodec(model)`; with `codec`, through that `DocumentCodec`.

Args:
    name: 3-64 characters from A-Z a-z 0-9 _ -
    model: a dataclass type to map documents to
    codec: a codec that maps your type to and from a document

## stats

Returns the statistics of every project the user can see (`GET_PROJECT_STATS`), one entry each under `projects`. For an
admin, a project owner or a holder of script `MANAGE`, this project's entry carries `liveStreams`: the open live-entrypoint streams across the cluster, in all and per entrypoint. Its `quotas`
document has one entry per quota with its `limit`, `unlimited`, `overridden` and, when it could be read, `used`.

## set_owners

Replaces the project's owners. Admin only.

Args:
    owners: the usernames that own the project

## set_quotas

Overrides some of the project's quotas; a quota mapped to `None` goes back to the server default and a quota left out
keeps its value. Admin or project owner; only an admin may go above the server default.

Args:
    quotas: a whole number of at least 0, or `None`, per `ProjectQuota` to change

Returns:
    every quota of the project as it applies now

Raises:
    ValueError: `quotas` is empty
    MppError: a quota is not a whole number of at least 0 (`400-63`)
    ForbiddenError: a quota is above the server default and the caller is not an admin (`403-8`)

## run_script

Runs an ad-hoc SimpleJS script in this project.

Args:
    script: the script source
    args: a document the script reads as its arguments

Returns:
    the script's result, its logs and its run id

## procedures

Returns the procedures of this project.

## schedules

Returns the scheduled procedures of this project.

## entrypoints

Returns the HTTP entrypoints of this project.

## middlewares

Returns the HTTP middlewares of this project.

## files

Returns the files of this project.

## static_mounts

Returns the static mounts of this project.

## resources

Returns the resources of this project: its configs, secrets and services.

## list_triggers

Lists the triggers of every collection in this project.

## debug

Attaches a script debug session to this project on a connection of its own. Runs of the project's scripts that reach
the session's breakpoints pause until the session resumes them. `kinds` limits the run kinds that can pause (all when
omitted) and `pause_on_throw` pauses a run where it throws. `on_event` receives each `DebugEvent` in order and
`on_ended` receives the reason when the session ends without `detach`: a `DebugSessionEndedError` when the server ended
it, or a `ConnectionLostError` when its connection was lost. Either callback may be a coroutine function; with the sync
client they run on the listen thread.
