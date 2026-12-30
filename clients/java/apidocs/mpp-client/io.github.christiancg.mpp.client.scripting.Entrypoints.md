The HTTP entrypoints of one project, each routing an HTTP method and path to a procedure. Obtained from
`Project.entrypoints()`.

## Entrypoints(ClientContext, String)

Internal: use `Project.entrypoints()`.

@param context the client's internal context
@param project the project

## save(EntrypointDefinition)

@param entrypoint the entrypoint
@return its new version, and the version of the procedure it runs

## delete(String)

@param name the entrypoint; a procedure it created inline stays

## list()

@return the entrypoints

## closeLiveStreams()

Closes every open live stream of the project's entrypoints, on every node. Needs admin, project owner or script
`MANAGE` on the project.

@return how many streams were closed

## closeLiveStreams(String)

Closes every open live stream of one entrypoint, on every node.

@param entrypointName the live entrypoint
@return how many streams were closed
