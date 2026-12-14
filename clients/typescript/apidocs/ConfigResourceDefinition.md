# ConfigResourceDefinition

A `config` resource to save: a JSON value every script of the project reads.

## kind

`config`.

## value

Its value: any JSON value, custom values included, at most the server's `resourceMaxValueBytes` once serialized.
