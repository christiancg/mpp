# MiddlewareMatch

The requests a middleware wraps: every criterion given must hold. `path_prefix` covers whole literal segments, and
`exclude` leaves out the requests any of its `MiddlewareCriteria` holds for (at most 16). `targets` left out means
`ENTRYPOINT` only.
