What a resource holds.

## CONFIG

Any JSON value, read by scripts as a frozen copy.

## SECRET

A value sealed on the server, read by scripts and never returned over the wire.

## SERVICE

A long-running module, one instance per node, whose exported functions other scripts call.

## wireName()

@return the value sent as `kind`
