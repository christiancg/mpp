# SharedModules

The server's shared modules: each is a SimpleJS module an admin saves once and shares with a list of projects or with
every project. The scripts of those projects import it as `shared/{name}`, the way they import `procedures/{name}`.

Obtained from `MppClient.sharedModules()`. Saving and deleting need an admin; every authenticated user can list the
modules shared with the projects it can see.

```ts
await client.sharedModules().save({ name: "pricing", source: "export const vat = 0.21;", projects: ["shop"] });
```

## save

Creates or replaces a shared module. A module that imports another shared module is refused unless that one is enabled
and shared with every project this one is.

@param definition the module, shared with `allProjects: true` or a non-empty `projects`
@returns its new version
@throws TypeError when the definition has both or neither of `allProjects: true` and a non-empty `projects`

## delete

Deletes a shared module. Deleting one that does not exist succeeds.

@param name the module to delete

## list

Lists the shared modules: every one for an admin, otherwise those shared with a project the user can see. With
`project`, only those shared with that project.

@param options optional: `project` to filter by, `includeSource` to read the sources, which a user who is not an admin
may ask for only with a `project` on which it has script `MANAGE`
@returns the shared modules
