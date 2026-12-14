What a resource holds.

## Config
`config`: any JSON value, such as feature flags, endpoints or tuning numbers. A script's `resources.get` gives a frozen copy of it.

## Secret
`secret`: a string or JSON value the server seals before storing it and never returns over the wire. A script's `resources.get` gives the unsealed value.

## Service
`service`: a long-running SimpleJS module, one instance per node started on its first call, whose exported functions other scripts call. A script's `resources.get` gives a stub whose methods return promises.
