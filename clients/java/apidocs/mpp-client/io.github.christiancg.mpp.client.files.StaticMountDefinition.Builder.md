Builds a `StaticMountDefinition`.

## indexFile(String)

@param indexFile the file served for a directory; the server defaults to `index.html`, and an empty string turns index
files off
@return this builder

## noIndexFile()

Turns index files off: a directory's path is answered 404.

@return this builder

## fallbackFile(String)

@param fallbackFile the file, relative to the directory, served for a path that names nothing, such as a single-page
application's `index.html`
@return this builder

## cacheControl(String)

@param cacheControl the `Cache-Control` header of every file served; the server defaults to `no-cache`
@return this builder

## serveHidden(boolean)

@param serveHidden `true` serves files and directories whose name starts with `.`; the server defaults to `false`
@return this builder

## description(String)

@param description free text
@return this builder

## enabled(boolean)

@param enabled `false` keeps it stored but not served
@return this builder

## ifVersion(long)

@param version the version the stored definition must have, or the save is refused
@return this builder

## build()

@return the definition
