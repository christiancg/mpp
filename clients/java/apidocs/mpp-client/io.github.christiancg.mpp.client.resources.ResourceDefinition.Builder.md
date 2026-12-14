Builds a `ResourceDefinition`.

## idleTimeout(Duration)

Service only.

@param idleTimeout how long an instance with no call runs before it is stopped; the next call starts it again
@return this builder

## callTimeout(Duration)

Service only.

@param callTimeout the deadline of one call into the service, at most the server's `serviceMaxCallTimeoutMs`
@return this builder

## maxPendingCalls(int)

Service only.

@param maxPendingCalls how many calls may wait for the service at once, at most the server's
`serviceMaxPendingCalls`
@return this builder

## description(String)

@param description free text
@return this builder

## enabled(boolean)

@param enabled `false` keeps it stored but hidden from scripts
@return this builder

## ifVersion(long)

@param version the version the stored definition must have, or the save is refused; `0` means it must not exist yet
@return this builder

## build()

@return the definition
@throws IllegalArgumentException when a service option was set on a config or a secret
