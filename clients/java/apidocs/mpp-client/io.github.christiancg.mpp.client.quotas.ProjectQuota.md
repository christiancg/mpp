The per-project quotas. Each one defaults to a server configuration key and can be overridden per project with
`Project.create(ProjectQuotaChanges)` or `Project.setQuotas(ProjectQuotaChanges)`.

## COLLECTIONS

`collections`: how many collections the project may hold.

## PROCEDURES

`procedures`: how many procedures.

## SCHEDULES

`schedules`: how many schedules.

## ENTRYPOINTS

`entrypoints`: how many HTTP entrypoints.

## MIDDLEWARES

`middlewares`: how many HTTP middlewares.

## STATIC_MOUNTS

`staticMounts`: how many static mounts.

## RESOURCES

`resources`: how many resources.

## CONCURRENT_SCRIPTS

`concurrentScripts`: how many of the project's scripts may run at once; 0 is unlimited.

## LIVE_STREAMS

`liveStreams`: how many live entrypoint streams may be open at once; 0 is unlimited.

## DATA_BYTES

`dataBytes`: how many bytes the project's documents may take; past it saves answer `413-4` and deletes still pass. 0 is
unlimited.

## FILE_BYTES

`fileBytes`: how many bytes the project's files may take; 0 is unlimited.

## FILE_ENTRIES

`fileEntries`: how many files and directories the project may hold.

## SERVICES

`services`: how many of the project's service instances may run on one node; past it a start is refused and a run
that lets the refusal escape answers `503-25`.

## SERVICE_MEMORY_BYTES

`serviceMemoryBytes`: how much memory the project's running service instances may reserve on one node.

## SERVICE_INSTRUCTIONS_PER_SECOND

`serviceInstructionsPerSecond`: how many SimpleJS instructions per second the project's services may run on one node,
averaged over 10 seconds; past it their next turns wait instead of failing.

## wireName()

@return the quota's name on the wire

## fromWireName(String)

@param wireName a quota's name on the wire
@return its constant, empty when unknown or null
