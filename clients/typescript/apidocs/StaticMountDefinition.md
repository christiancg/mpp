# StaticMountDefinition

A static mount to save.

## name

Its name.

## pathPrefix

The literal path it serves under, such as `/` or `/docs`.

## directory

The project directory it serves, such as `/public`.

## indexFile

Optional: the file served for a request naming a directory; `index.html` when missing, and the empty string turns index
files off.

## fallbackFile

Optional: the file, relative to `directory`, served when a request matches no file, as a single-page application needs.

## cacheControl

Optional: the `Cache-Control` header of every file it serves; `no-cache` when missing.

## serveHidden

Optional: whether files and directories whose name starts with `.` are served; `false` when missing.

## description

Optional description.

## enabled

Optional; enabled by default. A disabled mount serves nothing.

## ifVersion

Optional: save only when the stored version is this one.
