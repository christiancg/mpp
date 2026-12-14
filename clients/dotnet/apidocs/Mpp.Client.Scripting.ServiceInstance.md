A service resource's instance on the node that answered the listing.

@param State `stopped`, `starting`, `running` or `failed`
@param StartedAt when it started, or null when it is not running
@param PendingCalls how many calls are waiting for it
@param LastError why it last failed, or null

## ServiceInstance(string, DateTimeOffset?, int, string)
Creates the description.

@param State `stopped`, `starting`, `running` or `failed`
@param StartedAt when it started, or null when it is not running
@param PendingCalls how many calls are waiting for it
@param LastError why it last failed, or null

## LastError
Why the instance last failed, or null.

## PendingCalls
How many calls are waiting for the instance.

## StartedAt
When the instance started, or null when it is not running.

## State
`stopped`, `starting`, `running` or `failed`. A stopped instance starts on its next call.
