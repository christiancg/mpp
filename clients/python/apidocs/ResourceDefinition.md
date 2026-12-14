# ResourceDefinition

A resource to save. A `config` takes a `value`, any JSON value. A `secret` takes a `value` when it is created and may
leave it out on an update, which keeps the sealed value. A `service` takes its `source` and, optionally, `options`,
and no `value`. `enabled` defaults to `True` on the server, and `if_version` saves only when the stored version
matches (`0`: only when the resource doesn't exist yet).

Raises:
    ValueError: a `source` or `options` on a config or secret, a config without a `value`, or a service without a
    `source` or with a `value`
