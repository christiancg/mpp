Everything a user may do. Built with `Permissions.builder()`; anything not granted is denied.

## COLLECTION_SEPARATOR

Separates project and collection in a collection grant's key: `shop|orders`.

## builder()

@return a builder that grants nothing

## admin()

@return `true` for a superadmin, who may do everything

## globalPermissions()

@return the server-wide permissions

## projectPermissions()

@return the access per project

## collectionPermissions()

@return the access per `project|collection`

## scriptPermissions()

@return the script access per project
