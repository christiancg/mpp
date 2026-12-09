A shared module to save: a SimpleJS module an admin saves once for the whole server, which the scripts of the projects it is shared with import as `shared/<name>`.

Set exactly one of `AllProjects` (to true) and a non-empty `Projects`.

@param Name the module's name
@param Source the SimpleJS module source

## SharedModuleDefinition(string, string)
Creates a definition.

@param Name the module's name
@param Source the SimpleJS module source

## AllProjects
True shares the module with every project, present and future; null or false when `Projects` is used.

## Description
Free text describing the module, or null.

## Enabled
False keeps the module stored but not importable; null leaves it to the server's default, which is enabled.

## IfVersion
The version the stored definition must have, or the save is refused with `409-8`; `0` means the module must not exist yet. Null saves unconditionally.

## Name
The module's name: 3 to 64 characters from `A-Z a-z 0-9 _ -`.

## Projects
The existing projects the module is shared with, or null when `AllProjects` is used.

## Source
The SimpleJS module source. It imports only built-in modules and other shared modules.
