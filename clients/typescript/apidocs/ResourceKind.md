# ResourceKind

What a resource holds: `CONFIG`, any JSON value; `SECRET`, a value sealed on the server and never returned; `SERVICE`,
a long-running module, one instance per node, whose exported functions other scripts call.
