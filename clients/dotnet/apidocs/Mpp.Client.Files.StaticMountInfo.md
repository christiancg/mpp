A static mount, as `StaticMounts.ListAsync` describes it.

@param Name the mount's name
@param PathPrefix the URL path it serves under, relative to the project
@param Directory the project directory it serves
@param IndexFile the file served for a directory path, or null when none is
@param FallbackFile the file served when a path names no file, or null
@param CacheControl the `Cache-Control` header it sends
@param ServeHidden whether it serves paths with a segment starting with `.`
@param Enabled whether it is served
@param Version its version
@param Url the URL path it is served under, the project included
@param Definer whose authority it serves the files with
@param Description its description
@param CreatedAt when it was first saved
@param UpdatedAt when it was last saved
@param UpdatedBy who saved it last
@param DisabledReason why the server disabled it
@param Raw the row as the server sent it

## StaticMountInfo(string, string, string, string, string, string, bool, bool, long, string, string, string, DateTimeOffset, DateTimeOffset, string, string, Document)
Creates the description.

@param Name the mount's name
@param PathPrefix the URL path it serves under, relative to the project
@param Directory the project directory it serves
@param IndexFile the file served for a directory path, or null when none is
@param FallbackFile the file served when a path names no file, or null
@param CacheControl the `Cache-Control` header it sends
@param ServeHidden whether it serves paths with a segment starting with `.`
@param Enabled whether it is served
@param Version its version
@param Url the URL path it is served under, the project included
@param Definer whose authority it serves the files with
@param Description its description
@param CreatedAt when it was first saved
@param UpdatedAt when it was last saved
@param UpdatedBy who saved it last
@param DisabledReason why the server disabled it
@param Raw the row as the server sent it

## CacheControl
The `Cache-Control` header the mount sends with every file.

## CreatedAt
When the mount was first saved.

## Definer
Whose authority the mount serves the files with, or null.

## Description
The mount's description, or null.

## DisabledReason
Why the server disabled the mount, or null when it did not.

## Enabled
Whether the mount is served.

## FallbackFile
The file served when a path names no file, or null when there is none.

## Directory
The project directory the mount serves.

## IndexFile
The file served for a directory path, or null when the mount serves no index file.

## Name
The mount's name.

## PathPrefix
The URL path the mount serves under, relative to the project.

## Raw
The row as the server sent it.

## ServeHidden
Whether the mount serves paths with a segment starting with `.`.

## UpdatedAt
When the mount was last saved.

## UpdatedBy
Who saved the mount last, or null.

## Url
The URL path the mount is served under, the project included, such as `/shop/docs`.

## Version
The mount's version.
