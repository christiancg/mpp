The entrypoints a middleware wraps: those that meet every criterion given, less those any `exclude` rule selects. A match
with no criterion selects every entrypoint of the project.

@param methods the HTTP methods, empty for any
@param pathPrefix the literal path segments the entrypoint's path starts with, such as `/orders`
@param entrypoints the entrypoint names, empty for any; they don't need to exist yet
@param targets what answers the request, empty for the default, `ENTRYPOINT`
@param exclude rules that leave an entrypoint out when any of them holds, at most 16, none of them empty

## builder()

@return a builder with no criterion and no exclude rule
