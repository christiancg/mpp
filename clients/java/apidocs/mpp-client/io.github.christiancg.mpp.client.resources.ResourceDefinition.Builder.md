Builds a `ResourceDefinition`.

## options(ServiceOptions)

Service only.

@param options the service's options; each one left unset takes the server's default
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
@throws IllegalArgumentException when options were given to a config or a secret
