# ServiceInstanceInfo

A service's instance on the node that answered the listing.

## state

`STOPPED`, `STARTING`, `RUNNING`, `STOPPING` or `FAILED`.

## startedAt

When it started, in milliseconds since the epoch; missing when it is not running.

## pendingCallCount

How many calls are waiting on it.

## lastError

Why it last failed, when it did.
