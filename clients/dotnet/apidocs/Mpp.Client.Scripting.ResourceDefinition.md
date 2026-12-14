A resource to save: a named, versioned object of the project that its scripts reach with `import resources from "resources"`.

A `Config` takes a `Value`. A `Secret` takes a `Value` when it is created and may leave it out on an update, which keeps the sealed value. A `Service` takes a `Source` and, optionally, `Options`, and no `Value`.

@param Name the resource's name
@param Kind what the resource holds

## ResourceDefinition(string, ResourceKind)
Creates a definition.

@param Name the resource's name
@param Kind what the resource holds

## Description
Free text describing the resource, or null.

## Enabled
False keeps the resource stored but hidden from scripts; null leaves it to the server's default, which is enabled.

## IfVersion
The version the stored definition must have, or the save is refused with `409-8`; `0` means the resource must not exist yet. Null saves unconditionally.

## Kind
What the resource holds. A stored resource never changes kind: delete it first.

## Name
The resource's name: 3 to 64 characters from `A-Z a-z 0-9 _ -`.

## Options
The limits of a service's instance, or null for the server's defaults. Only a service takes them.

## Source
The SimpleJS module source of a service: every exported function but `start` and `stop` can be called by other scripts, and `start` and `stop` run when its instance starts and stops. Only a service takes one.

## Value
The value of a config or secret: a string, number, boolean, `Document`, list or any value a `Document` field takes, at most `resourceMaxValueBytes` once serialized. Null sends no value.
