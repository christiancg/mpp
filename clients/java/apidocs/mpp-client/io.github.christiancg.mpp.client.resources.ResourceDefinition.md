A resource to save. Started from the factory of its kind, `config`, `secret` or `service`, followed by `build()`. Every
optional field left unset takes the server's default.

## config(String, Object)

@param name the resource's name, 3-64 characters from `A-Z a-z 0-9 _ -`
@param value its value, any value the client maps to JSON
@return a builder

## secret(String, Object)

@param name the resource's name, 3-64 characters from `A-Z a-z 0-9 _ -`
@param value its value, a string or any value the client maps to JSON; sealed by the server and never returned
@return a builder

## secret(String)

A secret update that keeps the sealed value, to change only its description or `enabled`. Creating a secret needs a
value.

@param name the secret's name
@return a builder

## service(String, String)

@param name the resource's name, 3-64 characters from `A-Z a-z 0-9 _ -`
@param source its SimpleJS module; its exported functions, but `start` and `stop`, are what callers may call
@return a builder

## name()

@return the name

## kind()

@return the kind

## value()

@return the value of a config or secret, empty for a service and for a secret update that keeps its value

## source()

@return the source of a service

## idleTimeout()

@return how long a service instance with no call runs before it is stopped

## callTimeout()

@return the deadline of one call into the service

## maxPendingCalls()

@return how many calls may wait for the service at once

## description()

@return the description

## enabled()

@return whether it is enabled, empty for the server's default

## ifVersion()

@return the required current version
