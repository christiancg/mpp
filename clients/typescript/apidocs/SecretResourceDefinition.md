# SecretResourceDefinition

A `secret` resource to save: a value the server seals before storing it and never returns, to anyone.

## kind

`secret`.

## value

Its value, a string or any JSON value. Needed when the secret is created; leave it out to change only the description
or `enabled` and keep the sealed value.
