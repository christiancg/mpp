# StaticMountDefinition

A static mount to save: the literal `path_prefix` it serves (`/` or `/docs`) and the project `directory` it serves from
(`/public`). `index_file` is served for a directory (`index.html` when missing, and the empty string turns it off),
`fallback_file`, relative to the directory, answers a path that matches no file (a single-page app's `index.html`),
`cache_control` is sent with every file (`no-cache` when missing) and hidden files, whose names start with `.`, are
served only with `serve_hidden`.
