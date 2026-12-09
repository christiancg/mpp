# SharedModuleDefinition

A shared module to save: its `source` and the projects it is shared with, either `all_projects` or a non-empty
`projects`, never both. `enabled` defaults to `True` on the server, and `if_version` saves only when the stored
version matches (`0`: only when the module doesn't exist yet).

Raises:
    ValueError: both or neither of `all_projects` and a non-empty `projects`
