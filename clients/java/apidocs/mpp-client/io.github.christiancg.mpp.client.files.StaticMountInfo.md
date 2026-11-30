A static mount as listed.

@param name its name
@param pathPrefix the path, under the project, it serves, normalised: `/` or a path without a trailing `/`
@param folder the project folder it serves
@param indexFile the file served for a folder, empty when folders have no index file
@param fallbackFile the file, relative to the folder, served for a path that names nothing
@param cacheControl the `Cache-Control` header of every file it serves
@param serveHidden whether it serves files and folders whose name starts with `.`
@param enabled whether it serves
@param url where it is served on the HTTP listener, `/{project}{pathPrefix}`
@param version its version
@param definer who saved it
@param description its description
@param createdAt when it was first saved
@param updatedAt when it was last saved
@param updatedBy who saved it last
@param disabledReason why the server disabled it
@param raw the row as the server sent it
