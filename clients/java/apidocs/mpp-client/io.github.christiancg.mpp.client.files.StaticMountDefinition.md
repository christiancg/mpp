A static mount to save: a directory of the project's files served as they are over the HTTP listener, at
`/{project}{pathPrefix}`. Every optional field left unset takes the server's default.

## builder(String, String, String)

@param name the mount's name
@param pathPrefix the path, under the project, it serves, such as `/` or `/docs`
@param directory the project directory it serves, such as `/public`
@return a builder

## name()

@return the name

## pathPrefix()

@return the path prefix

## directory()

@return the directory

## indexFile()

@return the file served for a directory; an empty string means none

## fallbackFile()

@return the file served for a path that names nothing

## cacheControl()

@return the `Cache-Control` header

## serveHidden()

@return whether it serves names starting with `.`

## description()

@return the description

## enabled()

@return whether it is enabled

## ifVersion()

@return the required current version
