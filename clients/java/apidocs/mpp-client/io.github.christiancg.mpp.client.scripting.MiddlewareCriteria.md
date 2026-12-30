A `MiddlewareMatch.exclude` rule: the requests it selects are left out of what the middleware wraps. Every criterion given must
hold, and a rule sets at least one.

@param methods the HTTP methods, empty for any
@param pathPrefix the literal path segments the entrypoint's path starts with, such as `/orders`
@param entrypoints the entrypoint names, empty for any; they don't need to exist yet
@param targets what answers the request, empty for any kind

## builder()

@return a builder with no criterion
