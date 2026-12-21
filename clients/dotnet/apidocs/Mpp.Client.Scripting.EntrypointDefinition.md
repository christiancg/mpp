An HTTP entrypoint to save: a method and path that run a stored procedure.

Set exactly one of `ProcedureName` and `Procedure`.

@param Name the entrypoint's name
@param Method the HTTP method it answers
@param Path the route template it answers, such as `/orders/{id}`

## EntrypointDefinition(string, EntrypointMethod, string)
Creates a definition.

@param Name the entrypoint's name
@param Method the HTTP method it answers
@param Path the route template it answers, such as `/orders/{id}`

## Description
Free text describing the entrypoint, or null.

## Enabled
False keeps the entrypoint stored but answering `404`; null leaves it to the server's default, which is enabled.

## IfVersion
The version the stored definition must have, or the save is refused with `409-8`. Null saves unconditionally.

## Live
True makes the entrypoint a live entrypoint: a `GET` that holds its response open as a server-sent event stream and pushes the changes its procedure subscribes to. The server refuses `Live` with any other method (`400-46`). Null leaves it to the server's default, which is not live.

## Method
The HTTP method the entrypoint answers.

## Name
The entrypoint's name.

## Path
The route template the entrypoint answers, such as `/orders/{id}`. The server stores it without a trailing `/`.

## Procedure
A procedure saved with the entrypoint and run by it, or null when `ProcedureName` is used. Its own `IfVersion` guards the stored procedure: 0 refuses to replace one. The entrypoint's `IfVersion` does not cover it.

## ProcedureName
The existing procedure the entrypoint runs, or null when `Procedure` is used.

## Timeout
How long one run may take, or null for the server's default. The server refuses one above `entrypointMaxTimeoutMs` (`400-48`).
