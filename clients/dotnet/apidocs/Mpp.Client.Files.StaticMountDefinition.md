A static mount to save: a directory of the project's files served over HTTP under a path prefix.

@param Name the mount's name
@param PathPrefix the literal URL path it serves under, relative to the project, such as `/` or `/docs`
@param Directory the project directory it serves, such as `/public`

## StaticMountDefinition(string, string, string)
Creates a definition.

@param Name the mount's name
@param PathPrefix the literal URL path it serves under, relative to the project, such as `/` or `/docs`
@param Directory the project directory it serves, such as `/public`

## CacheControl
The `Cache-Control` header sent with every file, or null for the server's default, `no-cache`.

## Description
Free text describing the mount, or null.

## Enabled
False keeps the mount stored but not served; null leaves it to the server's default, which is enabled.

## FallbackFile
The file, relative to `Directory`, served with status `200` when a path names no file, as single-page applications need, or null for none.

## Directory
The project directory the mount serves.

## IfVersion
The version the stored definition must have, or the save is refused with `409-8`. Null saves unconditionally.

## IndexFile
The file, relative to the directory asked for, served for a directory path; null leaves it to the server's default, `index.html`, and the empty string serves no index file.

## Name
The mount's name.

## PathPrefix
The literal URL path the mount serves under, relative to the project. The longest matching prefix among the project's mounts serves a path.

## ServeHidden
Whether a path with a segment starting with `.` is served; null leaves it to the server's default, false, which answers `404` for such paths.
