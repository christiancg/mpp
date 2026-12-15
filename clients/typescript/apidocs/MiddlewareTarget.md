# MiddlewareTarget

What answers a request a middleware wraps: `ENTRYPOINT` an enabled entrypoint, `FILE` a static mount (a `GET` or `HEAD`
no entrypoint matched), `UNROUTED` the server's own `404` or `405`.
