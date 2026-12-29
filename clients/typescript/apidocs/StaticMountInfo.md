# StaticMountInfo

A static mount, as `StaticMounts.list` returns it.

## name

Its name.

## pathPrefix

The path it serves under.

## directory

The project directory it serves.

## url

The path to request on the server's `httpPort`.

## indexFile

The file served for a request naming a directory; missing when index files are off.

## fallbackFile

The file served when a request matches no file; missing when there is none.

## cacheControl

The `Cache-Control` header of every file it serves.

## serveHidden

Whether files and directories whose name starts with `.` are served.

## enabled

Whether it serves.

## version

Its version.

## definer

The user who saved it.

## description

Its description.

## createdAt

When it was first saved, in milliseconds since the epoch.

## updatedAt

When it was last saved, in milliseconds since the epoch.

## updatedBy

The user who last saved it.

## disabledReason

Why the server disabled it, when it did.

## raw

The row as the server sent it.
