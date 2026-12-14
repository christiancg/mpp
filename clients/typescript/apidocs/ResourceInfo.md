# ResourceInfo

A resource, as `Resources.list` returns it: a `ConfigResourceInfo`, a `SecretResourceInfo`, a `ServiceResourceInfo`,
or an `OtherResourceInfo` for a kind this client does not know. Since `kind` is a plain string on the last one,
checking `kind` does not narrow the type; `isConfigResource`, `isSecretResource` and `isServiceResource` do.
