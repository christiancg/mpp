# Changelog

Every notable change to the MPP server, its Docker image and its bundled command-line client. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and versions follow [Semantic Versioning](https://semver.org/),
`0.x` for now, so anything may change in a minor release (see [docs/compatibility.md](docs/compatibility.md)).

Each entry names the wire `protocolVersion` and the `storageFormatVersion`, and says when either one moved. A new
storage format means a dump and restore, never just a jar swap. The client libraries under
[`clients/`](clients/README.md) are versioned and released on their own.

## [Unreleased]

Protocol version 1, storage format version 1: neither moves before the first release.

### Added

- The VS Code extension types `args` in a procedure by what calls it: `EntrypointArgs` for an entrypoint's procedure,
  `MiddlewareArgs` for a middleware's, `TriggerArgs` for an after trigger's, the shape of its own `args` for a
  schedule's, and every field of all of them for a procedure nothing binds. It was `any`, so nothing was offered after
  `args.`. Saving a definition file updates the hints of its procedure, even when TypeScript misses the file change.
- The VS Code extension types `resources.get` and `resources.instantiate` from the mirror's `resources/` files: the
  names of the enabled resources complete, a config answers its value's read-only shape, a secret a string and a
  service a stub of its exported functions, each returning a promise. They answered `any`. A name the mirror lacks is
  typed `string` (`any` in `tests/` and `shared/`). While the mirror's connection is open, a name the mirror lacks is
  checked against the server: one that exists gets a hint with a **Pull** quick fix, and a missing or disabled one a
  warning that the call will throw.
- The VS Code extension covers what a developer still had to leave it for: **New Document...** on a collection's
  **Documents** and in the document browser, written into the mirror; an **Indexes** node per collection listing each
  index and its kind, with **New Index...** (plain, compound, unique or text) and **Drop Index**, then the mirror's
  `indexes.json` pulled; **Explain** in the document browser's filter and pipeline tabs and **Explain Query** on a query
  file, showing the server's `analyze` result; **Import Documents...** from a JSON array or one-document-per-line (`.jsonl`) file in batches of
  500, every line checked first, and **Export Documents...** of a collection or the browser's filter; **Rename or
  Move...** (F2) on a project file or directory; a **Live** checkbox in the document browser that re-reads the page when
  another client changes a matching document; the server's version on each connection, with its state, protocol,
  uptime, HTTP port and cluster in the tooltip and in **Show Server Info** (an info icon on the connection and a palette
  command), which also prints the server's node-wide stats; and **Show Project Stats** on a project, with its
  collections, documents, sizes, indexes, files and live streams.
- Every client library has a `raw` pipeline step (`raw(...)` in TypeScript, Java and Python, `Raw(...)` in .NET) that
  sends an `AGGREGATE` step exactly as written, for a pipeline read from JSON, and composes with the typed steps and
  with `analyze`. A shared wire fixture, `aggregate.raw_steps`, keeps the four equal.
- The VS Code extension creates from the **Servers** tree: every group has a `+` and a **New ...** entry at the top
  of its context menu for collections, procedures, shared modules, resources (config, service or secret), entrypoints,
  middlewares, static mounts, schedules and a collection's triggers, and **Files** and its directories have **Upload
  Files...**, **New File...** and **New Directory...**. Definitions are written into the mirror of the right-clicked
  project, which is pulled first when there is none; collections, uploads and directories go straight to the server.
- The VS Code extension guides the JSON of every definition file and of the permissions document: JSON Schemas give
  completion of fields and allowed values, hover descriptions and errors before a push, in mirrors and in documents
  opened from the server, and **Add ...**/**Remove ...** lenses edit fields with a fixed set of values (global
  permissions, project, collection and script grants with pickers from the server, a trigger's `events`, a
  middleware's `match.methods` and `match.targets`).
- The VS Code extension links the `procedureName` of a trigger, schedule, entrypoint or middleware to its procedure:
  Ctrl/Cmd+click or F12 opens the mirror's copy, or the server's when the mirror has none, and the **Servers**
  tree has **Go to Procedure** on those rows.
- The VS Code extension browses documents: **Browse Documents** opens a panel per collection with a filter form (field,
  operator, value; all or any; sort; page size), paging, the matching count, a JSON view, a raw pipeline tab, and
  open, edit and delete on each row, plus **Delete Matching** and **Update Matching** over the filter. The form reads
  with `AGGREGATE`, so it needs only `READ`.
- The VS Code extension now covers the rest of the server's tooling operations: a **Users** node for admins with **New
  User...**, **Delete User**, **Set Password...** and a permissions document saved through `CHANGE_PERMISSIONS`;
  **Change My Password...**; **Set Owners...**, **Drop Project...**, **Drop Collection...** and **Reindex...**; the
  cluster's in-doubt distributed transactions in the Activity view with commit and abort; a **Test** lens on triggers;
  and, for admins, pushing, deleting and creating (**New Shared Module...**) shared modules from the mirror.
- Project quotas: fifteen per-project limits (collections, procedures, schedules, entrypoints, middlewares, static
  mounts, resources, concurrent scripts, live streams, document bytes, file bytes, file entries, services, service
  memory and service CPU), each defaulting to a configuration key. `CREATE_PROJECT` takes optional `quotas`, and the
  new `SET_PROJECT_QUOTAS` changes them later; an admin may set any value, an owner only up to the server default.
  `GET_PROJECT_STATS` reports each project's limits and use to its owners and admins, and dumps carry the overrides.
  Services gain per-project bounds: an instance count and a memory reservation per node (`ProjectServiceQuotaError`) and a CPU share in
  SimpleJS instructions over a 10-second window that slows a project's services instead of failing them; every
  service turn now yields its carrier thread. New error codes `400-63`, `403-8`, `413-4`, `500-50` and `503-25`,
  configuration keys `dataMaxBytesPerProject`, `maxServicesPerProject`, `serviceMaxMemoryBytesPerProject` and
  `serviceMaxInstructionsPerSecondPerProject`, metrics `mpp_service_instances`, `mpp_service_reserved_memory_bytes`,
  `mpp_service_instructions_total`, `mpp_service_throttled_turns_total` and `mpp_quota_refused_total`, and the MCP
  tool `set_project_quotas`. The VS Code extension creates projects with **New Project...**, optionally with their own
  quotas, and shows an owner or admin each project's **Quotas** with their use and limit, set and reset from the tree.
- Project resources: named configs, secrets and services that every script of a project reads through the new
  `resources` module (`get`, `has`, `names`). A config is any JSON value; a secret is sealed with AES-256-GCM under a
  per-server key file (`resourceKeyPath`), never returned over the wire and masked as `[secret:<name>]` in a run's
  console, error, stack, run history, server log lines, debugger output and test report; a service is a long-running
  module, one instance per node started by its first call, whose exported functions the project's scripts call, so a
  connection pool written on `net` is kept between runs. A service runs as its definer, has per-turn budgets instead of
  a deadline, and is retired by a re-save, delete, drop, definer revocation, idleness or shutdown, letting the calls it
  is running finish first. New operations `SAVE_RESOURCE`, `DELETE_RESOURCE` and `LIST_RESOURCES`, error codes
  `400-58`, `400-59`, `404-16`, `500-48`, `500-49` and `503-24`, configuration keys `resourceKeyPath`,
  `maxResourcesPerProject`, `resourceMaxValueBytes`, `servicesEnabled`, `maxServicesPerNode`, `serviceIdleTimeoutMs`,
  `serviceStartTimeoutMs`, `serviceStopTimeoutMs`, `serviceCallTimeoutMs`, `serviceMaxCallTimeoutMs`,
  `serviceMaxPendingCalls`, `serviceTurnInstructionBudget`, `serviceTurnTimeoutMs`, `serviceTurnMaxMemoryBytes`,
  `maxSocketsPerService` and `serviceRestartBackoffMs`, and the `SERVICE` run history kind, recorded by default.
  `node:test` gets `mock.resource` and `RUN_SCRIPT` gets `resources.instantiate`, to test code that uses them (see
  [docs/simplejs.md](docs/simplejs.md#project-resources)). A server whose projects hold a secret refuses to start
  without its key file rather than generate one that couldn't read them. Resources replicate across a cluster like the
  other definitions; a secret is sealed on the node that receives it, so only ciphertext crosses between nodes, every
  node must hold the same key file, a cluster node without one refuses to start, and the `HELLO` handshake refuses a
  peer with another key. Dumps carry configs and services but no secret values, and name each
  secret to set again after a restore. Every client library has a resources API, the MCP server has three new tools,
  and the VS Code extension lists resources, mirrors configs and services into `resources/`, and sets secrets from a
  password box without writing them to disk.
- Testing support for procedures: the bundled SimpleJS modules `assert` (`node:assert`, `assert/strict`) and `test`
  (`node:test`: `describe`/`it`/`test`, hooks, `skip`/`todo`/`only`, timeouts, subtests, `mock.fn`/`mock.method`),
  following Node 26, plus `mock.fetch` and `mock.net`, doubles that answer every `fetch` and socket of the run without
  touching the network. A `RUN_SCRIPT` that registers tests answers a test report as its result, selected with
  `args.testNamePatterns`; elsewhere `test()` refuses to run. Deep equality now compares `Geo`, `Vector`, `DbDateTime`
  and `DbTime` by value, in `util.isDeepStrictEqual` too. The VS Code extension adds a Test Explorer runner for a
  mirror's `tests/**/*.test.js`, with Run and Debug profiles (see [docs/simplejs.md](docs/simplejs.md#assert-and-test)).
- The jar's own client gets `--push`, which deploys a mirror directory into a project, and `--test`, which runs test
  files, prints the results, exits `1` on a failure, writes JUnit XML with `--junit` and annotates GitHub pull requests,
  so a pipeline needs only the jar or the Docker image. `clients/protocol/mirror-layout.json` keeps the jar's and the
  extension's reading of the mirror layout equal.
- Breakpoints in ad-hoc scripts: `DEBUG_SET_BREAKPOINTS` takes `script` (the full source) instead of `procedureName`,
  answers `sourceHash`, and any `RUN_SCRIPT` with that exact source pauses at them; frames of the run keep the module
  `main` and carry the source's hash. A session holds at most 64 scripts. Every client library has
  `setScriptBreakpoints`.
- Shared modules: a SimpleJS module an admin saves once for the whole server and shares with a list of projects or
  with every project, which their scripts import as `shared/<name>`, so a driver or utility library no longer has to
  be copied into every project. New operations `SAVE_SHARED_MODULE` and `DELETE_SHARED_MODULE` (admin only) and
  `LIST_SHARED_MODULES` (any user, filtered to the projects they can see), error codes `400-56`, `400-57`, `500-46`
  and `500-47`, and configuration key `maxSharedModules`. A shared module imports only built-ins and other shared
  modules, dropping a project takes it off every module, and modules replicate across a cluster like the other admin
  definitions (see [docs/simplejs.md](docs/simplejs.md#shared-modules)). Every client library has a shared-modules
  API, the MCP server has three new tools, and the VS Code extension lists them under each project and mirrors them
  read-only into `shared/`, with completion and go-to-definition.
- A debugger for procedures. A user with script `MANAGE` attaches a debug session to a project
  (`DEBUG_ATTACH`) and every run of its procedures pauses at the session's breakpoints, whatever started it:
  `CALL_PROCEDURE`, an HTTP entrypoint or middleware, an after trigger, a before trigger, a schedule or an import. A
  paused run shows its call stack, scopes and variables (read without running script code), evaluates expressions in
  any frame, steps over, into and out of calls, and supports conditional breakpoints, hit counts, logpoints,
  `debugger;` statements and pausing on thrown errors. Sessions span the cluster, a pause doesn't count against the
  run's timeout, and every pause is bounded (`scriptDebugMaxPauseMs`, `maxPausedRunsPerDebugSession`). New
  operations `DEBUG_ATTACH`, `DEBUG_CONFIGURE`, `DEBUG_SET_BREAKPOINTS`, `DEBUG_CONTROL`, `DEBUG_STACK_TRACE`,
  `DEBUG_SCOPES`, `DEBUG_VARIABLES`, `DEBUG_EVALUATE`, `DEBUG_SOURCE` and `DEBUG_DETACH`, pushed debug event frames,
  error codes `400-55`, `403-7`, `404-15`, `409-25`, `410-2` and `503-23`, configuration keys `scriptDebugEnabled`,
  `maxDebugSessions`, `maxPausedRunsPerDebugSession` and `scriptDebugMaxPauseMs`, and metrics
  `mpp_script_debug_sessions`, `mpp_script_debug_paused_runs` and `mpp_script_debug_pauses_total` (see
  [docs/simplejs.md](docs/simplejs.md#debugging)). The VS Code extension debugs procedures through an `mpp` debugger,
  and every client library has a debug API.
- A VS Code extension, [`clients/vscode`](clients/vscode/README.md), released on its own like the client libraries: it
  browses a server's projects, pulls one into a local mirror directory (procedures, entrypoints, middlewares, static
  mounts, schedules, triggers, schemas, files and chosen documents), pushes saved edits with `ifVersion` so a concurrent
  change is a conflict rather than an overwrite, and calls procedures, sends requests to entrypoints, opens mounts and
  follows the run history live.
- Scripts can read and write their project's files: a Node-shaped `fs` module (`fs`, `node:fs`, and `fs/promises`)
  with `readFileSync`, `writeFileSync`, `appendFileSync`, `existsSync`, `statSync`, `lstatSync`, `readdirSync`,
  `mkdirSync`, `rmSync`, `rmdirSync`, `unlinkSync`, `renameSync`, `copyFileSync` and `accessSync`, each also as a
  promise and a callback. Every call is the same request a client sends, as the user the script runs as, so grants,
  quotas, versions and replication apply; failures are Node-style errors (`ENOENT`, `EEXIST`, `EACCES`, ...). `/` is
  the project root, big reads are windowed and charged to `scriptMaxMemoryBytes`, and big writes go up in chunks to a
  hidden sibling that is moved into place. Before triggers and script operators have no `fs`, and writes inside
  `db.transaction` throw `EPERM` (see [docs/simplejs.md](docs/simplejs.md#the-fs-module)). No wire operation changed.
- Scripts get Node's `Buffer` (a `Uint8Array` subclass, as a global and the `buffer` module, with the usual encodings
  and the `read`/`write` number families) and a POSIX `path` module, on every scripting surface.
- Static sites: operations `SAVE_STATIC_MOUNT`, `DELETE_STATIC_MOUNT` and `LIST_STATIC_MOUNTS` serve a directory of a
  project's files on the HTTP port under a path prefix, with `ETag` and `Last-Modified` revalidation (`304`), single
  byte ranges (`206`, `416`), precompressed `.br` and `.gz` siblings, `HEAD`, an index file, a fallback file for
  single-page apps, a `Cache-Control` per mount and a `308` to a directory's slash. An entrypoint matching the same path
  wins, and a `HEAD` on a `GET` entrypoint's path answers `405` rather than the mount. A file is streamed in 256 KiB
  windows at one version, a change mid-stream cuts the connection rather than mixing versions, and files that stay busy
  answer `503`. A mount serves as its definer, who needs `READ` on the project, replicates like an entrypoint and is
  written by `--dump`, a revoked one restoring disabled. Error codes `400-53`, `400-54`, `409-24`, `500-44` and `500-45`; config key
  `maxStaticMountsPerProject` (see [docs/files.md](docs/files.md#static-sites)).
- Config key `httpHostProjects` maps host names to projects, which the HTTP port then serves from the root path,
  entrypoints and static mounts alike.
- The jar client copies directories: `--upload <local> --project p --to /remote [--delete-extra]` writes every file to a
  hidden sibling and moves it into place, refusing the whole upload when a name breaks the file path grammar, and
  `--download /remote --project p --to <local> [--overwrite]` reads them back window by window. `--dump` now carries each
  whole project's files after its definitions (`MAKE_DIRECTORY`, then `WRITE_FILE` to a sibling and `MOVE_FILE`), so
  `--restore` replaces them in one step; `--no-files` leaves them out.
- The client libraries gain `uploadDirectory` (`upload_directory` in Python, `UploadDirectoryAsync` in .NET): a local
  tree uploaded file by file, empty directories included, with an option that deletes the remote extras.
- Binary HTTP bodies: an entrypoint or middleware request with a non-textual `Content-Type` (or none, and bytes that
  aren't UTF-8) reaches the script as a `Buffer`, and a script returning a `Buffer` or `Uint8Array` sends its raw
  bytes, as `application/octet-stream` unless it sets a `Content-Type`. An untyped body that isn't UTF-8 used to answer
  `400`.
- An MCP server in the jar: `java -jar mpp.jar --mcp --host ... --user ...` (password from `MPP_PASSWORD`) speaks the
  Model Context Protocol on stdin/stdout, so Claude Code, Claude Desktop and other MCP hosts can build and run projects
  as that one user, every call checked against its grants by the server. It has a tool per client-facing operation
  except `AUTHENTICATE`, `CLOSE_CONNECTION`, `LISTEN` and `STOP_LISTEN` (admin-only ones hidden from other users),
  plus local tools confined to `--local-root`: `upload_directory`, `download_directory`, `upload_file`,
  `download_file`, `session_info`, and `http_request`, which sends one request to the server's HTTP listener to check an
  entrypoint or a static mount. The protocol, scripting and project-files references are served as `mpp://` resources, one per
  heading. A reply over 100,000 characters is cut, and a call whose connection broke is reported as of unknown outcome,
  never resent. It runs from the Docker image too (see [docs/mcp.md](docs/mcp.md)). No wire operation changed.
- `SERVER_INFO` tells an authenticated user where the HTTP listener is: `http` holds its `port` and `tlsEnabled`,
  and is left out while `httpPort=0`. Anonymous callers still see only `state`.
- A trigger takes its own `timeoutMs` (`SAVE_TRIGGER`, `LIST_TRIGGERS`, dumps, `--push`, MCP and every client),
  capped by the new `triggerMaxTimeoutMs` (300 s). Zero uses `triggerTimeoutMs`; a negative value, one above the
  ceiling, or any value on a before trigger is refused with `400-14`.
- Indexes travel with a project: the VS Code mirror and the jar's `--push` carry a collection's indexed fields as
  `collections/<collection>/indexes.json`, a sorted JSON array of field names (or objects, for the unique
  and text ones below). `--push` sends it as `CREATE_INDEX` after
  the schema and before the triggers and never drops an index; the extension pulls it from `GET_PROJECT_STATS`,
  creates new indexes on save and drops a removed field only through **MPP: Push**, which lists each drop among the
  deletions it asks about.
- Compound and unique indexes. `CREATE_INDEX` takes several fields joined with commas (`"tenantId,email"`, up to four),
  and that one index answers an `AND` that tests every one of them with `EQUALS`. `"unique": true` refuses a second
  document with the same value, ignoring case, with the new error code `409-26`; a document whose field is null or
  missing is never a duplicate. The rule holds for single and bulk saves, transactions and every node of a cluster, and
  creating a unique index over existing duplicates is refused and names two of them. `GET_PROJECT_STATS` lists
  `uniqueIndexes`, and dumps, `--push`, the MCP server, every client library and the VS Code extension carry them (see
  [docs/protocol.md](docs/protocol.md)).
- Atomic updates. `SAVE` takes `set` and `unset` instead of a `document`, with an `_id` or a `condition`, and changes
  single fields, nested ones included, reading and writing in one step, so concurrent increments never lose one. A
  `set` entry gives a field a `value`, a copy of another field (`fromField`) or the result of a `MAP` `operator`
  (`SUM`, `SUBTRACT`, ...), always computed from the document as it was before the update. It never inserts, and one
  document that can't take the change refuses the whole request with the new error code `400-60`, naming the document
  and the field. Schemas, unique indexes, triggers and transactions see the finished document. Scripts get
  `db.update` and `db.updateById`, the MCP server takes both fields, and every client library has `update` and
  `updateById` with an `Update` builder (see [docs/protocol.md](docs/protocol.md#save-insert-or-update) and the
  counters recipe in [docs/recipes.md](docs/recipes.md#counters-and-stock)).
- Create-only bulk saves. `BULK_SAVE` takes `failOnUpdate`, as `SAVE` does: if any `_id` of the batch exists the whole
  batch is refused with `409-18`, which names up to 10 of them, and nothing is written. Scripts call it
  `db.bulkInsert`, the client libraries `bulkInsert` (`bulk_insert`, `BulkInsertAsync`), Spring's `MppTemplate` and the
  MCP server's `bulk_save` have it too. [docs/protocol.md](docs/protocol.md#saving-only-if-it-doesnt-exist) lists how
  each operation saves only what doesn't exist.
- Pattern and word search. `FILTER` takes two new field operators that work on any string field: `REGEX`, a
  JavaScript regular expression with optional `i`, `m` and `s` flags, and `TEXT`, which matches words ignoring case and
  accents, all of them (`ALL`), any (`ANY`) or consecutive (`PHRASE`), optionally as word prefixes for autocomplete.
  Both search the string elements of an array too, and work wherever a filter does: `AGGREGATE`, `LISTEN`, a save or
  delete `condition` and the script `db` module. On an indexed field they test each distinct indexed value once and
  read no document, and a `REGEX` anchored on a literal (`^abc`, with or without `i`) walks only that slice of the
  index. New error codes `400-61` (invalid pattern, flags or query) and `400-62` (a pattern ran out of steps on one
  value), and configuration keys `filterMaxPatternLength` and `filterRegexStepBudget`. Every client library has `regex`
  and `text` conditions; Spring Data derives `StartingWith`, `EndingWith`, `Like`, `NotLike` and `Regex` queries, and
  .NET LINQ translates `Regex.IsMatch`, `StartsWith` and `EndsWith` (see
  [docs/protocol.md](docs/protocol.md#pattern-and-word-search) and the search recipe in
  [docs/recipes.md](docs/recipes.md#search)).
- Text indexes. `CREATE_INDEX` with `"text": true` builds a word index on one field: the words `TEXT` reads, each
  pointing at the documents that hold it, so a `TEXT` filter reads only the documents holding the query words instead
  of testing every distinct value. It lives beside the field's ordinary index, which every other operator keeps using,
  is kept up to date in the background like any index, answers its own writes at once, and builds in sorted runs merged
  on disk when the field's words don't fit the build's memory share. `DROP_INDEX` takes `"text": true`, `REINDEX` of a field rebuilds its text index too,
  `GET_PROJECT_STATS` lists the fields under a new `textIndexes`, and `analyze` names it `<field>~text`. It replicates
  like any index in a cluster, `--dump`/`--push` and the VS Code extension's `indexes.json` carry it as
  `{"field", "text": true}`, the MCP index tools take `text`, and every client library has `createText` and
  `dropText` (see [docs/protocol.md](docs/protocol.md#pattern-and-word-search)).
- Live entrypoints: an entrypoint saved with `"live": true` (a `GET`) answers a browser's `EventSource` with
  server-sent events. Its procedure calls `stream()` from the new `live` module with one query or several named ones,
  and the server sends their results at once and again whenever they change, on top of the `LISTEN` machinery, with
  heartbeats, `Last-Event-ID` resumption, jittered `retry`, an optional `while` query that ends the stream, and `end`
  events when a stream ends on purpose. A query reads only the entrypoint's own project and is validated like a `db.aggregate`. A stream closes on redeploy, definer loss, its lifetime, an oversized result, a
  stalled reader and shutdown, and the client reconnects. New operation `CLOSE_LIVE_STREAMS` (admin, owner or script
  `MANAGE`; one entrypoint, a project, or for admins the whole server, across the cluster), `liveStreams` in
  `GET_PROJECT_STATS` (per project and entrypoint for managers, node-wide for admins), the `mpp_live_streams` metric,
  and configuration keys `maxLiveStreams`, `maxLiveStreamsPerProject`, `maxLiveQueriesPerStream`,
  `liveStreamLifetimeMs`, `liveHeartbeatIntervalMs`, `liveMaxEventBytes` and `liveRetryMs` (see
  [docs/protocol.md](docs/protocol.md#live-entrypoints) and the live order status recipe in
  [docs/recipes.md](docs/recipes.md#live-order-status)). The Java, TypeScript, .NET and Python clients read `live`, save it
  and close live streams (per entrypoint, per project, and server-wide for admins); the VS Code extension mirrors `live`,
  marks live entrypoints in the tree with their open-stream count and adds **Close Live Streams** and **Close All Live
  Streams**.
- An inline `procedure` of `SAVE_ENTRYPOINT` and `SAVE_MIDDLEWARE` takes its own `ifVersion`, which every client library
  now sends instead of refusing it.
- The VS Code extension type-checks a mirror's scripts: the `jsconfig.json` it generates turns on `checkJs`, not
  strict, and a bundled TypeScript plugin accepts a top-level `return` and checks the value it returns. An existing
  `jsconfig.json` is left as it is.
- `scriptRunHistoryFailureKinds` (default `ENTRYPOINT,MIDDLEWARE`) records the failed runs of its kinds even when
  `scriptRunHistoryKinds` leaves them out, so the `runId` a failed HTTP request answers with always finds its row while
  successful requests write nothing.
- A response header may carry several values: an entrypoint envelope, an egress `next({headers})` and `reject(...)`
  accept a non-empty array for a header, written as one header line per value, so a response can set two cookies.
  Egress middlewares see a header sent several times as an array, and the VS Code extension's **Send Request...** shows
  each value on its own line instead of joining them with commas.
- Middlewares wrap static files and unrouted paths: `match.targets` (`ENTRYPOINT`, `FILE`, `UNROUTED`; entrypoints
  only when missing) lets a middleware guard a directory of static files, answer CORS preflights for every route without
  an `OPTIONS` entrypoint per route, replace the server's `404`/`405`, or log every request. Middleware runs get
  `args.target`. A file or unrouted request that no middleware selects is served as before, with no script slot.
- SimpleJS has `self`, the global object as in a worker, so a bundled library that looks for the global object
  through it (`lodash-es`) works.
- [docs/recipes.md](docs/recipes.md): bundling npm packages into a procedure or shared module (which packages work and
  which can't), user accounts with unique emails, scrypt passwords, sessions, sign-in throttling, password reset and
  sign in with Google, CORS and money as integer cents. [`examples/auth`](examples/auth) is that account system as a
  mirror directory to deploy with `--push`, covered by the new `examples` integration suite.
- Regular expressions with the `u` or `v` flag accept `\A`, `\z` and `\Z`: the start of the input, its end, and its end
  or just before a final line terminator, whatever the `m` flag says. They were syntax errors; without `u` or `v` they
  still match the plain letter.

### Changed

- `LIST_SCRIPT_RUNS`, `CANCEL_SCRIPT_RUN`, `LIST_TRIGGER_RUNS`, `RESOLVE_TRIGGER_RUN` and the `DEBUG_*` operations have
  their own error codes for a failure of the operation itself, `500-62` to `500-66`. They answered `400-9`, "Script
  execution failed", which now always means a script failed.
- Run log lines name the procedure in `procedureName` (it was `procedure`), and a service's line ends in `durationMs` and
  `outcome`, both as in `script_runs`. A clean stop read "stopped after 12ms".
- The MCP tool `session_info` answers `tlsEnabled` (it was `tls`), as `server_info` does.
- The VS Code extension's hover of a resource shows `definer` and `disabledReason`, as the other hovers do, and **Drop
  Project...** lists what is deleted.
- A naming audit after that pass, below, closes what it left. Again a client, a server, a mirror and a stored script must
  all be from this release.
  - Requests and replies: a node is named by its id, in `nodeId` of `LIST_SCRIPT_RUNS`, `LIST_TRIGGER_RUNS`, `script_runs`
    and the debugger's `stopped` event and in `nodeIds` of the debugger's replies (they were addresses, in `node` and
    `nodes`), and is `local` on a standalone server. A recorded trigger run is `triggerRunId` in `LIST_TRIGGER_RUNS` and
    `RESOLVE_TRIGGER_RUN` (it was `runId`, which now always names one execution). File replies answer `sizeBytes` (it
    was `size`), `READ_SNAPSHOT` `documents` (it was `results`), `LIST_RESOURCES` `pendingCallCount` (it was
    `pendingCalls`), `SERVER_INFO` `aliveMemberCount` (it was `aliveMembers`) and the `stopped` event `errorName` and
    `errorMessage` (they were `exceptionName` and `exceptionMessage`).
  - Pipelines: `JOIN` takes `resultField` (it was `asField`), as `REDUCE` does, and `CAST` converts to `CUSTOM` (it was
    `JSON_CUSTOM`).
  - Run log lines read `outcome=OK`, or `outcome=ERROR error=<name>: <message>`, with the outcomes of `script_runs` (they
    said `ok` or put the error in `outcome`).
  - `GET_PROJECT_STATS`: `triggers.recordedRunCount` (it was `pendingRuns`, though it counts dead-lettered runs too),
    `memory.cacheMaxBytes` (it was `maxMemoryBytes`), `background.indexQueued` and
    `background.maintenanceQueued` (they were `pending` and `maintenance`), and `...EntryCount` for the entries of
    each cache (it was `...Entries`). The protocol reference now describes every field.
  - Error codes: `400-23` is `SCHEMA_VALIDATION_STEP_BUDGET_EXCEEDED`, `413-3` `PROJECT_FILE_QUOTA_EXCEEDED`, `500-22`
    `ERROR_GATHERING_PROJECT_STATS` and `503-15` `LISTEN_BUDGET_EXHAUSTED`. The codes didn't change.
  - Messages: every saved or dropped thing reads "Document saved successfully", and a module a script can't use where it
    runs says "db is not available here".
  - Scripts: `ProjectServiceQuotaError` and `TooManyServicesError` (they were `ProjectServiceCapacityError` and
    `ServiceCapacityError`), and a run's `lastError` starts with a name ending in `Error`.
  - Configuration: `cacheMaxBytes` (it was `maxMemory`), `transactionMaxOperations` (it was `transactionMaxOps`),
    `backgroundThreads` (it was `backgroundProcessingThreads`), `maxSocketsPerRun` and `maxSocketsPerService` (they were
    `scriptNetMaxSockets` and `serviceNetMaxSockets`), `scriptRunHistoryQueueMaxRuns` (it was
    `scriptRunHistoryMaxQueued`) and `triggerDeadLetteredRunRetentionMs` (it was `triggerDeadLetterRetentionMs`).
    `maxUnsentResponseBytes` and `maxConcurrentPasswordChecks` take `auto` for the derived value (it was `0`, now
    refused).
  - Run history: a before trigger's row has the writer as its `username`, whose permissions it ran with (it was the
    definer), as `LIST_SCRIPT_RUNS` says, and a service's row has no `procedureName` (it repeated the service's name).
  - Client libraries: permissions are sent as `globalPermissions`, `projectPermissions`, `collectionPermissions` and
    `scriptPermissions`, a directory upload answers `uploadedCount` and `deletedCount`, and every renamed field above has
    its new name. Python's `update` and `delete_where` take `condition`, and Spring properties are `mpp.retry-policy.*`
    (they were `mpp.retry.*`).
  - VS Code extension: commands that ask something end in `...` (**Call Procedure...**, **Send Request...**, **Debug
    Procedure...**, **Test Trigger...**, **Add Connection...**), and **Show Activity of Project** is **Show Project
    Activity**. Their lenses read the same way, failure messages start with the command's title, exports default to
    `.jsonl`, and a name of 1 or 2 characters is refused as you type it, as the server does.
- One last pass gives every thing one name. A client, a server, a mirror and a stored script must all be from this
  release.
  - Requests and replies: a run names its trigger `triggerName`, `LIST_SCHEDULES` answers `nodeId` (it was `owner`),
    `BULK_SAVE` answers `insertedIds` and `updatedIds` (they were `inserted` and `updated`), `MAKE_DIRECTORY` takes
    `createParents` (it was `recursive`), a full `REINDEX` answers `primaryKeyEntryCount` and `unversionedEntryCount`,
    `SERVER_INFO` answers `http.tlsEnabled` (it was `tls`), and `GET_PROJECT_STATS` answers `scripts.refused` (it was
    `rejected`) and a project's `files` as `entryCount` and `sizeBytes`. The `SUBS` operator is `SUBTRACT`.
  - Runs: the status `DEAD` and the outcome `DEAD_LETTER` are `DEAD_LETTERED`, a write a before trigger turned down is
    `REJECTED` (it was `REJECT`), and the error names `InvalidEnvelope`, `LiveStreamRefused`, `CommitFenced`,
    `CommitFailed` and `ScriptPendingResultError` are `InvalidEnvelopeError`, `LiveStreamRefusedError`,
    `CommitFencedError`, `CommitFailedError` and `ScriptResultPendingError`. A run's metrics answer
    `memoryBudgetBytes` (it was `memoryBudget`).
  - Scripts: `args.triggerName` and `args.entrypointName` (they were `trigger` and `entrypoint`), a live query's
    `pipeline` (it was `steps`), `insertedIds` and `updatedIds` from
    `db.bulkSave` and `db.bulkInsert`, and `logRange` in a test report's entry (it was `logs`).
  - Error codes: every limit is `TOO_MANY_...`, every failed operation `ERROR_...ING_...`, and their messages read
    "Error saving the document". The codes didn't change. A missing collection is `404-11` in the trigger and schema
    operations too (it was `404-4`, an unknown project).
  - Configuration: `dataPath` (it was `filePath`), every size in bytes ends in `Bytes`, every period of a repeated task
    in `IntervalMs`, and every count is `max...` or `...Max...`: `maxLogFileBytes`, `maxPageBytes`, `maxDocumentBytes`,
    `maxRequestBytes`, `clusterMaxFrameBytes`, `filesMaxFileBytes`, `aggregateTotalMaxBytes`,
    `serviceTurnMaxMemoryBytes`, `procedureCacheMaxEntries`, `triggerQueueMaxRuns`, `scheduleQueueMaxRuns`,
    `scheduleTickIntervalMs`, `scheduleRefreshIntervalMs`, `scriptRunHistorySweepIntervalMs`,
    `liveHeartbeatIntervalMs`, `schemaValidationStepBudget`, `maxSnapshots`, `maxLiveStreams`,
    `maxLiveStreamsPerProject`, `maxLiveQueriesPerStream`, `maxDebugSessions`, `maxPausedRunsPerDebugSession`,
    `maxFileEntriesPerProject`, `maxPatternsPerSchema`, `maxDeadLetteredRunsPerProject` and
    `maxConcurrentFetchesPerRun`.
  - Metrics: `mpp_trigger_runs_total`, `mpp_schedule_runs_total`, `mpp_trigger_runs_queued`, `mpp_schedule_runs_queued`,
    `mpp_scripts_refused_total`, `mpp_quota_refused_total` and `mpp_document_bytes`.
  - Command line and MCP: `--force` is `--overwrite`, `session_info` answers `username` (it was `user`), and
    `get_project_stats` no longer offers a `project` it ignored.
  - VS Code extension: a debug configuration takes `procedureName` (it was `procedure`), the setting
    `mpp.remotePollIntervalMs` replaces `mpp.remotePollSeconds`, and a permissions document has `globalPermissions`,
    `projectPermissions`, `collectionPermissions` and `scriptPermissions`, as `CHANGE_PERMISSIONS` does.
  - Client libraries: the same class, method and argument names in the four of them. `bulkSave` and `bulkInsert`
    replace `saveAll` and `insertAll`, `staticMounts()` replaces `mounts()` and `scriptRuns()` the admin `scripts()`.
    A project's `stats()` no longer sends a `project` the server ignored; it answers every project the user can see.
- Every request and reply names its project and collection `project` and `collection`, as the run lists, debug sessions
  and trigger events already did. They were `projectName` and `collectionName`, which are now ignored like any
  unknown field: a request that still sends them answers `400-1` where the field is required, and runs without that
  filter where it is optional (`CLOSE_LIVE_STREAMS`, `LIST_TRIGGERS`, `LIST_SHARED_MODULES`). `START_SNAPSHOT` takes and
  answers `collections` (it was `collectionNames`), and the MCP tools take the same names. Every client library sends
  the new ones, so a client and a server must both be from this release.
- `LIST_SCRIPTS` and `CANCEL_SCRIPT` are now `LIST_SCRIPT_RUNS` and `CANCEL_SCRIPT_RUN`, and the MCP tools
  `list_script_runs` and `cancel_script_run`, since they act on runs and not on stored scripts. The list comes back in
  `runs`, as in `LIST_TRIGGER_RUNS` (it was `scripts`).
- A field is named by `field`, and several by `fields`, in every request, as a `FILTER` already did (they were
  `fieldName` and `fieldNames`). That covers the `SORT`, `GROUP_BY` and `DISTINCT` steps, the `MAP` operators, `CAST`,
  the entries of `set`, `CREATE_INDEX`, `DROP_INDEX`, `REINDEX`, their MCP tools and a mirror's `indexes.json`.
- A document travels as `document` in `SAVE` and in the reply of `FIND_BY_ID`, and several as `documents` in
  `BULK_SAVE`, as `TEST_TRIGGER` already did (they were `object` and `objects`). The rows of `admin/transactions` follow.
- Fixed values are upper case everywhere, as `events`, `phase` and the run kinds already were: a trigger's `timing`
  (`AFTER`, `BEFORE`) and `mode` (`DOCUMENT`, `BATCH`), every `decision` (`COMMIT`, `ABORT`, `REPLAY`, `DISCARD`,
  `ACCEPT`, `REPLACE`, `REJECT`), a resource's `kind` (`CONFIG`, `SECRET`, `SERVICE`), a service instance's `state` and
  the `outcome` of a run in `script_runs` and in the debugger's `ended` event. The lower case ones are refused. File
  encodings, the names of debug events and the labels of the metrics keep their lower case.
- Counts are named like `deletedCount` and `updatedCount`: `DELETE_FILE` answers `deletedCount`, `MOVE_FILE`
  `movedCount`, `MAKE_DIRECTORY` `createdCount` and `CLOSE_LIVE_STREAMS` `closedCount` (they were `deleted`, `moved`,
  `created` and `closed`).
- `READ_SNAPSHOT` pages with `after` and `next`, as `LIST_FILES` does (they were `afterId` and `lastId`).
- `LIST_TRANSACTIONS` and `RESOLVE_TRANSACTION` name a transaction `transactionId`, the id `START_TRANSACTION` answers
  (it was `dtxId`).
- A run names its procedure `procedureName`, as the trigger, schedule or entrypoint behind it does: in
  `LIST_TRIGGER_RUNS`, the debugger's `stopped` event and `script_runs` (it was `procedure`).
- `400-44` is named `TOO_MANY_DELETE_MATCHES`, `400-45` `TOO_MANY_UPDATE_MATCHES` and `409-20` `FILE_ALREADY_EXISTS`,
  like the other limits and conflicts (they were `DELETE_MATCHES_TOO_MANY`, `UPDATE_MATCHES_TOO_MANY` and
  `FILE_EXISTS`). The codes didn't change.
- `400-40` is named `TOO_MANY_COLLECTIONS`, `400-42` `TOO_MANY_INDEXES`, `400-51` `INVALID_FILE_PATH`, `400-52`
  `INVALID_FILE_CONTENT` and `500-4` `ERROR_SETTING_PASSWORD`, like their neighbours and the operation `SET_PASSWORD`
  (they were `TOO_MANY_COLLECTIONS_FOR_PROJECT`, `TOO_MANY_INDEXES_FOR_COLLECTION`, `FILE_PATH_INVALID`,
  `FILE_CONTENT_INVALID` and `ERROR_CHANGING_PASSWORD`). The codes didn't change; the message of `500-4` follows its
  name.
- `STAT_FILE` and `LIST_FILES` answer `updatedAt`, as every definition does (it was `modifiedAt`), and
  `DEBUG_SET_BREAKPOINTS` answers `sourceHash` for a script too (it was `scriptHash`). The client libraries follow.
- A document is called a document, no longer an entry: in the messages of `400-2`, `400-28`, `404-2` and `500-6` to
  `500-10` and of `SAVE`, `BULK_SAVE` and `DELETE`, in the names of `400-2` (`DOCUMENT_TOO_LARGE`) and `404-2`
  (`DOCUMENT_NOT_FOUND`) in the clients, in the `documentCount` of `GET_PROJECT_STATS` (it was `entryCount`), and in the
  configuration key `maxDocumentBytes` (it was `maxEntrySize`).
- JavaScript inside a pipeline is called a script operator everywhere, no longer also a pipeline script. Its
  configuration keys are now `scriptOperatorInstructionBudget`, `scriptOperatorTimeoutMs` and
  `scriptOperatorMaxSourceBytes` (they were `aggregationScript...`).
- A folder of project files is called a directory, the name `MAKE_DIRECTORY` and the `DIRECTORY` kind already use. The
  `folder` field of a static mount is now `directory`, on the wire and in the client libraries, and the MCP tools are
  `upload_directory` and `download_directory` (they were `upload_folder` and `download_folder`). The VS Code extension
  says **New Directory...** and **Pull Project into Directory...**.
- The rows an admin reads in `admin/collection_usage` and `admin/trigger_runs` name their target `project` and
  `collection` (they were `projectName` and `collName`), and those in `admin/transactions` `targetProject` and
  `targetCollection` (it was `targetColl`). A row of `admin/trigger_runs` also names its `event`, as
  `LIST_TRIGGER_RUNS` does (it was `eventType`).
- `AGGREGATE`, `LISTEN` and `LIST_USERS` take their steps in `pipeline`, the word the docs and the clients already use
  (it was `aggregationSteps`), and so do the MCP tools `aggregate` and `list_users`.
- The code of a procedure or a shared module is `source` when it is saved, as it already was when it is listed and for
  a service (it was `script`). That covers `SAVE_PROCEDURE`, `SAVE_SHARED_MODULE`, the inline `procedure` of
  `SAVE_ENTRYPOINT` and `SAVE_MIDDLEWARE`, their MCP tools and the clients' `ProcedureDefinition`. `RUN_SCRIPT` and the
  script operators keep `script`.
- `CALL_PROCEDURE` names its procedure `name`, as `SAVE_PROCEDURE` and `DELETE_PROCEDURE` do (it was `procedureName`).
- `LIST_STATIC_MOUNTS` answers `staticMounts` (it was `mounts`).
- Three error codes have names that say what they cover: `409-8` is `DEFINITION_VERSION_CONFLICT` (it was
  `PROCEDURE_VERSION_CONFLICT`), `400-13` is `INVALID_SOURCE` (it was `INVALID_PROCEDURE`) and `400-43` is
  `INVALID_REQUEST` (it was `INVALID_COMMAND`), with the message "The request is not valid". The codes didn't change.
- `SERVER_INFO` answers `startedAt` (it was `startedAtMs`), and an `analyzeResult` has `startedAt`, `endedAt`,
  `durationMs` and `scriptMs` (they were `startTime`, `endTime`, `durationMillis` and `scriptMillis`).
- The configuration keys `maxTriggersPerCollection`, `maxSchedulesPerProject` and `maxSchedulesPerUser` are named like
  the other limits (they were `triggerMaxPerCollection`, `scheduleMaxPerProject` and `scheduleMaxTotalPerUser`).
- A distributed transaction nobody has resolved yet is called in doubt everywhere, no longer also stuck. The VS Code
  extension lists them under **In-doubt transactions**, and its **Retry Trigger Run** is now **Replay Trigger Run**,
  the name of the decision it sends.
- A trigger run that used up its attempts is called dead-lettered everywhere, no longer also a dead run or a dead
  letter. Its status is `DEAD_LETTERED` (it was `DEAD`). The VS Code extension
  lists them under **Dead-lettered trigger runs**, and its **Cancel Script** is now **Cancel Script Run**.
- A trigger with `timing: "BEFORE"` is called a before trigger everywhere. It was also called a before hook and a
  before-write hook. The configuration keys are now `beforeTriggerInstructionBudget` and `beforeTriggerTimeoutMs`
  (they were `beforeHook...`), the run kind is `BEFORE_TRIGGER` (it was `BEFORE_HOOK`) in the run history,
  `LIST_SCRIPT_RUNS`, debug sessions and `scriptRunHistoryKinds`, and `400-21` is named `BEFORE_TRIGGER_REJECTED` in the
  clients.
- The docs, `default.cfg`, the MCP tool titles and the client API docs say *procedure* everywhere, the name the
  operations already use. No operation, field or error code changed.
- `resources.get` answers every secret as a string: its value when it was saved as one, and the value's JSON text
  otherwise, so a script reads an object secret with `JSON.parse`. Each string inside the value and the text itself
  are masked, so a field logged after `JSON.parse` is still `[secret:<name>]`, and a number or boolean secret is now
  masked too.
- The VS Code extension's **Run as Query** and the document browser's pipeline tab send their steps with the client's
  `raw` step instead of running them as a script, so they need only `READ` on the collection, no longer script `RUN` on
  the project.
- `triggersEnabled` now defaults to `true`, so after triggers and before triggers work out of the box, and
  `triggerTimeoutMs` defaults to 5 s instead of 1 s, as long as one `fetch`.
- An entrypoint or middleware reply the server can't send is recorded in the run history as a failed run
  (`errorName` `InvalidEnvelopeError`) instead of `ok`.
- A project whose middleware definitions can't be read answers `500` for its static files too, not only its
  entrypoints, since an unreadable middleware may be the one guarding them.
- A `SAVE` with `set` or `unset` by `_id` (`update`/`updateById` in the clients, `db.updateById` in scripts) now shares
  its log force with the other writes queued on its collection, like a plain `SAVE`: with `syncWrites=true`, 8 clients
  updating different documents went from about 250 to about 800 updates per second. Updates of one `_id` still apply
  one after another, each reading the value the previous one left.

- MPP is now the Micro Project Platform, and the unit a collection lives in is a **project**, no longer a database.
  Everything that named a database names a project:
  - operations `CREATE_PROJECT`, `DROP_PROJECT`, `LIST_PROJECTS`, `SET_PROJECT_OWNERS` and `GET_PROJECT_STATS`, and
    the `project` field on every request;
  - the `projects` list of `LIST_PROJECTS`, the users' `projectPermissions` and `ownedProjects`, the
    `project|collection` collection-permission keys and the `CREATE_PROJECT`/`DROP_PROJECT` global permissions;
  - error codes `PROJECT_NOT_FOUND` (`404-4`), `PROJECT_ALREADY_EXISTS` (`409-2`),
    `TOO_MANY_COLLECTIONS` (`400-40`), `TOO_MANY_PROJECTS` (`400-41`), `ERROR_CREATING_PROJECT`,
    `ERROR_SETTING_PROJECT_OWNERS`, `ERROR_DROPPING_PROJECT` and `ERROR_LISTING_PROJECTS` (`500-11` to `500-14`);
    the numbers are unchanged;
  - config keys `maxProjects`, `maxCollectionsPerProject`, `maxProceduresPerProject`,
    `maxConcurrentScriptsPerProject` and `maxSchedulesPerProject`;
  - the `mpp_projects` metric, the client's `--projects` dump flag, the scripts' `db.listProjects()`, and the
    `project` field of trigger events, run rows and the run directories;
  - the client libraries' `Project` type, `client.project(...)` and `listProjects()`, and Spring's
    `@MppEntity(project = ...)` and `mpp.project`.
- The `admin` metadata keeps its projects in `admin/projects`.
- The default messages of `400-13`, `400-18`, `403-4`, `403-5`, `403-6` and `409-8` name every definition they now
  cover (services, shared modules, static mounts, schedule args and resource values) instead of only procedures and
  triggers. The codes and their names are unchanged.
- A server whose secrets were sealed with another resource key than the one it loaded logs a
  `RESOURCE KEY WARNING` at startup naming each of them, instead of failing only when a script reads one.
- The Python client's keyword arguments no longer shadow built-ins: `find_by_id` and `delete` of `Collection`,
  `AsyncCollection`, `TransactionCollection` and `AsyncTransactionCollection` take `id_` instead of `id`,
  `Users.list`, `AsyncUsers.list` and the query builder's `filter` take `condition` instead of `filter`, and
  `DebugSession.variables` and `AsyncDebugSession.variables` take `kind` instead of `filter`. A call that passes them
  by position is unaffected. Its private packages are now `mpp.internal`, `mpp.aio` and `mpp.blocking` (they were
  `mpp._internal`, `mpp._async` and `mpp._sync`); nothing exported from `mpp` moved.
- The Docker image is based on Alpine 3.25 (it was 3.24).
- The Java client is built and tested against Jackson 3.3, Spring Framework 7.1, Spring Data 2026.1 and Spring Boot 4.2
  (they were 3.2, 7.0, 2026.0 and 4.1).

### Fixed

- A commit forced with `RESOLVE_TRANSACTION` while the transaction's coordinator was down lost the documents the
  coordinator itself held: it aborted its own part when it restarted. Another participant that was down could lose its
  part the same way. A restarted node now asks the others before it aborts, and the forced commit is delivered to every
  participant when it returns.
- `LIST_TRIGGER_RUNS` answered `OK` with no runs when a node could not read them, and `RESOLVE_TRIGGER_RUN` answered
  `resolved: false`, or `true` for a `DISCARD` that could not delete the run. They answer `500-64` and `500-65`, also when
  the node that failed is another one of the cluster.
- `LIST_TRANSACTIONS` left out what another node of the cluster could not read and answered `OK`, so an in-doubt
  transaction could be missing. It answers `500-24`, as it already did when the node asked could not read its own.
- In the VS Code extension's Activity view, a list the server couldn't read hid the other ones. Its error now shows in
  its own section. **Replay Trigger Run**, **Discard Trigger Run** and **Cancel Script Run** say when there was nothing
  left to act on; they did nothing and said nothing.
- The `durationMs` of a failed trigger run in `script_runs` counted the time spent saving its retry, so it was longer
  than the one in the log line. Triggers, schedules, entrypoints and middlewares now record the time the script took, the
  same number in the row, its `metrics` and the log.
- A trigger run's row in `script_runs` always reported `dbOperations: 0` and a `durationMs` of 0 in its `metrics`. It now
  counts the operations its procedure sent, without the transaction the server wraps around it.
- The confirmation of **Update Matching** in the VS Code extension showed the fields as an escaped string. It shows the
  JSON as typed.
- **Push This File** and **Compare with Server** never appeared in the VS Code extension's menus. They now do on the files
  of a mirror.
- A `MAP` step ignored its `type`, so an `ADD_FIELD` without an `operator` removed the field. A `type` that disagrees with
  the `operator` is now refused.
- A schedule operation on a server with `schedulesEnabled=false` said that scripts were disabled (`403-2`). It answers
  the new `403-9`, and `--dump` leaves the schedules out with a note, as it does for scripts.
- Failures of the `LIST_...` definition operations, `GET_SCHEMA` and `CALL_PROCEDURE`, and any failure nobody expected,
  answered `500-8`, "Error finding the document". They have their own codes, `500-51` to `500-61`.
- A run stopped with `CANCEL_SCRIPT_RUN` was `ERROR` in `script_runs` and `CANCELLED` in the debugger. It is `CANCELLED` in
  both.
- `DEBUG_ATTACH` and `DEBUG_CONFIGURE` took the kind `SERVICE`, which never pauses. It is refused with `400-1`.
- The client libraries offered a `STAGED` trigger run status that the server refuses. It is gone.
- The log called two different ids of a trigger run `runId`. The recorded run's id is now `triggerRunId`, and the
  `TRIGGER` line names the procedure.
- **Run as Query** and **Explain Query** in the VS Code extension ignored a key they didn't know, so a misspelled
  `pipeline` returned the whole collection. They now refuse the file and name the key.
- The VS Code extension showed internal ids in a few places: the prompt for a new static mount said "staticMount", and
  the tooltips in Source Control said "remoteModified" or "localOnly". They now read as plain words.
- A script that read or wrote a property of `null` or `undefined` failed with `(reading a computed property)` whatever
  the property was. The error now names it, as in Node: `Cannot read properties of null (reading 'total')` and `Cannot
  set properties of undefined (setting 'total')`.
- The jar's client against a TLS server without `--tls` printed the raw bytes of the TLS alert, and `--health` gave no
  error at all. Every mode now says to add `--tls` and exits with `3`.
- A key of `mpp.cfg` the server doesn't know, such as a misspelled one, was ignored in silence. A startup warning names
  it.
- A name the server refuses is now called by what it names (trigger, schedule, entrypoint, middleware, static mount or
  shared module), not always `procedure name`, and JSON that ends too early says `Unexpected end of JSON` instead of
  `Empty JSON array`.
- `analyze` no longer suggests creating an index that exists: it says the query didn't use it.
- The live order status recipe could end its stream before sending `delivered`. The page now closes the stream itself,
  and `while` watches the session. The references say what a `while` query is for.
- The clustering and operations guides, and `default.cfg`, said a dead node's collections move after `deadTimeoutMs`.
  They move after `suspectTimeoutMs`. The guide's restore drill also sets `httpPort=0`, without which its scratch server
  couldn't start next to a running one.
- The protocol reference names every `db` method, and says that range operators don't match plain strings, what
  `CONTAINS` does with an array, and that dropping a missing index answers `OK`. The scripting reference says how
  `console` prints objects.
- The protocol reference said `SAVE_SCHEMA` and `DELETE_SCHEMA` need admin or ownership. They need `READ_WRITE` on the
  collection, like the other changes to it, and the reference now says so.
- The quickstart and the Docker commands in the operations and files guides mount `/app/certs`. Without it, recreating the
  container lost the key that seals the projects' secrets. The install steps build the server and the clients from the
  repository, since nothing is published yet and the npm package called `mpp-client` belongs to another project.
- The VS Code extension pulled a schedule without its `args`: it listed schedules without `includeArgs`, so the mirror's
  `schedules/<name>.json` had none, and saving that file pushed the schedule back with its `args` removed. Pull now
  asks for them.
- The VS Code extension's New File could leave the new file only in the mirror: it relied on the file watcher to
  push it, and a watcher that missed the creation, as one on a folder created moments earlier can, never pushed it.
  New File now schedules the push itself.
- The TypeScript client's "could not connect" error ended in an empty reason when a host name such as `localhost`
  resolves to several addresses and every one refuses: Node reports that as an `AggregateError` with no message of
  its own. It now names each address's reason, such as `connect ECONNREFUSED ::1:8989; connect ECONNREFUSED
  127.0.0.1:8989`, which is what the VS Code extension shows when its server is down.
- Every client library's trigger test result now carries the `reason` and `stack` a rejecting trigger sends with
  `TEST_TRIGGER`; they were dropped, so a rejected test said only `REJECT`. The VS Code extension's **Test** lens
  shows them, and offers only the events the trigger watches.
- `HandshakeDeadlineTest` could hang the unit run on macOS. Its listener was bound to every address, so when another
  process held the same port on `127.0.0.1` the test's own connection went to that process and `accept()` never
  returned. The listener is now bound to loopback.
- The VS Code extension said a field "must be a object" when a local file gave a non-object value where an object
  belongs (a middleware's `match`, a service's `options`). It now says "must be an object".
- `scriptHeapCeilingPercent` refused scripts on an idle server. Past the ceiling it trusted G1's old-generation usage
  from the last concurrent cycle, which counts garbage that later young collections free, and it also wanted that
  figure under half the ceiling. A few scrypt logins (16 MiB each) on a 512 MiB heap were then refused as
  `ScriptMemoryError` until the next concurrent cycle. The guard now reads the heap left by the latest collection of
  any kind, from the JVM's collection notifications, and stops a script only when that, plus what the script asks for,
  is above the ceiling. The Docker image's runtime adds the `jdk.management` module for it.
- In a cluster, `db.updateWhere` and `db.deleteWhere` called from a trigger lost the trigger depth when the collection
  belonged to another node, so `triggerMaxDepth` didn't stop the chain and triggers saved without `allowCascade` ran on
  those writes.
- `SAVE_ENTRYPOINT` and `SAVE_MIDDLEWARE` ignored the `ifVersion` of their inline `procedure`, so saving one with `0`
  replaced an unrelated procedure of that name. It is now refused with `409-8`, and a `409-8` about a procedure names
  it and its current version.
- A request field of the wrong type, such as `"failOnUpdate": "yes"` or `"ifVersion": "x"`, could answer `500-8` with no
  `type`. It now answers `400-43` with the request's `type`, as documented.
- In SimpleJS, `export { x as default }` gave its importers `undefined` instead of `x`, which broke every package
  bundled from CommonJS (`dayjs`, `validator`, `mustache`, `bcryptjs`), and `export { default } from` relayed nothing.
- `Uint8Array.fromBase64` and `setFromBase64` with `alphabet: "base64url"` decoded a `-` or `_` in an unpadded last
  chunk as if it were `+` or `/`, so `jose` rejected a valid JWT whose signature ended in one.
- A bare name that the global object inherits from `Object.prototype`, such as `toString`, threw a `ReferenceError`
  instead of resolving to it.
- `Object.getPrototypeOf` answered `null` for a document, a config or a service result a script received from the
  server, though such an object inherits `Object.prototype`'s methods, so `assert.deepStrictEqual` failed against an
  equal object literal.
- The VS Code extension's push did not create the collections a mirror's schemas, indexes, triggers and documents
  belong to, so a mirror pushed into an empty project, such as `examples/auth`, had all of them refused with
  `404-4`/`404-11`. It now creates the missing ones first, as `--push` does.
- The VS Code extension kept a refused push's error marker on a file after it went back to the server's content or
  was deleted, and its Servers tree showed what was there before a push until refreshed by hand.
- A document of a collection that the project doesn't have yet failed every pull, push and status check of the VS Code
  extension with `404-11`. It now counts as new, and a push creates its collection.
- The VS Code extension pushed shared modules last, so the first push of a procedure that imports a new one was refused
  with `400-18`, and so were the triggers that run it. Shared modules now go first, each after the ones it imports.
- One invalid file, such as a schedule with neither `cron` nor `intervalMs`, a trigger without events or a document with
  a value like `#geo(200,0)`, stopped the VS Code extension's whole push without naming the file. That file is now
  refused by name and the rest is pushed.
- The VS Code extension named the file twice when it refused a push of an invalid local file, as in
  `MPP refused collections/articles/indexes.json: collections/articles/indexes.json: a text index cannot be unique`.
- The client libraries (released on their own) read a `LIST_TRIGGERS` entry's collection from a field
  the server didn't send, so every trigger's collection came back empty.
- A write that could not be applied or taken back on a full disk (`500-34`) could leave a document whose primary-key
  row named the blanked copy it replaced, unreadable (`500-8`) and skipped by scans, across restarts. A `pk.idx` heal
  or compaction that applied the logged write first then rewrote the file from the rows it had read before that
  write; it now reads them after.
- SimpleJS passes the December 2026 test262 corpus. `continue` reaches every label of `a: b: for (...)`, not only the
  innermost; assigning the `prototype` of a built-in constructor throws a `TypeError` instead of replacing it for the
  rest of the run; `substr` with a very large length no longer fails; `Object.groupBy` and `Map.groupBy` call their
  callback while iterating and close the iterator when it throws, instead of draining it first; an iterator helper
  completes when its source throws and closes the source at most once; `Array.fromAsync` waits for the iterator's
  `return()`, always rejects with the original error, and no longer closes an iterator whose own `next()` failed;
  a sync iterable read asynchronously is closed when one of its promises rejects;
  `matchAll` refuses a `Symbol.matchAll` that is not callable; a `DataView` over a detached or shrunk buffer answers 0
  for `byteLength` and `byteOffset`; a `u`/`v` match starting inside a surrogate pair starts at its beginning; the `iv`
  flags fold case before a set difference, intersection or `\P{...}`; `\u0130` and `\u0131` no longer match an ASCII
  `i` or `I` under `iu`; `Temporal.Duration` keeps an unbalanced duration at nanosecond precision; `Temporal` refuses a
  time zone name with a part starting with a digit and accepts a `PlainMonthDay` year past 2^31; `Intl.PluralRules`
  takes a `BigInt`; and `Intl.NumberFormat` formats a numeric string beyond the number range as infinity or zero.
- `crypto.hash`, `hmac`, `pbkdf2`, `sign`, `verify` and `encrypt` read the bytes of a `DataView` or an `ArrayBuffer`
  given as data, key, password, salt, additional data or signature. They used the text `[object DataView]` or
  `[object ArrayBuffer]` instead, so `encrypt` sealed that text and lost the data, and an `hmac` key passed that way
  was a constant anyone could guess. Re-create what was computed from such an input.

[Unreleased]: https://github.com/christiancg/mpp/commits/main
