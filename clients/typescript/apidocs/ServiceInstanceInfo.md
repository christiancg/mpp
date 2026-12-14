# ServiceInstanceInfo

A service's instance on the node that answered the listing.

## state

`stopped`, `starting`, `running` or `failed`.

## startedAt

When it started, in milliseconds since the epoch; missing when it is not running.

## pendingCalls

How many calls are waiting on it.

## lastError

Why it last failed, when it did.
