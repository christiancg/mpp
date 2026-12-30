A resource, as `Resources.ListAsync` describes it.

@param Name the resource's name
@param Kind `CONFIG`, `SECRET` or `SERVICE`
@param Description its description
@param Enabled whether scripts can reach it
@param Version its version
@param CreatedAt when it was first saved
@param UpdatedAt when it was last saved
@param UpdatedBy who saved it last
@param DisabledReason why the server disabled it
@param Value a config's value, when values were requested
@param HasValue whether a secret holds a value
@param Source a service's source, when values were requested
@param Options a service's limits
@param Exports the functions a service exports to callers
@param Definer whose authority a service runs with
@param Instance a service's instance on the node that answered
@param Raw the row as the server sent it

## ResourceInfo(string, string, string, bool, long, DateTimeOffset, DateTimeOffset, string, string, object, bool, string, ServiceOptions, IReadOnlyList<string>, string, ServiceInstanceInfo, Document)
Creates the description.

@param Name the resource's name
@param Kind `CONFIG`, `SECRET` or `SERVICE`
@param Description its description
@param Enabled whether scripts can reach it
@param Version its version
@param CreatedAt when it was first saved
@param UpdatedAt when it was last saved
@param UpdatedBy who saved it last
@param DisabledReason why the server disabled it
@param Value a config's value, when values were requested
@param HasValue whether a secret holds a value
@param Source a service's source, when values were requested
@param Options a service's limits
@param Exports the functions a service exports to callers
@param Definer whose authority a service runs with
@param Instance a service's instance on the node that answered
@param Raw the row as the server sent it

## CreatedAt
When the resource was first saved.

## Definer
Whose authority a service runs with: the user who saved it. Null for a config or secret.

## Description
The resource's description, or null.

## DisabledReason
Why the server disabled the resource, such as a service whose definer lost the permission to run scripts, or null when it did not.

## Enabled
Whether the project's scripts can reach the resource.

## Exports
The functions a service exports to callers, `start` and `stop` left out; empty for a config or secret.

## HasValue
Whether a secret holds a value; false for a config or service. A secret's value is never returned, to anyone.

## Instance
A service's instance on the node that answered, or null for a config or secret.

## Kind
`CONFIG`, `SECRET` or `SERVICE`, as the server sent it, so a kind this client does not know yet still lists.

## Name
The resource's name.

## Options
A service's limits as saved, or null for a config or secret.

## Raw
The row as the server sent it.

## Source
A service's source, or null when values were not requested.

## UpdatedAt
When the resource was last saved.

## UpdatedBy
Who saved the resource last, or null.

## Value
A config's value, decoded as a `Document` field is, or null when values were not requested or the resource is not a config.

## Version
The resource's version, which `IfVersion` takes.
