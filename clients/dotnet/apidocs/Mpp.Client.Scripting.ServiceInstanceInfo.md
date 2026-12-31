A service resource's instance on the node that answered the listing.

@param State `STOPPED`, `STARTING`, `RUNNING`, `STOPPING` or `FAILED`
@param StartedAt when it started, or null when it is not running
@param PendingCallCount how many calls are waiting for it
@param LastError why it last failed, or null

## ServiceInstanceInfo(string, DateTimeOffset?, int, string)
Creates the description.

@param State `STOPPED`, `STARTING`, `RUNNING`, `STOPPING` or `FAILED`
@param StartedAt when it started, or null when it is not running
@param PendingCallCount how many calls are waiting for it
@param LastError why it last failed, or null

## LastError
Why the instance last failed, or null.

## PendingCallCount
How many calls are waiting for the instance.

## StartedAt
When the instance started, or null when it is not running.

## State
`STOPPED`, `STARTING`, `RUNNING`, `STOPPING` or `FAILED`. A stopped instance starts on its next call.
