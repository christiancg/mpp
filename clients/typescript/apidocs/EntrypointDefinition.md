# EntrypointDefinition

An entrypoint to save. It takes exactly one of `procedureName` and `procedure`.

## name

Its name.

## method

The HTTP method it answers.

## path

The route template it answers, such as `/orders/{id}`.

## procedureName

The existing procedure it runs.

## procedure

A procedure saved together with the entrypoint, as `Procedures.save` would save it. Its own `ifVersion` guards the stored
procedure: 0 refuses to replace one. The entrypoint's `ifVersion` does not cover it.

## timeoutMs

Optional time limit of each run; the server's default when missing.

## description

Optional description.

## enabled

Optional; enabled by default.

## live

Optional: `true` lets the procedure answer with a stream of server-sent events, through `stream` from the `live`
module. Only a `GET` entrypoint can be live; the server refuses any other method with `400-46`.

## ifVersion

Optional: save only when the stored version is this one.
