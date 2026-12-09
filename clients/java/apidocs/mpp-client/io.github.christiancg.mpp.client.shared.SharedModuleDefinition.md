A shared module to save: a SimpleJS module shared either with a list of projects or with all of them. Built with
`SharedModuleDefinition.builder(name, source)` followed by exactly one of `sharedWith(projects)` or
`sharedWithAllProjects()`. Every optional field left unset takes the server's default.

## builder(String, String)

@param name the module's name, 3-64 characters from `A-Z a-z 0-9 _ -`; scripts import it as `shared/{name}`
@param source its SimpleJS source
@return a builder

## name()

@return the name

## source()

@return the source

## allProjects()

@return whether it is shared with every project

## projects()

@return the projects it is shared with, empty when it is shared with all of them

## description()

@return the description

## enabled()

@return whether it is enabled, empty for the server's default

## ifVersion()

@return the required current version
