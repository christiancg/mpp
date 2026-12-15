What answers a request a middleware wraps.

## Entrypoint
`ENTRYPOINT`: an enabled entrypoint matching the method and path.

## File
`FILE`: a static mount, for a `GET` or `HEAD` that no entrypoint matched.

## Unrouted
`UNROUTED`: neither, so the server's own `404` or `405`.
