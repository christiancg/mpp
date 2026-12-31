Builds `ServiceOptions`.

## idleTimeoutMs(long)

@param idleTimeoutMs how long an instance with no call runs before it is stopped, in milliseconds; the next call starts
it again
@return this builder

## callTimeoutMs(long)

@param callTimeoutMs the deadline of one call into the service, in milliseconds, at most the server's
`serviceMaxCallTimeoutMs`
@return this builder

## maxPendingCalls(long)

@param maxPendingCalls how many calls may wait for the service at once, at most the server's `serviceMaxPendingCalls`
@return this builder

## build()

@return the options
