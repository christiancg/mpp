The limits of a service resource's instance. A limit left null takes the server's default.

## ServiceOptions()
Creates options that leave every limit to the server.

## CallTimeout
How long a call may wait for its answer, at most `serviceMaxCallTimeoutMs`, or null for the server's `serviceCallTimeoutMs`. A caller's own deadline still applies when it is shorter.

## IdleTimeout
How long the instance may go without a call before it is stopped, or null for the server's `serviceIdleTimeoutMs`.

## MaxPendingCalls
How many calls may wait for the instance at once, at most `serviceMaxPendingCalls`, or null for that maximum.
