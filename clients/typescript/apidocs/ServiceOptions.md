# ServiceOptions

How a service runs. A missing option takes the server's default.

## idleTimeoutMs

Optional: how long an instance with no call keeps running before it is stopped.

## callTimeoutMs

Optional: the deadline of one call into the service, at most the server's `serviceMaxCallTimeoutMs`.

## maxPendingCalls

Optional: how many calls may wait on one instance before the next is refused, at most the server's
`serviceMaxPendingCalls`.
