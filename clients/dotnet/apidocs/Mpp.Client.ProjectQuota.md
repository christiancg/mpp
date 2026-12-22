One per-project quota. On the wire each is named in camelCase (`Collections` is `collections`, `StaticMounts` is `staticMounts`). A limit is a whole number of at least 0, and no lower than the minimum of the server key that sets its default; a project without an override follows that default. For `ConcurrentScripts`, `LiveStreams`, `DataBytes` and `FileBytes`, 0 means unlimited. Definition counts hold across the cluster; the runtime quotas (scripts, live streams, services) hold per node.

## Collections
`collections`: how many collections the project may hold; past it, creating one fails with code `400-40`.

## Procedures
`procedures`: how many stored procedures the project may hold; past it, saving one fails with code `400-34`.

## Schedules
`schedules`: how many schedules the project may hold; past it, saving one fails with code `400-17`.

## Entrypoints
`entrypoints`: how many HTTP entrypoints the project may hold; past it, saving one fails with code `400-47`.

## Middlewares
`middlewares`: how many HTTP middlewares the project may hold; past it, saving one fails with code `400-50`.

## StaticMounts
`staticMounts`: how many static mounts the project may hold; past it, saving one fails with code `400-54`.

## Resources
`resources`: how many resources the project may hold; past it, saving one fails with code `400-59`.

## ConcurrentScripts
`concurrentScripts`: how many of the project's scripts may run at once on a node; past it, a run fails with code `503-6`.

## LiveStreams
`liveStreams`: how many streams of the project's live entrypoints may be open at once on a node; past it, the HTTP request answers `503` with `Retry-After`.

## DataBytes
`dataBytes`: how many bytes the project's documents may take. It is soft: once the stored total has reached it, a write fails with code `413-4`, so the write that crosses it is still accepted; deletes always are.

## FileBytes
`fileBytes`: how many bytes the project's files may take; past it, a write fails with code `413-3`.

## FileEntries
`fileEntries`: how many files and folders the project may hold; past it, a write fails with code `413-3`.

## Services
`services`: how many service instances the project may run on a node; past it, starting one fails with code `503-25`.

## ServiceMemoryBytes
`serviceMemoryBytes`: how many bytes of memory the project's running services may reserve on a node; past it, starting one fails with code `503-25`.

## ServiceInstructionsPerSecond
`serviceInstructionsPerSecond`: how many instructions per second, over 10 seconds, the project's services may run; past it they are throttled, never refused.
