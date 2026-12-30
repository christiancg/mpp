Builds a `MiddlewareMatch`.

## methods(EntrypointMethod...)

@param methods the HTTP methods
@return this builder

## pathPrefix(String)

@param pathPrefix the literal path segments the path starts with
@return this builder

## entrypoints(String...)

@param entrypoints the entrypoint names
@return this builder

## targets(MiddlewareTarget...)

@param targets the kinds of request target
@return this builder

## exclude(MiddlewareCriteria...)

@param exclude the rules that leave an entrypoint out
@return this builder

## build()

@return the match
