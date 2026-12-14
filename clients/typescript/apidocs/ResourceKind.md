# ResourceKind

What a resource holds: `config`, any JSON value; `secret`, a value sealed on the server and never returned; `service`,
a long-running module, one instance per node, whose exported functions other scripts call.
