Builds a `SharedModuleDefinition`.

## sharedWith(String...)

Shares the module with these projects only. Cannot be combined with `sharedWithAllProjects()`.

@param projects the projects whose scripts may import it
@return this builder

## sharedWithAllProjects()

Shares the module with every project, including the ones created later. Cannot be combined with `sharedWith`.

@return this builder

## description(String)

@param description free text
@return this builder

## enabled(boolean)

@param enabled `false` keeps it stored but not importable
@return this builder

## ifVersion(long)

@param version the version the stored definition must have, or the save is refused; `0` means it must not exist yet
@return this builder

## build()

@return the definition
@throws IllegalArgumentException when neither or both of `sharedWith` and `sharedWithAllProjects()` were chosen, or
`sharedWith` was given no project
