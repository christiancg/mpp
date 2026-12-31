# MPP wire protocol

This is everything a client and the server say to each other: framing, authentication, what requests and replies look
like, how replies are matched to requests and which errors are safe to retry. After that come every operation, the
permission model and every error code.

If you only want to use MPP from an application, take one of the [client libraries](../clients/README.md),
which already implement all of this. This page is for writing or debugging a client, or for talking to the server by
hand. The machine-readable side of it is [`clients/protocol`](../clients/protocol/README.md): the operation, error-code
and custom-type catalogues generated from the server, and the request and response fixtures every official client is
tested against.

- [Transport](#transport)
- [Session lifecycle](#session-lifecycle)
- [Request envelope](#request-envelope)
- [Response envelope](#response-envelope)
- [Matching replies to requests](#matching-replies-to-requests)
- [Values](#values)
- [Retrying](#retrying)
- [Transactions on the wire](#transactions-on-the-wire)
- [Versioning](#versioning)
- [Writing a client: checklist](#writing-a-client-checklist)
- [Naming rules](#naming-rules)
- [Operations](#operations)
- [Schema validation](#schema-validation)
- [HTTP entrypoints](#http-entrypoints)
- [Users and permissions](#users-and-permissions)
- [Permission model](#permission-model)
- [Fault injection](#fault-injection-testing-and-debugging-only)
- [Error codes](#error-codes)

## Transport

A client opens a TCP connection to the server's `port` (default `8989`), plain or TLS when the server runs with
`tlsEnabled=true` (see [TLS / secure connections](operations.md#tls--secure-connections)). A TLS server refuses
plaintext at the handshake.

Both directions carry UTF-8 text, one JSON object per line, each line ended by `\n`. A `\r` right before the `\n` is
stripped, and a lone `\r` is just part of the line. There is no length prefix, no request id and no handshake other
than `AUTHENTICATE`.

### Connection limits

| Limit | Default | Past it |
|---|---|---|
| Line size once authenticated (`maxRequestBytes`) | `64Mb` | `400-22`, then the connection is closed |
| Line size before authenticating | 64 KiB | `400-22`, then the connection is closed |
| JSON tokens per line: one per 4 bytes of the line limit | | `400-43`, the connection stays open |
| Time to authenticate (`authTimeoutMs`) | `10000` | `408-4`, then the connection is closed |
| Unauthenticated connections per address (`maxUnauthenticatedConnectionsPerAddress`) | `16` | `503-14`, then the connection is closed |
| Invalid requests before authenticating (`maxUnauthenticatedInvalidRequests`) | `5` | closed after the last answer |
| Client connections (`maxConnections`, `0` for none) | `100` | `503-1`, then the connection is closed |

- An oversized line is refused as soon as it passes the limit, without waiting for the newline, because the rest of it
  can't be skipped safely.
- The authentication deadline is absolute: traffic and failed attempts don't extend it. With TLS the handshake runs
  under the same deadline, and a TLS connection over `maxConnections` or the per-address limit is closed before its
  handshake, with no frame.
- Real documents, vectors and pipelines average well above 4 bytes per token. Only something like a huge flat
  `[1,1,1,...]` hits the token limit.
- Once authenticated, a connection is never closed for being idle, unless it holds an open transaction (see
  [Transactions](#transactions)).

A client that stops reading never blocks anyone else, but the server won't wait for it forever:

- A response write that moves less than 64 KiB in `clientWriteStallTimeoutMs` (default `30000`) closes the connection,
  which rolls back its open transaction. Reading a large response a few kilobytes at a time counts as stalled.
- When the unread replies pass `clientOutboundQueueMaxBytes` (default `16Mb`), the backlog is dropped, the connection's
  listens end, a `CLOSE_CONNECTION` frame with `413-1` is queued and the connection is closed. A single response bigger
  than the cap still goes out when nothing is waiting behind it.
- Across all connections, unsent responses are capped by `maxUnsentResponseBytes` (default a quarter of the heap). A
  read whose response is 64 KiB or more and would pass it is answered `503-17` instead, which is safe to retry.

When the server closes a connection on its own it sends one `CLOSE_CONNECTION` frame with the reason first:

```jsonl
{"type":"CLOSE_CONNECTION","status":"ERROR","message":"The request exceeds the maximum allowed size","errorCode":"400-22"}
{"type":"CLOSE_CONNECTION","status":"ERROR","message":"The connection did not authenticate in time","errorCode":"408-4"}
```

## Session lifecycle

1. Connect. The connection counts against `maxConnections`, and against the per-address limit until it authenticates.
2. Send [`AUTHENTICATE`](#authenticate) within `authTimeoutMs`. Before that only `AUTHENTICATE`, `CLOSE_CONNECTION` and
   [`SERVER_INFO`](#server_info) are answered, and anything else gets `401-1`.
3. Send requests, one per line. You can send several before reading the replies.
4. Send [`CLOSE_CONNECTION`](#close_connection), which is answered with
   `{"type":"CLOSE_CONNECTION","status":"OK","message":"Bye!","errorCode":null}` before the socket closes, or just close
   the socket.

Everything a session holds ends with its connection: the authenticated user, the open transaction (rolled back) and
every `LISTEN` registration. None of it can be handed to another connection.

## Request envelope

A request is one JSON object with a `type` naming the operation (the full list is in
[`operations.json`](../clients/protocol/operations.json)). Operations on a project carry `project`, operations on
a collection carry `project` and `collection`, and each operation adds its own fields.

```json
{"type":"FIND_BY_ID","project":"shop","collection":"orders","_id":"o-1"}
```

- Fields the operation doesn't know are ignored.
- A request may nest objects and arrays at most 128 levels deep.
- A line that is not a JSON object, names no known `type`, nests too deep or has too many tokens is answered `400-43`
  (with `"type": null` when the `type` couldn't be read) and the connection stays open.

## Response envelope

Every reply is one JSON object with `type` (the operation it answers), `status`, `message` and `errorCode`, plus the
operation's own fields:

```json
{"_id":"o-1","inserted":true,"type":"SAVE","status":"OK","message":"Document saved successfully","errorCode":null}
{"type":"FIND_BY_ID","status":"NOT_FOUND","message":"Document not found","errorCode":"404-2"}
```

| `status` | Meaning |
|---|---|
| `OK` | Done; `errorCode` is `null` |
| `ERROR` | Refused or failed |
| `NOT_FOUND` | What it names doesn't exist |
| `UNAUTHENTICATED` | The connection isn't authenticated, or its user no longer exists |
| `FORBIDDEN` | The user lacks the permission it needs |

- `errorCode` is `null` on success and `NNN-N` otherwise: an HTTP-style range and a sequential number, like `401-1`.
  4xx are client errors, 5xx server errors, and 503 means the server can't serve it right now. Branch on `errorCode`,
  never on `message`, which may carry details and may change. Every code is in [Error codes](#error-codes).
- Every field is written, `null` ones included, so a missing field never means `null`. The examples on this page often
  leave the `null` ones out.
- Fields come in no fixed order.
- Three empty results are errors on the wire: `FIND_BY_ID` answers `404-2` for a missing id, `AGGREGATE` answers `404-3`
  when nothing matches and `LIST_USERS` answers `404-5` when no user matches. A client turns exactly those three into an
  empty result. Any other `NOT_FOUND` is a real error.

## Matching replies to requests

The server answers the requests of one connection in the order it received them, one reply each. So a client keeps a
first-in, first-out list of the requests it's waiting on and hands each reply to the oldest. Three kinds of frame are not
replies and have to be taken out before looking at that list:

- `LISTEN` pushes: a frame with `type` `LISTEN` that carries `"isUpdate": true` (new results) or `"errorCode": "410-1"`
  (the server ended the listen). It belongs to the registration named by its `listenId`, and it can arrive between any
  two replies, even before or after the reply to the request that caused it. The reply to `LISTEN` itself has
  `"isUpdate": false`, and a refused `LISTEN` has no `listenId`, so both are ordinary replies.
- Debug events: a frame with `type` `DEBUG_ATTACH` that carries `"isEvent": true`, or `"errorCode": "410-2"` (the
  server ended the session). It belongs to the session named by its `sessionId`. The reply to `DEBUG_ATTACH` itself has
  neither, so it is an ordinary reply. See [Debug events](#debug-events).
- An unrequested `CLOSE_CONNECTION`: when the server closes a connection on its own (`400-22`, `408-4`, `503-1`,
  `503-14`, `413-1`) it writes one such frame and closes the socket. Every request still waiting has failed, and
  whether it ran is unknown. The server also closes right after an ordinary reply, with no extra frame, after an
  `AUTHENTICATE` answered `401-4` and after the last allowed invalid request before authenticating.

Two more rules keep the list aligned:

- A reply line that isn't JSON fails only the oldest waiting request. The server doesn't send one, but a client should
  survive it and keep the connection.
- A request that times out on the client must close its connection. The server will still answer it, and that late
  reply would otherwise go to the next request.

## Values

Documents and request fields are plain JSON, with these rules:

- Numbers are IEEE-754 doubles. An integer above 2^53 loses precision, so send it as a string. A number outside the
  double range (`1e400`) is refused with `400-43`. Store money as integer cents, not as a fraction: `0.1 + 0.2` is not
  `0.3` in a double (see [Money](recipes.md#money)).
- `_id` is a string of 1-64 letters, digits, `_` and `-`, and it is compared exactly (case-sensitive) everywhere. Every
  other string comparison is case-insensitive. A `SAVE` without one gets a UUID, returned in the reply's `_id`.
- Custom values travel as strings matching `^#[a-zA-Z0-9]{3,20}\(.*\)$` (the `detectionRegex` in
  [`custom-types.json`](../clients/protocol/custom-types.json)):

  | Text | Value |
  |---|---|
  | `#datetime(2024-01-01T10:00)` | An ISO-8601 local date-time, seconds and fractions optional, with no zone or offset |
  | `#time(09:30)` | An ISO-8601 local time |
  | `#geo(40.71,-74.0)` | A point: latitude -90 to 90, longitude -180 to 180 |
  | `#vector(0.12,0.44,0.91)` | A dense vector of numbers |

  The server parses such a string wherever a document or an operand holds one and writes it back in the same form.
  Equal values compare equal whatever their spelling (`#geo(1,2)` equals `#geo(1.0,2.0)`). That also means a plain
  string matching the pattern can't be stored as text, so a client should refuse one instead of letting it change
  meaning. A zoned date-time has to be converted to local time by the client.

## Retrying

A client may resend a request on its own only when the error code is marked retryable: *yes* in the `Retryable`
column of [Error codes](#error-codes), `"retryable": true` in
[`error-codes.json`](../clients/protocol/error-codes.json). Each of those means nothing was applied. Back off between
attempts, most of them clear in milliseconds to seconds.

Never retry these automatically:

- `503-3`: the write committed, only its replication fell short of a quorum. Sending it again writes it again, which is
  harmless for a `SAVE` of a whole document with an `_id` or a `DELETE`, but not for a `SAVE` without one, a `SAVE` whose
  `set` computes from the document (an increment counts twice) or a read-modify-write script.
- `503-7` and `503-8`: the outcome is unknown. Only an idempotent request may be resent, and that's the caller's call.
- `500-33`, `500-34` and `409-10`: the write or transaction was logged or decided, and the server finishes it.
- Anything inside a transaction (see [Transactions on the wire](#transactions-on-the-wire)).

After a lost connection, resend only requests that change nothing: `FIND_BY_ID`, `AGGREGATE`, the `LIST_*` and `GET_*`
operations and `SERVER_INFO`. Any write may have landed before the connection dropped. A resent `SAVE` or `BULK_SAVE`
with `failOnUpdate` whose first attempt landed answers `409-18`, so after a dropped connection that code can mean your
own write. The same goes for a `BULK_SAVE` that failed with a `500` after storing part of its batch.

## Transactions on the wire

A transaction lives on the connection that sent `START_TRANSACTION`. Every request of it, and the commit or rollback,
must go on that connection, and nothing else may go on it meanwhile. A connection pool hands that connection to the
transaction for its whole life. The rest of the rules are under [Transactions](#transactions); two matter most for a
client:

- A `COMMIT_TRANSACTION` answered `500-33` or `409-10` was decided, and the server finishes applying it. A
  `ROLLBACK_TRANSACTION` then answers `500-33` instead of undoing it. In a cluster, sending `COMMIT_TRANSACTION` again on
  the same connection finishes it (see [clustering.md](clustering.md)). Never send its writes again.
- A `COMMIT_TRANSACTION` whose reply never came has an unknown outcome. Close that connection without a rollback and
  read the data to find out.

## Versioning

`SERVER_INFO` tells any authenticated user the server's `protocolVersion`, which goes up with every change to the wire
after the first release: a request or reply field, an operation, an error code. It is `1` today. What may change between releases is in
[compatibility.md](compatibility.md).

## Writing a client: checklist

- One JSON object per line, UTF-8, `\n`-terminated, at most `maxRequestBytes` bytes (64 KiB before authenticating).
- Authenticate first, within `authTimeoutMs`. Authentication belongs to the connection.
- Match replies first-in, first-out, after taking out `LISTEN` pushes (`isUpdate: true` or `410-1`), debug events
  (`DEBUG_ATTACH` with `isEvent: true` or `410-2`) and unrequested `CLOSE_CONNECTION` frames.
- Close a connection whose request timed out. Fail only the oldest request on a non-JSON reply line.
- Branch on `errorCode`, never on `message`. Read `404-2`, `404-3` and `404-5` as empty results.
- Retry only the retryable codes, never inside a transaction, and after a lost connection only reads.
- Pin a transaction to one connection, and keep `LISTEN` registrations and debug sessions off pooled connections,
  since both end with their connection.
- Write custom values in their `#type(...)` form and refuse plain strings that match it.
- Test against [`clients/protocol`](../clients/protocol/README.md): produce every request fixture from your public API
  and decode every response fixture.

## Naming rules

- Project and collection names: 3-64 letters, digits, `_` and `-`. `admin` and `admin_pages` are reserved project
  names and `script_runs` a reserved collection name, in any case (`Admin` is refused too).
- `_id`: 1-64 letters, digits, `_` and `-`.
- Indexed field names: 1-64 characters from `A-Z a-z 0-9 _ . -`, where a dot addresses a nested field
  (`address.city`). Other fields can't be indexed but can still be queried, with a scan.
- Names must differ by more than case, because they end up as file names and some filesystems ignore case.
  `CREATE_PROJECT`, `CREATE_COLLECTION`, `CREATE_INDEX`, `SAVE_PROCEDURE` and `SAVE_SCHEDULE` answer `409-11` when a
  sibling differs from the new name only by case, on every filesystem.

## Operations

### `LIST_PROJECTS`
```json
{"type":"LIST_PROJECTS"}
```
An admin sees every project. Anyone else sees the ones they own or hold any grant on (project, one of its
collections, or a script level other than `NONE`).

### `CREATE_PROJECT`
```json
{"type":"CREATE_PROJECT","project":"my_project"}
{"type":"CREATE_PROJECT","project":"my_project","quotas":{"services":4,"dataBytes":1073741824}}
```
The creator becomes its first owner. Refused with `400-41` once the server holds `maxProjects` projects. `quotas` is
optional and takes the same names and rules as [`SET_PROJECT_QUOTAS`](#set_project_quotas); a quota it leaves out
follows the server default.

### `SET_PROJECT_QUOTAS`
```json
{"type":"SET_PROJECT_QUOTAS","project":"my_project","quotas":{"services":8,"dataBytes":null}}
```
```json
{"type":"SET_PROJECT_QUOTAS","status":"OK","message":"Project quotas set successfully","errorCode":null,
  "project":"my_project","quotas":{"collections":{"limit":1000,"unlimited":false,"overridden":false},
  "services":{"limit":8,"unlimited":false,"overridden":true},"dataBytes":{"limit":0,"unlimited":true,"overridden":false}}}
```
Changes the quotas a project overrides; the ones not named keep their value, and `null` puts one back to the server
default. The reply lists every quota with its effective `limit`. Needs admin or ownership of the project. An owner may
set a quota anywhere from the lowest value its configuration key accepts up to the server default; only an admin goes
above it (`403-8`). A stored value stays as it is when the default changes later. Lowering a quota below what the
project already uses deletes nothing: only new creations, writes and starts are refused until usage is under it.

| Quota | Default | Counts | Refused with |
|---|---|---|---|
| `collections` | `maxCollectionsPerProject` | collections | `400-40` |
| `procedures` | `maxProceduresPerProject` | procedures | `400-34` |
| `schedules` | `maxSchedulesPerProject` | schedules | `400-17` |
| `entrypoints` | `maxEntrypointsPerProject` | entrypoints | `400-47` |
| `middlewares` | `maxMiddlewaresPerProject` | middlewares | `400-50` |
| `staticMounts` | `maxStaticMountsPerProject` | static mounts | `400-54` |
| `resources` | `maxResourcesPerProject` | resources | `400-59` |
| `concurrentScripts` | `maxConcurrentScriptsPerProject` | scripts running at once on a node | `503-6` |
| `liveStreams` | `maxLiveStreamsPerProject` | live streams open on a node | HTTP `503` with `Retry-After` |
| `dataBytes` | `dataMaxBytesPerProject` | bytes of stored documents | `413-4` |
| `fileBytes` | `filesMaxBytesPerProject` | bytes of project files | `413-3` |
| `fileEntries` | `maxFileEntriesPerProject` | project files and directories | `413-3` |
| `services` | `maxServicesPerProject` | service instances running on a node | `503-25` |
| `serviceMemoryBytes` | `serviceMaxMemoryBytesPerProject` | memory reserved by running service instances on a node | `503-25` |
| `serviceInstructionsPerSecond` | `serviceMaxInstructionsPerSecondPerProject` | service instructions per second, over 10 seconds | throttled, never refused |

A value is a whole number of at least 0. Where the default key reads `0` as unlimited (`concurrentScripts`,
`liveStreams`, `dataBytes`, `fileBytes`), so does the quota; the others take the same minimum as their key. An unknown
name, a fraction, a negative or a value the key refuses answers `400-63`. Definition counts are checked across the
cluster; the runtime quotas (scripts, live streams, services) hold per node. `dataBytes` is soft: a write is refused
once the stored total has reached the quota, so the write that crosses it is still accepted, and deletes are always
accepted.

### `DROP_PROJECT`
```json
{"type":"DROP_PROJECT","project":"my_project"}
```
Needs admin or ownership. Drops everything stored with the project, procedures and schedules included.

### `LIST_COLLECTIONS`
```json
{"type":"LIST_COLLECTIONS","project":"my_project"}
```

### `CREATE_COLLECTION`
```json
{"type":"CREATE_COLLECTION","project":"my_project","collection":"my_coll"}
```
Refused with `400-40` once the project holds `maxCollectionsPerProject` collections. Creating one that already exists
is always allowed.

### `DROP_COLLECTION`
```json
{"type":"DROP_COLLECTION","project":"my_project","collection":"my_coll"}
```
Drops its documents, indexes, schema and triggers.

### `SAVE` (insert or update)
Saves one document. With an `_id` that exists it replaces that document, with one that doesn't it creates it, and
without an `_id` it creates one under a UUID. The reply carries the `_id` and `inserted`.
```json
{"type":"SAVE","project":"my_project","collection":"my_coll","document":{"name":"Alice"}}
{"type":"SAVE","project":"my_project","collection":"my_coll","document":{"_id":"user-1","name":"Alice"}}
```
The `_id` may also go beside `document`. When both are given, the one inside `document` wins.

With `"failOnUpdate": true` the save only inserts: if a document with that `_id` exists it is refused with `409-18`
and nothing is written.
```json
{"type":"SAVE","project":"my_project","collection":"my_coll","failOnUpdate":true,"document":{"_id":"user-1","name":"Alice"}}
{"type":"SAVE","status":"ERROR","message":"A document with this _id already exists","errorCode":"409-18"}
```
- A refused insert runs no trigger and notifies no `LISTEN`. A schema violation is still reported first,
  as `400-7`.
- Inside a transaction its own view decides: an id it saved is refused, an id it deleted can be inserted again. The
  refusal leaves the transaction usable.
- It can't be combined with a `condition` (`400-1`).
- The clients call it `insert`, and scripts `db.insert`. [`BULK_SAVE`](#bulk_save) takes it for a whole batch.

With a `condition` instead of an `_id`, `SAVE` updates every matching document. The condition is a filter operator,
the same one an `AGGREGATE` `FILTER` step takes. `document` is merged into each match: its top-level fields are added
or replaced and the rest of the document is kept. A nested object replaces the stored one whole, a `null` stores
`null`, and nothing is removed.
```json
{"type":"SAVE","project":"my_project","collection":"my_coll",
 "condition":{"conjunctionType":"AND","operators":[
   {"fieldOperatorType":"EQUALS","field":"status","value":"pending"},
   {"fieldOperatorType":"SMALLER_THAN","field":"createdAt","value":1700000000000}]},
 "document":{"status":"expired","expiredBy":"sweeper"}}
```
```json
{"type":"SAVE","status":"OK","message":"Updated 12 document(s)","updatedCount":12}
```
- It never inserts. A `condition` together with an `_id`, or with an empty `document`, is refused with `400-1`. Matching
  nothing is `OK` with `updatedCount` 0.
- It's all or nothing. Every merged document is checked against the schema (`400-7`) and `maxDocumentBytes` before
  anything is written, and readers never see half of it. More than `updateMaxMatches` matches (default `100000`) is
  refused with `400-45`.
- `UPDATED` before triggers run on every merged document first, and one rejection refuses the whole request
  (`400-21`). After triggers fire per document or once per request, depending on their `mode`.
- The condition has the same limits as a filter: `400-27`, `408-6` and `503-20`. A `script` operator in it runs while
  the collection's write lock is held, and needs the [script grant](#permission-model) (`403-1`).
- Inside a transaction the condition sees the transaction's own writes, and every match counts against
  `transactionMaxOperations` and `transactionMaxBytes` (`400-26`).

With `set` and `unset` instead of a `document`, `SAVE` changes single fields, nested ones included, of the document with
that `_id` or of every match of a `condition`. Reading and writing happen as one step, so concurrent increments never
lose one. This takes one from stock if any is left:
```json
{"type":"SAVE","project":"my_project","collection":"products",
 "condition":{"conjunctionType":"AND","operators":[
   {"fieldOperatorType":"EQUALS","field":"_id","value":"p-1"},
   {"fieldOperatorType":"GREATER_THAN","field":"stock","value":0}]},
 "set":[
   {"field":"stock","operator":{"type":"SUBTRACT","operands":["stock",1]}},
   {"field":"previousStock","fromField":"stock"},
   {"field":"shipping.state","value":"reserved"}],
 "unset":["draft","shipping.hold"]}
```
```json
{"type":"SAVE","status":"OK","message":"Updated 1 document(s)","updatedCount":1}
```
Each `set` entry has a `field`, a path with dots, and exactly one of:

| Member | The field gets |
|---|---|
| `value` | This value as it is. `null` stores `null`, and a string is never read as a field name |
| `fromField` | A copy of another field of the same document |
| `operator` | The result of a [`MAP` operator](#map-operators) over the same document |

- Every entry reads the document as it was before the update, so their order doesn't matter and two fields can be
  swapped.
- `unset` lists the paths to remove. A path the document doesn't have is ignored. Array elements can't be addressed, in
  `set` or in `unset`.
- A `set` path creates the objects it is missing, also in place of a `null`. Under any other value, such as a number or
  an array, it is refused (`400-60`).
- In `SUM`, `SUBTRACT`, `MULTIPLY`, `DIVIDE`, `POW`, `ROOT` and `ABS` a missing field counts as 0, so the first increment
  creates the field. `MIN`, `MAX` and `AVG` skip missing fields and are refused if none is left. A field with anything
  but a number, `null` included, is refused, and so is a result that isn't finite. `MAP` ignores those values instead.
- `fromField` of a missing field is refused. A `SCRIPT` that returns `undefined` leaves its field as it was.
- One document that can't take the change refuses the whole request with `400-60`. The message names the document and
  the field:
  `The update can't be applied to a matching document: p-1, can't set stock: stock is not a number`.
- An `_id` that doesn't exist is `404-2`; `set` and `unset` never insert. A `condition` matching nothing is `OK` with
  `updatedCount` 0.
- `400-1` refuses both or neither of `_id` and `condition`, `document` or `failOnUpdate` beside them, nothing to change,
  any path that is or goes through the top-level `_id`, and two paths where one contains the other, such as `a` and
  `a.b`. Entries and their operands together count against `maxFilterOperands` (`400-27`).
- The schema, `maxDocumentBytes`, unique indexes, triggers and transactions see the finished document, exactly as with
  a `document` and a `condition`.
- Don't resend an increment whose outcome you don't know (`503-3`, `503-7`, `503-8` or a lost connection): it may
  count twice. If it has to be retried, save an operation id in the same document and put "not this id yet" in the
  condition.
- The clients and scripts call these two forms `update` and `updateById`.

### `BULK_SAVE`
Saves several documents (at least one) with the same rules as `SAVE`. The same `_id` twice in one request is `400-3`,
and a schema violation refuses the whole batch.
```json
{"type":"BULK_SAVE","project":"my_project","collection":"my_coll","documents":[{"name":"Alice"},{"_id":"user-2","name":"Bob"}]}
```
The reply carries the ids of the new documents in `insertedIds` and of the replaced ones in `updatedIds`.

With `"failOnUpdate": true` the batch only inserts: if any of its `_id`s exists the whole batch is refused with `409-18`
and nothing is written. The message names the existing ids in request order, at most 10 of them, and then how many more
there are.
```json
{"type":"BULK_SAVE","project":"my_project","collection":"my_coll","failOnUpdate":true,"documents":[{"_id":"user-2","name":"Bob"},{"_id":"user-3","name":"Eve"}]}
{"type":"BULK_SAVE","status":"ERROR","message":"A document with this _id already exists: user-2","errorCode":"409-18"}
```
- The other rules are those of a single `SAVE` with the flag: no trigger or `LISTEN` sees a refused batch, a
  schema violation is reported first, and inside a transaction its own view decides and the transaction stays usable.
- The clients call it `bulkInsert`, and scripts `db.bulkInsert`.

### Saving only if it doesn't exist
Every operation that saves something has a way to refuse instead of replacing:

| What | How | Refused with |
|---|---|---|
| One document | `SAVE` with `failOnUpdate` | `409-18` |
| Several documents | `BULK_SAVE` with `failOnUpdate` | `409-18` |
| A procedure, trigger, schedule, entrypoint, middleware, static mount, resource or shared module | `ifVersion: 0` | `409-8` |
| The inline procedure of an entrypoint or middleware | `procedure.ifVersion: 0` | `409-8` |
| A file | `WRITE_FILE` with `ifVersion: "0"` | `409-23` |
| A user or a project | `CREATE_USER` and `CREATE_PROJECT` always refuse | `409-1`, `409-2` |
| A collection | none: `CREATE_COLLECTION` answers `OK` and leaves an existing one as it is | |
| A schema | none: `SAVE_SCHEMA` always replaces | |

### `FIND_BY_ID`
```json
{"type":"FIND_BY_ID","project":"my_project","collection":"my_coll","_id":"user-1"}
```
Answers `404-2` when there is no such document. Like `AGGREGATE`, it accepts `"dirtyRead": true` to skip the collection
lock (see [Concurrency & locking](../README.md#concurrency--locking)).

### `DELETE`
Takes either an `_id` or a `condition`. Both, or neither, is `400-1`.
```json
{"type":"DELETE","project":"my_project","collection":"my_coll","_id":"user-1"}
```
With `_id` it deletes that document and answers `404-2` when there is none.

With `condition` it deletes every matching document. The condition is the same filter operator an
[`AGGREGATE`](#aggregate) `FILTER` step takes, with the same indexes and limits (`400-27`, `408-6`, `503-20`).
```json
{"type":"DELETE","project":"my_project","collection":"my_coll",
 "condition":{"conjunctionType":"AND","operators":[
   {"fieldOperatorType":"EQUALS","field":"status","value":"archived"},
   {"fieldOperatorType":"SMALLER_THAN","field":"updatedAt","value":1700000000000}]}}
```
```json
{"type":"DELETE","status":"OK","message":"Deleted 42 document(s)","deletedCount":42}
```
- It's all or nothing, and readers never see half of it. More than `deleteMaxMatches` matches (default `100000`) is
  refused with `400-44` before anything is deleted. Matching nothing is `OK` with `deletedCount` 0.
- `DELETED` before triggers run on every match first, and one rejection refuses the whole request (`400-21`). After
  triggers fire per document or once per request.
- A `script` operator in the condition runs while the collection's write lock is held, so other writers wait for it.
- Inside a transaction the condition sees the transaction's own writes, and every match counts against
  `transactionMaxOperations` and `transactionMaxBytes` (`400-26`).

### `AGGREGATE`
Every query except a lookup by id is a pipeline of steps. An empty `pipeline` returns every document. Optional
top-level fields are `"dirtyRead": true` (see [Concurrency & locking](../README.md#concurrency--locking)) and
`"analyze": true` (see [Explain and analyze](#explain-and-analyze)).

```json
{
  "type": "AGGREGATE",
  "project": "my_project",
  "collection": "my_coll",
  "pipeline": [
    {"type":"FILTER","operator":{"fieldOperatorType":"EQUALS","field":"status","value":"active"}},
    {"type":"SORT","field":"name","ascending":true},
    {"type":"LIMIT","limit":10}
  ]
}
```

| Step | Fields | Notes |
|---|---|---|
| `FILTER` | `operator` | A field, conjunction, custom or script operator |
| `MAP` | `operators` (not empty) | See [`MAP` operators](#map-operators) |
| `GROUP_BY` | `field` | Emits `{"<field>": key, "group": [...]}`, nested when the field is dotted |
| `JOIN` | `joinCollection`, `localField`, `remoteField`, `resultField` | Needs `READ` on `joinCollection` too |
| `COUNT` | | Returns `{"count": N}` |
| `DISTINCT` | `field` (optional) | Without it, deduplicates whole documents |
| `LIMIT` | `limit` (> 0) | |
| `SKIP` | `skip` (>= 0) | |
| `SORT` | `field`, `ascending` | |
| `REDUCE` | `script` | Folds the stream into one document; optional `initialValue` (default `null`) and `resultField` (default `value`) |

A dotted field name works the same way whether a step reads it or writes it, so a later step finds what an earlier one
wrote. When a step writes a nested path through a value that isn't an object, the output gets an object there (the
stored document is never touched).

Limits:

| Limit | Default | Error |
|---|---|---|
| Run time (`aggregateTimeoutMs`, `0` for none) | `300000` | `408-6` |
| Operands of one `IN`/`NOT_IN` list, `within` polygon or conjunction, operator nodes of one `FILTER`, operators and operands of one `MAP` (`maxFilterOperands`) | `10000` | `400-27` |
| Bytes one pipeline builds or holds: `MAP` strings and script values, `JOIN` arrays, rows held by `GROUP_BY`, an unbounded `SORT`, `JOIN` and `DISTINCT`, and the result rows (`aggregateMaxResultBytes`) | `auto`, a quarter of the heap | `400-36` |
| The same bytes across every running pipeline (`aggregateTotalMaxBytes`) | `auto`, a quarter of the heap | `503-20`, retryable |
| One `JOIN` row's joined array (`maxDocumentBytes`) | | `400-28` |

A `MAP` `field` may nest at most 128 levels. `LISTEN` re-runs and reads inside a transaction have the same limits.

Result order: a pipeline whose last order-determining step is a `SORT` is fully ordered. Otherwise the order is
unspecified, so a `LIMIT` or `SKIP` without a `SORT` returns an unspecified subset, like SQL's `LIMIT` without
`ORDER BY`. `REDUCE` folds in a fixed order so its value doesn't change between runs: as the first step it folds by page
and then `_id`, after other steps by `_id`, and rows without an `_id` (from `GROUP_BY` or `DISTINCT`) follow in a fixed
order of their content. Put a `SORT` before it to choose the order. A `GROUP_BY` group and a `JOIN`'s joined array list
their documents by `_id`.

Indexes: a `FILTER` at the start of the pipeline uses every index it can. `GROUP_BY`, `SORT` and `DISTINCT` use one
only as the first step, and then only for scalar values, so a document whose field holds an object or array doesn't
show up in their index-backed results. A `JOIN` uses the index of the remote field wherever it sits. Object and array fields have hash indexes that only serve `EQUALS`, `NOT_EQUALS`,
`IN` and `NOT_IN` on the whole value.

Field operator types: `EQUALS`, `NOT_EQUALS`, `GREATER_THAN`, `GREATER_THAN_EQUALS`, `SMALLER_THAN`,
`SMALLER_THAN_EQUALS`, `IN`, `NOT_IN`, `CONTAINS`, `REGEX`, `TEXT`. Every one needs a `value`; a null operand is written
`"value": null`, and a missing `value` is `400-1`. `REGEX` and `TEXT` are described under
[Pattern and word search](#pattern-and-word-search).

Conjunction operator types: `AND`, `OR`, `NOR`, `XOR`, `NAND`, with their operands in `operators`.

How values compare:

- Strings compare case-insensitively, except `_id`, which compares exactly, `CONTAINS` on a string, which is a
  case-sensitive substring test, and `REGEX`, which is case-sensitive unless its `i` flag is set.
- `GREATER_THAN`, `GREATER_THAN_EQUALS`, `SMALLER_THAN` and `SMALLER_THAN_EQUALS` order numbers and custom values
  only. Against a plain string, `_id` included, they match nothing and give no error, so store a date as `#datetime` or
  a number to select a range of it.
- `CONTAINS` on an array takes a scalar: an object or array operand matches nothing. It reads every document, since an
  index on the field holds no array elements.
- Custom values compare by meaning (`#datetime(2024-01-01T10:00)` equals `#datetime(2024-01-01T10:00:00)`), numbers by
  value, and objects and arrays as whole values, element by element. Inside an object or array a string compares
  exactly, and so does a string element for `CONTAINS` on an array.
- `null` only takes part in equality. `EQUALS null` matches documents whose field is `null`, `NOT_EQUALS null` those
  whose field isn't. Against a non-null operand a `null` field matches only `NOT_EQUALS`. In an `IN`/`NOT_IN` list,
  `null` is a value like any other. A document without the field is excluded by every operator.
- `SORT` uses the same comparison. Custom types sort by their own order (chronologically for `#datetime` and `#time`,
  by geohash for `#geo`, by SimHash signature for `#vector`). Equal values tie and break on `_id`. Mixed types rank
  boolean, number, string, custom.

### Pattern and word search

`REGEX` and `TEXT` search any string field, indexed or not.

```json
{"type":"FILTER","operator":{"fieldOperatorType":"REGEX","field":"email","value":"^ann\\.","flags":"i"}}
{"type":"FILTER","operator":{"fieldOperatorType":"TEXT","field":"title","value":"red sho","match":"ALL","prefix":true}}
```

- `REGEX`: `value` is a JavaScript (ECMA-262) regular expression, the same syntax as scripts and a schema's `pattern`,
  with Unicode mode (`u`) always on. Whatever the client language, the pattern is read as JavaScript: escaping a
  character that has no special meaning, like `\_`, is a syntax error, and possessive quantifiers, atomic groups and
  inline options like `(?i)` don't exist. `flags` is optional, any of `i`, `m` and `s` once each. The test is
  `RegExp.prototype.test`: unanchored unless the pattern anchors itself.
- `TEXT`: `value` is a list of words. A word is a run of letters and digits, compared without case and without
  diacritics, so `cafe` finds `Café`. There is no stemming and no stop-word list. `match` is `ALL` (the default: every
  word appears), `ANY` (at least one does) or `PHRASE` (all of them, consecutive and in order). With `prefix: true`
  each query word matches any word that starts with it, which suits autocomplete.
- A plain string is tested, and an array matches when any of its plain-string elements does; a `PHRASE` never spans two
  elements. Numbers, booleans, `null`, objects, custom values and a missing field never match. `REGEX` on `_id` is
  case-sensitive unless `i` is set, like any other field.
- A pattern that doesn't compile, a flag outside `i`, `m`, `s` or given twice, a pattern longer than
  `filterMaxPatternLength`, or a `TEXT` query without words is `400-61`. A `value` that isn't a string is `400-1`, and
  an unknown `match` or a `prefix` that isn't a boolean is `400-43`.
- A `REGEX` that takes more than `filterRegexStepBudget` steps on one value, or recurses deeper than the stack allows,
  fails the request with `400-62`, which stops a backtracking pattern like `^(.*)(.*)(.*)y` on a long value. A scan
  with a `LIMIT` can stop before it reaches such a value, while the index tests every distinct value, so with a `LIMIT`
  the indexed query can answer `400-62` where the scan answered rows.

With an index on the field, both operators are answered from the index: each distinct indexed value is tested once,
and no document is read. A `REGEX` that starts with `^` and a literal, without the `m` flag or a `|`, only walks the
part of the index that starts with that literal, with or without `i`. When the field also holds arrays, objects or
values of another type, the index declines and the documents are scanned. `analyze` shows which one ran.

**Text indexes.** A field index holds whole values, so a `TEXT` over it still tests every distinct value. A text
index holds the words instead, and answers `TEXT` from the documents that hold each query word:
```json
{"type":"CREATE_INDEX","project":"my_project","collection":"my_coll","field":"title","text":true}
```
- It takes one field, never compound and never `unique` (`400-1`). It indexes the same words `TEXT` reads: those of a
  plain string and of each plain-string element of an array.
- `ALL` intersects the words' documents and `ANY` joins them; `prefix` adds every word that starts with the query word.
  `ALL` and `PHRASE` re-test the candidates against the document, since `ALL` never joins two array elements and a
  phrase needs its words in order, so only `ANY` answers a `COUNT` without reading documents.
- It is separate from the field index on the same field, which `EQUALS`, ranges, `SORT`, `GROUP_BY` and the other
  operators keep using; a field may have both. `REGEX` never uses it.
- `DROP_INDEX` reaches it with `"text": true`. `REINDEX` of a field rebuilds every index on it, the text index
  included, and lists the field once per rebuilt index in `rebuiltFields`. The stats list it under `textIndexes`, by
  field name. `analyze` names it `title~text` in `indexesUsed`, to tell it from the field index; the `REINDEX` answer
  and the errors name the field.
- When `cacheMaxBytes` has no room for it, an exact word is still answered from its files, and a prefix query scans.

### `MAP` operators

Each entry of a `MAP` step's `operators` has a `field`, an optional `operator` and an optional `condition` (a filter
operator). With an `operator` the step sets the field to its result, without one it removes the field, and with a
`condition` it only does so on the documents that match. An optional `type` says which of the two an entry is:
`ADD_FIELD` needs an `operator` and `REMOVE_FIELD` takes none, and an entry whose `type` disagrees is refused.

```json
{"type":"MAP","operators":[
  {"field":"total","operator":{"type":"MULTIPLY","operands":["price","qty"]}},
  {"field":"label","operator":{"type":"CONCAT","operands":["name","- / ","status"]}},
  {"field":"secret"}]}
```

| `type` | Takes | Result |
|---|---|---|
| `SUM`, `SUBTRACT`, `MULTIPLY`, `DIVIDE`, `POW`, `ROOT`, `AVG`, `MAX`, `MIN` | `operands` | Arithmetic over field paths and numbers |
| `ABS`, `SIZE` | `operand` | Absolute value, or the size of an array |
| `CONCAT` | `operands` | One string; see below |
| `CAST` | `field`, `toType`, and `customTypeName` for `CUSTOM` | The field converted; see below |
| `SCRIPT` | `script` | See [Script operators](#script-operators-simplejs-in-the-pipeline) |

`CONCAT`: a top-level string operand is a field path unless it starts with `-`, which marks a literal. A string inside
an array operand is always a literal. A `null`, or a field the document doesn't have, adds the text `null`. The result
may be at most `maxDocumentBytes` characters, and the strings and script values one `MAP` step adds to one document may
total at most `maxDocumentBytes` bytes. Past either the pipeline stops with `400-28`.

`CAST` sets the field to `null` whenever it can't produce a value of the target type:

- `NUMBER` accepts only JSON number syntax. Anything else, surrounding whitespace, `Infinity`, `NaN` or an overflowing
  exponent gives `null`.
- `BOOLEAN` accepts `true` and `false` in any case. A number casts to `value != 0`.
- `STRING` writes a number the way documents are written, and a custom value as its data.
- `CUSTOM` gives `null` when the string isn't a valid value of the named type.

### Script operators (SimpleJS in the pipeline)

A pipeline can run JavaScript in three places. All three need `scriptsEnabled` and a script grant on the project
(admin, owner or `scriptPermissions` of at least `RUN`). A `READ` grant isn't enough. They are refused inside a
`LISTEN` (`400-19`).

- A filter operator, `(doc) => boolean`, recognised by a `script` key. It can go anywhere a field operator can.
  ```json
  {"type":"FILTER","operator":{"script":"export default (doc) => doc.price * doc.qty > 100;"}}
  ```
- A `MAP` operator, `(doc) => value`. An `undefined` result leaves the field unset.
  ```json
  {"type":"MAP","operators":[
    {"field":"total","operator":{"type":"SCRIPT","script":"export default (doc) => doc.price * doc.qty;"}}]}
  ```
- A `REDUCE` step, `(accumulator, doc) => accumulator`, which collapses the stream to one document. Later steps work on
  that document.
  ```json
  {"type":"REDUCE","resultField":"total","initialValue":0,
   "script":"export default (acc, doc) => acc + doc.price * doc.qty;"}
  ```

The function is the module's `export default`, or else its top-level `return`. Async and generator functions are
refused. A script operator is a pure function: it has no `db` module, no `fetch`, no procedure imports and no
`importText`.

Its limits apply to the whole query, not to each document: `scriptOperatorInstructionBudget` (`400-11`) and
`scriptOperatorTimeoutMs` (`408-1`). `scriptOperatorMaxSourceBytes` caps one operator's source (`400-10`), and a
script that throws gives `400-9`. A script filter never uses an index, so put it after an indexed `FILTER`. Inside a
conjunction the other operands still use their indexes and the script only sees what they let through.

### Custom operators (type-specific)

A filter operator can also be a custom operator, recognised by `customOperatorName`. It can go anywhere a field
operator can, including inside a conjunction.

The geo type (`#geo(lat,lng)`) has two:

- `distance` compares the great-circle distance in metres between the field and the point in `value` against
  `distance`, with a `comparator` (`SMALLER_THAN`, `SMALLER_THAN_EQUALS`, `GREATER_THAN`, `GREATER_THAN_EQUALS` or
  `EQUALS`).
  ```json
  {"type":"FILTER","operator":{"customOperatorName":"distance","field":"location",
    "value":"#geo(40.71,-74.0)","comparator":"SMALLER_THAN","distance":1000}}
  ```
- `within` matches points inside the polygon formed by at least three points in `polygon`.
  ```json
  {"type":"FILTER","operator":{"customOperatorName":"within","field":"location",
    "polygon":["#geo(40.0,-74.2)","#geo(40.9,-74.2)","#geo(40.9,-73.7)","#geo(40.0,-73.7)"]}}
  ```

An index on a geo field serves `within` and `distance` with a `SMALLER_THAN*` comparator, and every candidate is checked
exactly against the document. `distance` with `GREATER_THAN*` scans.

The vector type (`#vector(...)`) has one ranking operator:

- `nearest` returns the `k` documents whose vector is most similar to `value` by cosine similarity, most similar first.
  ```json
  {"type":"FILTER","operator":{"customOperatorName":"nearest","field":"embedding",
    "value":"#vector(0.12,0.44,0.91)","k":10,"exact":false}}
  ```

With an index on the field, `nearest` is approximate: it looks at the vectors with a similar SimHash signature and can
miss a true neighbour. `"exact": true` scans the collection and always returns the real top `k`. A `COUNT` after
`nearest` returns `min(k, matches)`.

### Explain and analyze

Send `"analyze": true` on an `AGGREGATE` to get an `analyzeResult` next to the `results`. It needs no extra permission
and only applies to `AGGREGATE`. In analyze mode an empty result is `OK` with the analysis, not `404-3`.

```json
{
  "type": "AGGREGATE",
  "status": "OK",
  "results": [ "..." ],
  "analyzeResult": {
    "startedAt": 1750000000000,
    "endedAt": 1750000000012,
    "durationMs": 12,
    "indexUsed": true,
    "indexesUsed": ["status"],
    "documentsScanned": 42,
    "locksAcquired": ["my_project|my_coll", "my_project|my_coll|status"],
    "suggestions": []
  }
}
```

| Field | Meaning |
|---|---|
| `startedAt`, `endedAt`, `durationMs` | When the pipeline ran, in epoch milliseconds, after parsing and authorization |
| `indexUsed`, `indexesUsed` | Whether an index was used, and on which fields |
| `documentsScanned` | Documents read while running the pipeline |
| `locksAcquired` | Collection locks (`project\|collection`) and field-index locks (`project\|collection\|field`); no collection lock for a dirty read |
| `suggestions` | Advice: create an index when none was used and the field has none, or move a `FILTER` to the front |
| `scriptInvocations`, `scriptMs` | Calls to script operators and the time they took, `0` for a pipeline without any |

### `CREATE_INDEX`
```json
{"type":"CREATE_INDEX","project":"my_project","collection":"my_coll","field":"email"}
{"type":"CREATE_INDEX","project":"my_project","collection":"my_coll","fields":["email","status","age"]}
```
`field` and `fields` can be combined. Every field that isn't indexed yet is built in one pass over the
collection, and fields already indexed are skipped (the message says which). If every field is already indexed it
answers `OK` without rebuilding anything.

One invalid, blank or reserved name, or an empty `fields`, refuses the whole request with `400-1`, as does a name
that differs from another only by case (`409-11`) or going past `maxIndexesPerCollection` (`400-42`). A missing
collection is `404-11` (`503-10` on a cluster node it hasn't reached yet).

**Compound indexes.** Up to 4 field names joined with commas (128 characters in all) make one index over those fields
together, and that joined name is the index's name everywhere: in `DROP_INDEX`, `REINDEX` and the stats.
```json
{"type":"CREATE_INDEX","project":"my_project","collection":"my_coll","field":"tenantId,email"}
```
A `FILTER` uses it when an `AND` compares every one of its fields with `EQUALS` to a value that isn't null, in any
order. Anything else (a range, a sort, only some of the fields) needs single-field indexes. A document where one of the
fields is null or missing isn't in it.

**Unique indexes.** `"unique": true` refuses a second document with the same value. It takes one index name per
request, single or compound.
```json
{"type":"CREATE_INDEX","project":"my_project","collection":"my_coll","field":"tenantId,email","unique":true}
{"type":"SAVE","status":"ERROR","errorCode":"409-26","message":"Another document already has this value in a unique index: tenantId,email (document u2 has the same value as u1)"}
```
- Values are compared the way `EQUALS` does: text ignores case, and an array or object is compared whole.
- Null and missing are never duplicates. In a compound index, one null or missing field leaves the document out of the
  check.
- `SAVE`, `BULK_SAVE` and the writes of scripts and transactions answer `409-26` and write nothing. A `BULK_SAVE` is
  judged by what it leaves behind, so two documents can swap values in one request. In a transaction the write that
  collides is refused, and the transaction stays open.
- If the collection already holds duplicates, `CREATE_INDEX` answers `409-26` naming two of them, and nothing changes.
- On a field that has a plain index, `"unique": true` checks the documents and makes that index unique. Without
  `unique`, an index that is already unique stays so. To make it plain again, drop it and create it.

In a cluster, see [what it doesn't promise](clustering.md#what-the-cluster-guarantees).

### `DROP_INDEX`
```json
{"type":"DROP_INDEX","project":"my_project","collection":"my_coll","field":"email"}
{"type":"DROP_INDEX","project":"my_project","collection":"my_coll","field":"title","text":true}
```
With `"text": true` it drops the field's [text index](#pattern-and-word-search) and leaves its field index. Dropping an
index that doesn't exist answers `OK`.

### `REINDEX`
Rebuilds field indexes from the documents, for when an index went stale. Without `fields` it rebuilds every index
of the collection. Needs `READ_WRITE`.
```json
{"type":"REINDEX","project":"my_project","collection":"my_coll","fields":["email"]}
{"type":"REINDEX","status":"OK","message":"Rebuilt 1 index(es)","rebuiltFields":["email"]}
```
A named field has every index on it rebuilt, its text index included, and appears in `rebuiltFields` once per rebuilt
index. A named field without an index is `404-6`. Admin projects can't be reindexed. In a cluster every node rebuilds, and
the answer is `503-3` when a majority didn't confirm (the rebuild stands where it ran).

`"primaryKey": true` also rebuilds the primary-key index from the page files, then the page rows. It's the repair
for a primary-key index that can't be read (every request on the collection fails until then) or disagrees with the
pages.
```json
{"type":"REINDEX","project":"my_project","collection":"my_coll","primaryKey":true}
{"type":"REINDEX","status":"OK","message":"Rebuilt the primary-key index (2 entries)","rebuiltFields":[],"primaryKeyEntryCount":2,"unversionedEntryCount":0}
```
- Each entry keeps the write version the old index had for it. An id the old index didn't know, or every id when it
  couldn't be read, gets version `0` and is counted in `unversionedEntryCount`. In a cluster any other node's copy wins over
  those.
- Field indexes aren't rebuilt unless `fields` names them. The changed ids are fixed in the background and indexed
  reads stay correct meanwhile. When the old index couldn't be read, every field index is rebuilt and listed in
  `rebuiltFields`.
- It refuses with `409-15`, and changes nothing, when a page holds something that isn't a document, the same `_id` twice
  or a torn last document, or when an unfinished page rewrite is still on disk (a restart recovers that one).

### `SAVE_SCHEMA`
Sets the collection's JSON Schema (draft 2020-12), replacing any previous one. Every later `SAVE` and `BULK_SAVE`
document must comply (see [Schema validation](#schema-validation)). Needs `READ_WRITE` on the collection.
```json
{
  "type": "SAVE_SCHEMA",
  "project": "my_project",
  "collection": "my_coll",
  "schema": {
    "type": "object",
    "required": ["name", "age"],
    "properties": {
      "name": {"type": "string", "minLength": 1},
      "age": {"type": "integer", "minimum": 0},
      "location": {"customType": "geo"}
    },
    "additionalProperties": false
  }
}
```
```json
{"type":"SAVE_SCHEMA","status":"OK","message":"Collection schema saved successfully","warnings":[]}
```
`warnings` lists keywords that were ignored. Nothing is stored when it's refused:

- `400-8`: not a valid 2020-12 schema, or uses a keyword that isn't supported.
- `400-24`: more than 100,000 schema nodes once its `$ref`s are followed.
- `400-39`: more than `maxPatternsPerSchema` regular expressions (default `256`).
- `400-31`: a regular expression longer than `schemaMaxPatternLength` (default `4096`).

### `DELETE_SCHEMA`
Removes the collection's schema. Answers `OK` whether or not there was one. Needs `READ_WRITE` on the collection.
```json
{"type":"DELETE_SCHEMA","project":"my_project","collection":"my_coll"}
```

### `GET_SCHEMA`
Returns the schema as it was saved. Needs `READ`.
```json
{"type":"GET_SCHEMA","project":"my_project","collection":"my_coll"}
{"type":"GET_SCHEMA","status":"OK","message":"Ok","schema":{"type":"object","required":["_id"]}}
```
Answers `404-12` when there is no schema, `404-11` when the collection doesn't exist, and `503-11` when the stored
schema can't be read.

### `LISTEN`
Subscribes to the results of a query. The server runs it once and answers with the results, a `listenId` and a
`resultHash`. Whenever the collections it reads change, the query runs again in the background, and if the hash changed
the new results are pushed on the same connection. The client libraries call a `LISTEN` a live query: their `listen`
returns a `Subscription` to it.

It takes the same `pipeline` as `AGGREGATE` and needs `READ` on every collection it reads.

```json
{
  "type": "LISTEN",
  "project": "my_project",
  "collection": "my_coll",
  "pipeline": [
    {"type": "FILTER", "operator": {"fieldOperatorType": "EQUALS", "field": "status", "value": "active"}}
  ]
}
```
The reply has `"isUpdate": false`, and every push `"isUpdate": true`:
```json
{"type":"LISTEN","status":"OK","message":"Listening for changes","listenId":"550e8400-e29b-41d4-a716-446655440000",
 "results":["..."],"resultHash":"a3f5...d91e","isUpdate":false}
{"type":"LISTEN","status":"OK","message":"Query results updated","listenId":"550e8400-e29b-41d4-a716-446655440000",
 "results":["..."],"resultHash":"b7c2...f308","isUpdate":true}
```
When the server ends a listen on its own, because a collection it reads or its project was dropped or the user can no
longer read it, it pushes one last frame and nothing after it:
```json
{"type":"LISTEN","status":"NOT_FOUND","errorCode":"410-1","message":"The listen ended: a collection it reads was dropped",
 "listenId":"550e8400-e29b-41d4-a716-446655440000"}
```
`STOP_LISTEN` or closing the connection ends a listen without that frame.

The re-runs use dirty reads, have their own timeout (`listenRerunTimeoutMs`, default `10000`; a re-run past it pushes
nothing) and are shared between identical registrations of the same user.

| Limit | Default | Error |
|---|---|---|
| Registrations per connection (`maxListensPerConnection`) | `64` | `400-25` |
| Registrations on the server (`maxListens`) | `10000` | `400-25` |
| Registrations per user, across connections (`maxListensPerUser`, `0` for none) | `256` | `400-38` |
| Size of one `LISTEN` line (`listenMaxRequestBytes`) | `1Mb` | `400-37` |
| Size of every kept `LISTEN` request together (`listenMaxRetainedBytes`) | `64Mb` | `503-15` |

### `STOP_LISTEN`
```json
{"type":"STOP_LISTEN","listenId":"550e8400-e29b-41d4-a716-446655440000"}
```
Answers `404-7` when the listen isn't registered.

### Transactions

A connection can have one transaction open at a time. While it's open, its `SAVE`, `BULK_SAVE` and `DELETE` are
buffered instead of applied, and its own `FIND_BY_ID` and `AGGREGATE` see them. Other connections don't. The first
buffered write to a collection locks that collection until the commit or rollback, so no other connection can read or
write it meanwhile (see [Concurrency & locking](../README.md#concurrency--locking)).

- Only `SAVE`, `BULK_SAVE`, `DELETE`, `FIND_BY_ID`, `AGGREGATE`, `COMMIT_TRANSACTION`, `ROLLBACK_TRANSACTION`,
  `SERVER_INFO` and `CLOSE_CONNECTION` are accepted. Anything else is `409-6`.
- If a write can't lock its collection within `transactionLockTimeoutMs`, it answers `409-5` and the transaction is
  aborted: its writes are discarded and its locks released. Every later request but `ROLLBACK_TRANSACTION` answers
  `409-9`, so a retried write never runs outside the transaction the client thinks it's in.
- Closing the connection rolls the transaction back.
- `COMMIT_TRANSACTION` checks the user's grants again. If one was revoked meanwhile, the commit is refused with `403-1`
  and the whole transaction is rolled back.

Idle and old transactions: if no complete request arrives within `transactionIdleTimeoutMs` (default `30000`), the
server rolls the transaction back and keeps the connection open. The next request, whatever it is, is answered `409-16`
once and not run; only `CLOSE_CONNECTION` and `SERVER_INFO` are answered normally. A transaction older than
`transactionMaxAgeMs` (default `600000`, `0` for none) is rolled back the same way however busy it is, and the next
request gets `408-5`. A long-running request is never cut short, and a transaction that is already aborted or whose
commit is half applied (`500-33`) is never rolled back this way.

```json
{"type":"SAVE","status":"ERROR","message":"The transaction was rolled back after being idle too long","errorCode":"409-16"}
```

Size: one transaction may buffer at most `transactionMaxOperations` operations (default `100000`, one per document of a
`BULK_SAVE` or per match of a conditional `SAVE` or `DELETE`) and `transactionMaxBytes` of documents (default `256Mb`).
The write that would pass either is refused with `400-26`, buffers nothing, and the transaction stays usable. All open
transactions together may buffer at most `transactionTotalMaxBytes` (default `auto`, a quarter of the heap); past it a
write gets `503-21`, which is safe to retry.

#### `START_TRANSACTION`
```json
{"type":"START_TRANSACTION"}
{"type":"START_TRANSACTION","status":"OK","message":"Transaction started","transactionId":"<uuid>"}
```
Answers `409-3` when a transaction is already open on the connection.

#### `COMMIT_TRANSACTION`
Applies the buffered writes in order and releases the locks.
```json
{"type":"COMMIT_TRANSACTION"}
```

#### `ROLLBACK_TRANSACTION`
Discards the buffered writes and releases the locks.
```json
{"type":"ROLLBACK_TRANSACTION"}
```
`COMMIT_TRANSACTION` and `ROLLBACK_TRANSACTION` answer `409-4` when no transaction is open.

#### `LIST_TRANSACTIONS` (admin only)
Lists the distributed transactions left in doubt across the cluster: prepared but never resolved because their
coordinator was lost. It asks every live node and merges the answers. On a standalone server it shows the local view.
```json
{"type":"LIST_TRANSACTIONS"}
```
```json
{"type":"LIST_TRANSACTIONS","status":"OK","transactions":[
  {"transactionId":"<uuid>","coordinator":"10.0.0.11:9990","coordinatorReachable":false,
   "participants":["10.0.0.12:9990","10.0.0.13:9990"],"ageMs":42000,
   "perNodeStatus":{"10.0.0.12:9990":"PREPARED","10.0.0.13:9990":"PREPARED"}}]}
```

The answer is `500-24` when a node that was asked could not read its transactions, so an empty list means there are none.
A node that can't be reached is left out of `perNodeStatus`, and a transaction only it holds is listed once it is back.

#### `RESOLVE_TRANSACTION` (admin only)
Forces the outcome of an in-doubt transaction on every node. `decision` is `COMMIT` or `ABORT`. Only use it once you know
the right outcome (see [docs/clustering.md](clustering.md)).
```json
{"type":"RESOLVE_TRANSACTION","transactionId":"<uuid>","decision":"COMMIT"}
{"type":"RESOLVE_TRANSACTION","status":"OK","message":"Transaction committed"}
```
A missing `transactionId` or another `decision` is `400-1`. A forced commit is delivered to a participant that is down,
the coordinator included, once it is back. The answer is `500-24` when the outcome could not be recorded or applied on
the node asked, or when that node holds no part of the transaction and could not learn its participants because another
node failed to read its transactions. Without a majority of the cluster a commit can answer `500-24` after it was
recorded: it stands and recovery finishes it, so never follow it with an `ABORT`. Sending the same `COMMIT` again is safe.

### `RUN_SCRIPT`
Runs a JavaScript program inside one project, the request's `project`. The engine and everything a script can
use are described in [docs/simplejs.md](simplejs.md). Needs admin, ownership or `scriptPermissions` of at least `RUN`
on the project, and answers `403-2` when the server runs with `scriptsEnabled=false`.

```json
{
  "type": "RUN_SCRIPT",
  "project": "myproject",
  "script": "import db from \"db\";\nimport args from \"args\";\nconst u = db.findById(db.name, \"users\", args.userId);\nconsole.log(`found ${u._id}`);\nreturn { name: u.name };",
  "args": { "userId": "u1" }
}
```
```json
{
  "type": "RUN_SCRIPT",
  "status": "OK",
  "message": "Script executed successfully",
  "result": {"name": "Alice"},
  "logs": ["found u1"],
  "logsTruncated": false,
  "runId": "3f6c1e2a-8b47-4d90-9a11-5c2e7d0b4f83",
  "metrics": {
    "instructions": 4211, "instructionBudget": 10000000,
    "peakMemoryBytes": 18240, "memoryBudgetBytes": 67108864,
    "dbOperations": 3, "durationMs": 12
  }
}
```

- `script` is required. `args` is any object, read with `import args from "args"`. `db.name` is the project the
  script runs in.
- `result` is the top-level `return`, else `export default`, else an object of the named exports, else `null`. A
  returned promise is awaited, and one that never settles fails the run with `400-20`. When the script registers
  tests with the `test` module, they run after its body and `result` is the test report instead (see
  [Testing in docs/simplejs.md](simplejs.md#assert-and-test)); `args.testNamePatterns` selects tests by name.
- `logs` keeps the newest `scriptMaxLogLines` lines of `console` output, each cut to `scriptMaxLogLineChars`, and
  `logsTruncated` says whether anything was dropped. `metrics` shows the usage next to each budget. On a failure,
  `stack` lists the frames the error came from, innermost first. All of them come back on every outcome, failures
  included.
- `runId` identifies the run, so a slow one can be found with [`LIST_SCRIPT_RUNS`](#list_script_runs-admin-only) and
  stopped with [`CANCEL_SCRIPT_RUN`](#cancel_script_run-admin-only).
- Every operation the script sends is authorized again against the caller's own permissions, and the schema still
  applies to its writes. A script can't leave its project.
- The `db` module can `findById`, `aggregate`, `cursor`, `save`, `insert`, `bulkSave`, `bulkInsert`, `update`,
  `updateById`, `updateWhere`, `delete`, `deleteWhere`, `listCollections`, `listProjects` and run a `transaction` (see
  [the `db` module](simplejs.md#the-db-module)). Nothing else is reachable: no DDL, no user management. A failed
  operation throws a catchable `Error`.
- A script can import any procedure of its project with `import ... from "procedures/<name>"`.
- `fetch` reaches public hosts only, unless the operator lists others in `scriptFetchAllowlist`.
- Finished runs are recorded in the project's `script_runs` collection, which you can query with `AGGREGATE` (see
  [docs/simplejs.md](simplejs.md) for what is recorded).
- In a cluster the script may run on another node, chosen by load, and its operations are routed to each collection's
  owner.

Errors:

| Code | Why |
|---|---|
| `403-2` | Scripting is disabled |
| `403-1` | The caller may not run scripts here |
| `404-4` | Unknown project |
| `400-10` | Source over `scriptMaxSourceBytes` |
| `400-9` | The script threw or didn't parse; `message` is `"<ErrorName>: <message>"` |
| `400-11` | Instruction or depth budget exceeded |
| `400-12` | Over `scriptMaxMemoryBytes` |
| `400-15` | Result over `scriptMaxResultBytes` |
| `400-30` | An array-like past `scriptMaxArrayLength` |
| `400-20` | The returned promise never settled |
| `408-1` | Over `scriptTimeoutMs` |
| `408-2` | Cancelled |
| `503-6` | A concurrency limit refused it; the message says which (`node`, `user` or `project`). Nothing ran |
| `503-7` | It was placed on another node that never reported back. It isn't run again here, because it may have run there |
| `409-6` | Sent with a transaction open |

### `SAVE_PROCEDURE`
Stores a named script in a project so it can be called by name. Needs admin, ownership or `scriptPermissions` of
`MANAGE`. The source is parsed when it's saved, so a broken procedure is refused here and not on somebody's first call.
Saving an existing name replaces it and raises its `version`.

```json
{
  "type": "SAVE_PROCEDURE",
  "project": "myproject",
  "name": "recalcTotals",
  "source": "import db from \"db\";\nimport args from \"args\";\nconst o = db.findById(db.name, \"orders\", args.id);\nreturn o.qty * o.price;",
  "description": "optional",
  "enabled": true,
  "ifVersion": 3
}
```
```json
{"type":"SAVE_PROCEDURE","status":"OK","message":"Procedure saved successfully","version":4}
```

- `enabled` defaults to `true`. A disabled procedure can't be called (`404-8`).
- `ifVersion` is optional optimistic locking: when it doesn't match the stored version the save is refused with
  `409-8`. `0` means the procedure must not exist yet.
- A procedure that exports instead of returning is a library other scripts can import. Imports must resolve when the
  procedure is saved (`400-18`), so install libraries first. A caller without `MANAGE` can run imported code but can't
  read its source.
- A `shared/<name>` import must name an enabled [shared module](#shared-modules) shared with this project (`400-18`
  otherwise).
- While a trigger, schedule, entrypoint, middleware or service of another user runs the procedure, directly
  or through imports, only that user, an owner or an admin can change it (`403-4`). Otherwise that user's trigger would
  run code they never saw.

Errors: `403-2` scripting disabled, `403-1` not allowed, `403-4` bound by another user's trigger, schedule,
entrypoint, middleware or service, `404-4` unknown project, `400-1` an invalid name (same rules as a collection) or an empty
source, `400-10` source too big, `400-13` doesn't parse (the message has the line and column), `400-18` an import that
doesn't resolve, `400-34` more than `maxProceduresPerProject`, `409-8` version conflict.

### `DELETE_PROCEDURE`
```json
{"type":"DELETE_PROCEDURE","project":"myproject","name":"recalcTotals"}
```
Answers `OK` whether or not the procedure existed. Refused with `400-14` while a trigger uses it, `400-16` while a
schedule does, `400-46` while an entrypoint does and `400-49` while a middleware does (the message names it), and with
`403-4` under the same rule as `SAVE_PROCEDURE`.

### `LIST_PROCEDURES`
```json
{"type":"LIST_PROCEDURES","project":"myproject","includeSource":false}
```
```json
{
  "type": "LIST_PROCEDURES",
  "status": "OK",
  "procedures": [
    {"name":"recalcTotals","sourceHash":"9f2...","version":4,"enabled":true,
     "createdAt":1756100000000,"updatedAt":1756100500000,"updatedBy":"alice"}
  ]
}
```
Needs `READ` on the project. `sourceHash` only shows for callers who could read the source (`MANAGE`, owner or admin).
`"includeSource": true` adds the `source` and needs the same, or it answers `403-6`.

### `CALL_PROCEDURE`
Runs a procedure. Same permission as [`RUN_SCRIPT`](#run_script), same sandbox, same reply and the same errors,
plus `404-8` when the procedure doesn't exist or is disabled.
```json
{"type":"CALL_PROCEDURE","project":"myproject","name":"recalcTotals","args":{"id":"o1"}}
{"type":"CALL_PROCEDURE","status":"OK","message":"Procedure executed successfully","result":42,"logs":[],"logsTruncated":false,"runId":"3f6c1e2a-8b47-4d90-9a11-5c2e7d0b4f83"}
```
The procedure runs with the caller's permissions, so calling one never grants more than the caller already has.

### Shared modules

A shared module is a SimpleJS module an admin saves once for the whole server and shares with a list of projects, or
with every project. A script of a project it is shared with imports it as `shared/<name>`, the way it imports a
[procedure library](simplejs.md#imports-between-procedures). See [Shared modules](simplejs.md#shared-modules) for what
the code may do.

### `SAVE_SHARED_MODULE` (admin only)
Stores a shared module, or replaces it and raises its `version`. The source is parsed when it is saved. A module gives
either `projects`, which must name existing projects, or `"allProjects": true`, never both.

```json
{
  "type": "SAVE_SHARED_MODULE",
  "name": "postgres",
  "source": "import net from \"net\";\nexport function connect(options) { return net.connect(options); }",
  "description": "Postgres wire driver",
  "projects": ["shop", "billing"],
  "enabled": true,
  "ifVersion": 0
}
```
```json
{"type":"SAVE_SHARED_MODULE","status":"OK","message":"Shared module saved successfully","version":1}
```

- `enabled` defaults to `true`. A disabled module can't be imported.
- `ifVersion` works as in [`SAVE_PROCEDURE`](#save_procedure): a mismatch is `409-8`, and `0` means the module must
  not exist yet.
- A shared module imports only built-in modules and other shared modules. Each `shared/` import must exist, be
  enabled and be shared with at least every project the saved module is (`400-18`). Importing a procedure, importing
  by a computed name or importing the `script` module is `400-56`.
- Dropping a project removes it from every module's `projects`. A module left with none stays stored, for admins to
  list, and no script can import it.
- Deleting a module, or narrowing its `projects`, is never refused: a script that still imports it fails when it runs
  with `Cannot find module 'shared/<name>'`.

Errors: `403-2` scripting disabled, `403-1` not an admin, `400-1` an invalid name or project name or an empty source,
`400-10` source too big, `400-13` doesn't parse, `400-18` a `shared/` import that doesn't resolve, `400-56` both or
neither of `projects` and `allProjects`, or a refused import, `400-57` more than `maxSharedModules`, `404-4` a listed
project doesn't exist, `409-8` version conflict, `409-11` the name collides on disk with another module's.

### `DELETE_SHARED_MODULE` (admin only)
```json
{"type":"DELETE_SHARED_MODULE","name":"postgres"}
```
Answers `OK` whether or not the module existed.

### `LIST_SHARED_MODULES`
```json
{"type":"LIST_SHARED_MODULES","project":"shop","includeSource":false}
```
```json
{
  "type": "LIST_SHARED_MODULES",
  "status": "OK",
  "message": "Ok",
  "sharedModules": [
    {"name":"postgres","description":"Postgres wire driver","allProjects":false,"projects":["shop"],
     "sourceHash":"9f2...","version":1,"enabled":true,"createdAt":1765100000000,"updatedAt":1765100000000,
     "updatedBy":"admin"}
  ]
}
```
Any authenticated user can list. Both fields are optional:

- With `project`, the answer holds the modules that project can import. The caller must see the project (`403-1`
  otherwise, `404-4` when it doesn't exist).
- Without it, an admin gets every module, and anyone else the modules shared with a project they can see plus the
  ones shared with every project.
- For a non-admin, `projects` names only the projects they can see.
- `sourceHash` shows to callers who could read the source: admins, and users with script `MANAGE` (or ownership) on
  a project the module is shared with. `"includeSource": true` adds `source`. An admin can always ask for it; anyone
  else needs a `project` they hold `MANAGE` on, or the answer is `403-6`.

### Project resources

A resource is a named, versioned object of a project that its scripts reach through the `resources` module. Its
`kind` decides what it holds and how it is stored:

- `CONFIG`: any JSON value.
- `SECRET`: a string or any JSON value, sealed with AES-256-GCM under the node's resource key (`resourceKeyPath`) before
  it is stored. Its value is never returned over the wire, to anyone.
- `SERVICE`: a long-running module, one instance per node, whose exported functions the project's scripts call.

What a script gets from each kind, how a service starts, runs and stops, and how secrets are masked in logs are in
[Project resources](simplejs.md#project-resources).

### `SAVE_RESOURCE`
Stores a resource, or replaces it and raises its `version`.

```json
{"type":"SAVE_RESOURCE","project":"shop","name":"featureFlags","kind":"CONFIG","value":{"beta":true},
 "description":"Flags read by the checkout"}
{"type":"SAVE_RESOURCE","project":"shop","name":"stripeKey","kind":"SECRET","value":"sk_live_..."}
{
  "type": "SAVE_RESOURCE",
  "project": "shop",
  "name": "pgPool",
  "kind": "SERVICE",
  "source": "import { connect } from \"shared/postgres\";\nexport async function query(sql, params) { ... }",
  "options": {"idleTimeoutMs": 300000, "callTimeoutMs": 5000, "maxPendingCalls": 256},
  "description": "Postgres pool",
  "enabled": true,
  "ifVersion": 3
}
```
```json
{"type":"SAVE_RESOURCE","status":"OK","message":"Resource saved successfully","version":4}
```

| Field | Kinds | Meaning |
|---|---|---|
| `name` | all | 3-64 letters, digits, `_` and `-`, compared exactly; unique in the project after case folding (`409-11`) |
| `kind` | all | `CONFIG`, `SECRET` or `SERVICE`. A resource never changes kind: saving another kind under an existing name is `400-58`, so delete it first |
| `value` | `CONFIG`, `SECRET` | Any JSON value, at most `resourceMaxValueBytes` once serialized. A config needs one. A secret needs one when it is created and may leave it out (or send `null`) on an update, which keeps the sealed value. Scripts read a secret as a string: a value saved as another JSON type is read as its JSON text |
| `source` | `SERVICE` | The module, parsed when it is saved like a procedure's. Its exported functions but `start` and `stop` are what scripts may call |
| `options` | `SERVICE` | `idleTimeoutMs`, `callTimeoutMs` (at most `serviceMaxCallTimeoutMs`) and `maxPendingCalls` (at most `serviceMaxPendingCalls`), whole numbers of at least `1`. A missing one takes `serviceIdleTimeoutMs`, `serviceCallTimeoutMs` or `serviceMaxPendingCalls` |
| `description` | all | Free text. A save replaces it, so leaving it out clears it |
| `enabled` | all | Defaults to `true`. A disabled resource is missing to scripts, and a disabled service's instances stop |
| `ifVersion` | all | Works as in [`SAVE_PROCEDURE`](#save_procedure): a mismatch is `409-8`, and `0` means the resource must not exist yet |

- Saving or deleting needs script `MANAGE` on the project (owners and admins have it).
- A secret is sealed on the node that receives the save, before anything is written or forwarded, so the stored file,
  the request a cluster node forwards to the admin coordinator, the replicated record and the backups of the data
  directory hold only ciphertext.
- Saving a service makes you its definer, and it runs as you, like a schedule. Only you, a project owner or an admin may
  replace or delete it (`403-5`). If the definer is deleted or loses script `RUN`, the service is disabled with a
  `disabledReason` until someone saves it again. Configs and secrets have no definer: anyone with `MANAGE` may replace
  them.
- Replacing or disabling a service retires its instance on every node as the change reaches it; the next call starts
  one running the new definition.

Errors: `403-1` not allowed, `403-2` saving a service with scripting disabled, `403-5` someone else's service,
`404-4` unknown project, `400-1` an invalid name or project name, `400-58` an invalid definition (an unknown or missing
kind, a kind change, a missing or too large value, a `value` on a service, `source` or `options` on a config or secret,
an unknown or out-of-range option), `400-59` more than `maxResourcesPerProject`, `400-10` source too big, `400-13` a
service that doesn't parse (the message has the line and column), `400-18` an import that doesn't resolve, `409-8`
version conflict, `409-11` the name differs from another resource's only by case, `500-48` the resource could not be
written, or the node has no resource key loaded to seal a secret with.

### `DELETE_RESOURCE`
```json
{"type":"DELETE_RESOURCE","project":"shop","name":"pgPool"}
```
```json
{"type":"DELETE_RESOURCE","status":"OK","message":"Resource deleted successfully"}
```
Needs script `MANAGE`. Unlike the other deletes it answers `404-16` when there is no such resource. Scripts that read
the resource afterwards get `resources: no resource 'pgPool'`. Deleting a service retires its instance on every node:
calls already running get `serviceStopTimeoutMs` to finish, then `stop()` runs.

Errors: `403-1` not allowed, `403-5` someone else's service, `404-4` unknown project, `404-16` no such resource,
`400-1` an invalid name, `500-49` the resource could not be deleted.

### `LIST_RESOURCES`
```json
{"type":"LIST_RESOURCES","project":"shop","names":["featureFlags","stripeKey","pgPool"],"includeValues":true}
```
```json
{
  "type": "LIST_RESOURCES",
  "status": "OK",
  "message": "Ok",
  "resources": [
    {"name":"featureFlags","kind":"CONFIG","description":"Flags read by the checkout","enabled":true,"version":2,
     "createdAt":1765100000000,"updatedAt":1765100400000,"updatedBy":"alice","disabledReason":null,
     "value":{"beta":true}},
    {"name":"stripeKey","kind":"SECRET","description":null,"enabled":true,"version":1,"createdAt":1765100000000,
     "updatedAt":1765100000000,"updatedBy":"alice","disabledReason":null,"hasValue":true},
    {"name":"pgPool","kind":"SERVICE","description":"Postgres pool","enabled":true,"version":4,
     "createdAt":1765100000000,"updatedAt":1765100500000,"updatedBy":"alice","disabledReason":null,
     "options":{"idleTimeoutMs":300000,"callTimeoutMs":5000,"maxPendingCalls":256},"exports":["query"],
     "definer":"alice","source":"import { connect } from \"shared/postgres\";\n...",
     "instance":{"state":"RUNNING","startedAt":1765100600000,"pendingCallCount":0,"lastError":null}}
  ]
}
```
Needs `READ` on the project. Both fields are optional: `names` narrows the answer to those resources, and
`"includeValues": true` adds a config's `value` and a service's `source`. `includeValues` needs script `MANAGE`
(`403-6`).

Every resource has `name`, `kind`, `description`, `enabled`, `version`, `createdAt`, `updatedAt`, `updatedBy` and
`disabledReason`, which says why a service was disabled. Then, by kind:

- `CONFIG`: `value`, only with `includeValues`.
- `SECRET`: `hasValue`, always `true` once saved. Its value is never listed, admins and `includeValues` included.
- `SERVICE`: `options` as saved, `exports` (the functions scripts may call), `definer`, `source` only with
  `includeValues`, and `instance`, the instance on the node that answered: `state` (`STOPPED`, `STARTING`, `RUNNING`,
  `STOPPING` or `FAILED`), `startedAt`, `pendingCallCount` (calls waiting or running) and `lastError`, the error that failed
  it, with its secrets masked. A service that was never called on that node, or whose instance was retired, is
  `STOPPED`.

Errors: `403-1` not allowed, `403-6` `includeValues` without script `MANAGE`, `404-4` unknown project, `400-1` an
invalid name in `names`.

### `LIST_SCRIPT_RUNS` (admin only)
Lists every script running anywhere in the cluster right now: `RUN_SCRIPT`, `CALL_PROCEDURE`, after and before triggers,
schedules, entrypoints and middlewares. A node that doesn't answer is left out (and logged) instead of failing the
listing.
```json
{"type":"LIST_SCRIPT_RUNS"}
```
```json
{"type":"LIST_SCRIPT_RUNS","status":"OK","message":"Ok","runs":[
  {"runId":"3f6c1e2a-8b47-4d90-9a11-5c2e7d0b4f83","nodeId":"n1","kind":"CALL_PROCEDURE",
   "project":"shop","name":"reprice","username":"alice","ageMs":18244}]}
```
`kind` is `RUN_SCRIPT`, `CALL_PROCEDURE`, `TRIGGER`, `BEFORE_TRIGGER`, `SCHEDULE`, `ENTRYPOINT` or `MIDDLEWARE`. `name`
is the procedure, trigger, schedule, entrypoint or middleware, the collection for `BEFORE_TRIGGER` (one run covers all
the before triggers of a write), and `null` for `RUN_SCRIPT`. `username` is whose permissions the run has (the caller,
the writer for `BEFORE_TRIGGER`, or the definer of a trigger, schedule, entrypoint or middleware), and `nodeId` is the
node it runs on (`local` on a standalone server).

### `CANCEL_SCRIPT_RUN` (admin only)
Stops the run with that `runId`, wherever it runs.
```json
{"type":"CANCEL_SCRIPT_RUN","runId":"3f6c1e2a-8b47-4d90-9a11-5c2e7d0b4f83"}
{"type":"CANCEL_SCRIPT_RUN","status":"OK","message":"Ok","cancelled":true}
```
- A `runId` that matches nothing answers `OK` with `cancelled: false`. A missing or malformed `runId` is `400-1`.
- The run stops at its next instruction check. It can't catch the cancellation and its `finally` blocks don't run. A run
  waiting on a host call stops when that call returns.
- The cancelled caller gets `408-2`, and an open `db.transaction` is rolled back.
- A cancelled trigger run is dropped, not retried.

### `CLOSE_LIVE_STREAMS`
Ends the open streams of a project's [live entrypoints](#live-entrypoints), on every node of the cluster.
```json
{"type":"CLOSE_LIVE_STREAMS","project":"shop","entrypointName":"orderStatus"}
{"type":"CLOSE_LIVE_STREAMS","status":"OK","message":"Ok","closedCount":12}
```
- Without `entrypointName` it closes every live stream of the project. An admin can also leave out `project` to
  close every live stream on the server. `entrypointName` needs a `project` (`400-1`).
- Each stream gets an `end` event per query with the reason `closed by an operator`, then the connection closes. A
  browser's `EventSource` reconnects after its `retry` delay, so to keep a client away, disable or delete the
  entrypoint first.
- `closedCount` counts the streams that were told to end. An entrypoint with no open stream, or none by that name, answers
  `closedCount: 0`. A node that doesn't answer is left out of the count, and logged.
- Needs admin, ownership or script `MANAGE` on the project.

Errors: `403-1` not allowed (and for anyone but an admin without `project`), `404-4` unknown project, `400-1` an
invalid `project` or `entrypointName`.

### `LIST_TRIGGER_RUNS` (admin only)
Lists the trigger runs still recorded across the cluster: pending ones, and dead-lettered ones that used up their
attempts.
```json
{"type":"LIST_TRIGGER_RUNS","status":"DEAD_LETTERED"}
```
```json
{"type":"LIST_TRIGGER_RUNS","status":"OK","message":"Ok","runs":[
  {"triggerRunId":"8f0e...","nodeId":"n2","status":"DEAD_LETTERED","project":"shop","collection":"orders",
   "triggerName":"auditOrders","procedureName":"audit","event":"UPDATED","attempts":3,
   "lastError":"TypeError: Cannot read properties of null (reading 'total')","ageMs":91234,"nextAttemptAt":0}]}
```
The request's `status` (optional) narrows it to `PENDING` or `DEAD_LETTERED`, and any other value is `400-1`. A `PENDING` run is
normally gone quickly. A `DEAD_LETTERED` one waits for an operator. `triggerRunId` names the recorded run and stays the
same on every attempt, while each attempt has a `runId` of its own in `LIST_SCRIPT_RUNS` and `script_runs`. `nodeId` is
the node that holds the run (`local` on a standalone server).

The answer is `500-64` when a node that was asked could not read its runs, so an empty list means there are none. A node
that can't be reached is left out, and its runs are listed once it is back.

### `RESOLVE_TRIGGER_RUN` (admin only)
Replays or discards one recorded trigger run, wherever it lives.
```json
{"type":"RESOLVE_TRIGGER_RUN","triggerRunId":"8f0e...","decision":"REPLAY"}
{"type":"RESOLVE_TRIGGER_RUN","status":"OK","message":"Ok","resolved":true}
```
- `decision` is `REPLAY` or `DISCARD`. Anything else, or a missing `triggerRunId`, is `400-1`.
- `REPLAY` starts the attempt count over. `DISCARD` drops the run for good.
- A `triggerRunId` no node holds answers `OK` with `resolved: false`.
- A run that could not be read or deleted answers `500-65` and stays recorded. Send the request again once the cause, in
  the server log, is gone.
- A run whose documents no longer exist is discarded instead of replayed.

### Debugging procedures

A debug session pauses the runs of a project's procedures at breakpoints, whatever started them:
`CALL_PROCEDURE`, an HTTP entrypoint or middleware, an after trigger, a before trigger, a schedule or an import. What a
pause costs and how stepping behaves is in [simplejs.md](simplejs.md#debugging). The operations here are what a
debugger (the VS Code extension, or a client's debug API) sends.

- A session belongs to the connection that attached it. Every other `DEBUG_*` request must name it on that same
  connection (`404-15` otherwise), and the server ends it when the connection closes. Clients give each session its own
  connection, as they do for [`LISTEN`](#listen).
- Attaching needs script `MANAGE` on the project. A run is paused only if the attaching user is an admin, owns the
  project, or is the user the run runs as (the caller, or the definer of a trigger, schedule, entrypoint or middleware).
  Every other request re-checks `MANAGE` (`403-1`).
- Everything is refused with `403-2` when `scriptsEnabled=false` and `403-7` when `scriptDebugEnabled=false`.
- Under clustering the session is shared with every live node, so a run pauses wherever it runs. `nodeIds` in the replies
  that change a session lists the nodes that acknowledged it (`local` on a standalone
  server). Requests about a run on another node are forwarded there.
- The session pushes event frames on its connection; see [Debug events](#debug-events).

### `DEBUG_ATTACH`
Starts a session on a project.
```json
{"type":"DEBUG_ATTACH","project":"shop","kinds":["ENTRYPOINT","CALL_PROCEDURE"],"pauseOnThrow":false}
{"type":"DEBUG_ATTACH","status":"OK","message":"Debug session attached","sessionId":"9b2f6c1e-7d3a-4c55-8e21-0f4b8a6d2c11","nodeIds":["n1","n2"]}
```
- `kinds` limits the session to runs of those kinds (`RUN_SCRIPT`, `CALL_PROCEDURE`, `TRIGGER`, `SCHEDULE`,
  `BEFORE_TRIGGER`, `ENTRYPOINT`, `MIDDLEWARE`); missing means all. A service is never paused, so `SERVICE` is refused
  with `400-1`. `pauseOnThrow` pauses where an error is thrown, caught or not.
- Runs of the project already in progress are attached too, so a run stuck in a loop can be paused.
- Two sessions on one project share its runs in attach order: each run belongs to the first session that matches it.
- `404-4` for an unknown project, `503-23` when the node holds `maxDebugSessions` sessions.

### `DEBUG_CONFIGURE`
Changes a session's `kinds` and `pauseOnThrow`; a missing field keeps its value.
```json
{"type":"DEBUG_CONFIGURE","sessionId":"9b2f…","kinds":["TRIGGER"],"pauseOnThrow":true}
{"type":"DEBUG_CONFIGURE","status":"OK","message":"Debug session configured","nodeIds":["local"]}
```

### `DEBUG_SET_BREAKPOINTS`
Replaces the breakpoints of one procedure, or of one ad-hoc script. An empty `breakpoints` clears them.
```json
{"type":"DEBUG_SET_BREAKPOINTS","sessionId":"9b2f…","procedureName":"getOrder","breakpoints":[
  {"line":12},{"line":20,"condition":"args.pathParams.id === 'o1'","hitCondition":">= 2"},
  {"line":31,"logMessage":"total is {order.total}"}]}
```
```json
{"type":"DEBUG_SET_BREAKPOINTS","status":"OK","message":"Breakpoints set","procedureName":"getOrder","version":3,
 "sourceHash":"5a1b…","breakpoints":[{"id":1,"line":12,"verified":true,"message":null},
 {"id":2,"line":99,"verified":false,"message":"No statement at or after line 99"}],"nodeIds":["local"]}
```
- Each line moves to the first statement at or after it in the procedure's current version. A line past the last
  statement, or a procedure that doesn't exist (`version` `-1`), answers `verified: false` with the reason.
- `condition` is an expression evaluated in the paused frame. `hitCondition` is a count with an optional `==`, `>`,
  `>=`, `<`, `<=` or `%` (a bare count means `>=`). `logMessage` makes a logpoint: it never pauses and reports its text,
  with every `{expression}` replaced by its value, as an `output` event. Expressions are at most 4,096 characters, and a
  procedure or script holds at most 1,000 breakpoints.
- `sourceHash` is the SHA-256 of the procedure's source, the same value [`LIST_PROCEDURES`](#list_procedures) reports,
  so a debugger can tell whether its local copy is what runs.
- The request names exactly one of `procedureName` and `script` (`400-1` otherwise). `script` is the full source of an
  ad-hoc script, at most `scriptMaxSourceBytes` (`400-10`), and its breakpoints pause the top level of every
  `RUN_SCRIPT` of the session's project whose `script` is that exact text:

```json
{"type":"DEBUG_SET_BREAKPOINTS","sessionId":"9b2f…","script":"import args from \"args\";\nconst total = args.qty * 2;\nreturn total;\n","breakpoints":[{"line":2}]}
{"type":"DEBUG_SET_BREAKPOINTS","status":"OK","message":"Breakpoints set","sourceHash":"c41d…",
 "breakpoints":[{"id":1,"line":2,"verified":true,"message":null}],"nodeIds":["local"]}
```

- For a script, `sourceHash` is the SHA-256 of `script`; the server keys the breakpoints by it, so two
  scripts with the same text share them and an edited script stops matching. Lines are checked against `script`; one
  that doesn't parse answers every breakpoint `verified: false` with the syntax error. Sending the same `script` again
  replaces its breakpoints, and an empty list removes them. A session holds breakpoints in at most 64 scripts; one more
  is refused with `400-1`, like a 1,001st breakpoint.

### `DEBUG_CONTROL`
Resumes, steps or pauses a run.
```json
{"type":"DEBUG_CONTROL","sessionId":"9b2f…","runId":"3c9e…","action":"STEP_OVER"}
{"type":"DEBUG_CONTROL","status":"OK","message":"Resumed"}
```
- `action` is `CONTINUE`, `STEP_OVER`, `STEP_INTO`, `STEP_OUT`, `RELEASE` (continue and never pause this run again) or
  `PAUSE`. All but `PAUSE` need the run paused (`409-25`).
- `PAUSE` without a `runId` pauses the next statement any of the session's runs reaches.

### `DEBUG_STACK_TRACE`
The paused run's frames, innermost first. `levels` `0` means all of them.
```json
{"type":"DEBUG_STACK_TRACE","sessionId":"9b2f…","runId":"3c9e…","startFrame":0,"levels":20}
{"type":"DEBUG_STACK_TRACE","status":"OK","message":"Stack trace","frames":[
  {"id":0,"name":"total","module":"procedures/pricing","line":4,"column":5,"sourceHash":"5a1b…"},
  {"id":1,"name":"main","module":"procedures/getOrder","line":12,"column":1,"sourceHash":"77c0…"}],"totalFrames":2}
```
A module is `procedures/<name>`; the top level of an ad-hoc `RUN_SCRIPT` is `main`, and its `sourceHash` is the
SHA-256 of the run's `script`, the same value as the `sourceHash` of [script breakpoints](#debug_set_breakpoints), so a
debugger can map the frame back to its local file. Frame and variable ids are valid until the run resumes; using one
afterwards answers `409-25`.

### `DEBUG_SCOPES`
The scopes of a frame: `Block`, `Local` (with `this`), `Closure` and `Module`.
```json
{"type":"DEBUG_SCOPES","sessionId":"9b2f…","runId":"3c9e…","frameId":0}
{"type":"DEBUG_SCOPES","status":"OK","message":"Scopes","scopes":[{"name":"Local","variablesReference":1,"expensive":false}]}
```

### `DEBUG_VARIABLES`
The children of a scope or a value.
```json
{"type":"DEBUG_VARIABLES","sessionId":"9b2f…","runId":"3c9e…","variablesReference":3,"filter":"indexed","start":100,"count":100}
{"type":"DEBUG_VARIABLES","status":"OK","message":"Variables","variables":[
  {"name":"100","value":"\"o-100\"","type":"string","variablesReference":0,"namedVariables":0,"indexedVariables":0}]}
```
- `filter` (`indexed` or `named`, optional) picks array elements or properties; `start` and `count` page through them,
  at most 500 per reply.
- Reading never runs script code: a getter shows as `get` and is not called, and a proxy shows its `[[Target]]` and
  `[[Handler]]` without calling a trap. Strings are cut at 1,024 characters.

### `DEBUG_EVALUATE`
Evaluates an expression in a frame of the paused run.
```json
{"type":"DEBUG_EVALUATE","sessionId":"9b2f…","runId":"3c9e…","frameId":0,"expression":"order.total * 2"}
{"type":"DEBUG_EVALUATE","status":"OK","message":"Evaluated","value":"84","valueType":"number","variablesReference":0,"indexedVariables":0}
```
The expression runs on the paused run, with its authority and against its budgets, and it can change state: `x = 5`
sets `x`, and a `db` call reads or writes. `await` and `yield` are refused. An error answers `400-55` with
`Name: message`; a run that runs out of budget while evaluating ends.

### `DEBUG_SOURCE`
The source of a module of the paused run, as that run compiled it.
```json
{"type":"DEBUG_SOURCE","sessionId":"9b2f…","runId":"3c9e…","module":"procedures/pricing"}
{"type":"DEBUG_SOURCE","status":"OK","message":"Source","module":"procedures/pricing","source":"export function total(o) {…}","sourceHash":"5a1b…"}
```
`module` `main` of an ad-hoc `RUN_SCRIPT` answers the run's `script`. `404-8` when the module has no source (a built-in
module).

### `DEBUG_DETACH`
Ends the session. Its paused runs resume and none of its runs pauses again.
```json
{"type":"DEBUG_DETACH","sessionId":"9b2f…"}
{"type":"DEBUG_DETACH","status":"OK","message":"Debug session detached"}
```

#### Debug events

A session pushes event frames on its connection, at any time after the `DEBUG_ATTACH` reply:

```json
{"type":"DEBUG_ATTACH","status":"OK","message":"Debug event","errorCode":null,"sessionId":"9b2f…","isEvent":true,
 "event":"stopped","runId":"3c9e…","nodeId":"local","kind":"ENTRYPOINT","procedureName":"getOrder","reason":"breakpoint",
 "breakpointIds":[1],"module":"procedures/getOrder","line":12,"column":5,"holdsLocks":false}
```

| `event` | Fields |
|---|---|
| `stopped` | `nodeId`, `kind`, `procedureName`, `reason` (`breakpoint`, `step`, `pause`, `debugger`, `exception`), `breakpointIds`, `module`, `line`, `column`, `holdsLocks` (a before trigger, or a run whose transaction has written, which hold collection locks while paused); `errorName` and `errorMessage` for `exception`, `conditionError` when a breakpoint's condition threw |
| `continued` | none |
| `output` | `category` (`console`, `logpoint`) and `text` |
| `ended` | `outcome`: `OK`, `ERROR` or `CANCELLED` |
| `released` | `reason`: `pauseLimit` (paused longer than `scriptDebugMaxPauseMs`) or `detached` (`RELEASE`) |

Only runs that have stopped at least once report `continued`, console `output` and `ended`, so a busy entrypoint whose
runs never stop sends nothing. When the server ends a session on its own, at shutdown, it pushes
`{"type":"DEBUG_ATTACH","status":"NOT_FOUND","message":"The debug session ended","errorCode":"410-2","sessionId":"9b2f…"}`
and nothing more for it.

### `SAVE_TRIGGER`
Runs a procedure around writes to a collection: after they commit (the default) or before, where it can refuse
or rewrite the document. Needs admin, ownership, or `MANAGE` together with `READ_WRITE` on the collection (through its
own collection grant if it has one, otherwise the project grant), and the same goes for `DELETE_TRIGGER` and
`TEST_TRIGGER`. Triggers fire unless the server runs with `triggersEnabled=false`, and they can be managed either way.

```json
{
  "type": "SAVE_TRIGGER",
  "project": "myproject",
  "collection": "orders",
  "name": "auditWrites",
  "events": ["CREATED", "UPDATED", "DELETED"],
  "procedureName": "recalcTotals",
  "timing": "AFTER",
  "mode": "DOCUMENT",
  "allowCascade": false,
  "timeoutMs": 15000,
  "enabled": true,
  "ifVersion": 1
}
```
```json
{"type":"SAVE_TRIGGER","status":"OK","message":"Trigger saved successfully","version":2,"definer":"alice"}
```

- `timing` is `AFTER` (the default) or `BEFORE`. Before triggers are described [below](#before-triggers).
- An after trigger runs asynchronously once the write has committed, so it can't refuse or change the write, and its
  failures never reach the writer.
- It runs with the permissions of whoever saved it (its `definer`), not the writer's. Saving it again makes the saving
  user the definer. If the definer is deleted or loses script `RUN` on the project or `READ` on the collection, the
  trigger is disabled (`LIST_TRIGGERS` shows `enabled: false` and a `disabledReason`) until it's saved again.
- `mode` is `DOCUMENT` (one run per document, the default) or `BATCH` (one run per `BULK_SAVE`, or per collection and
  event for a transaction).
- `allowCascade` defaults to `false`, so writes made by a trigger fire nothing. With it on, a chain stops at
  `triggerMaxDepth`.
- A write inside a transaction fires when the transaction commits, so a rolled-back write fires nothing.
- `timeoutMs` is how long one run of an after trigger may take. Missing or `0`, the run gets `triggerTimeoutMs`. It
  can't be negative or above `triggerMaxTimeoutMs`, and a lowered `triggerMaxTimeoutMs` caps it at run time. A run that
  writes holds the collection's write lock until it commits, so call out (a `fetch`) before writing, not after.
  `LIST_TRIGGERS` shows it when it was set.
- The procedure gets `{event, project, collection, id, document, triggerName, actingUser, definer, firedAt, depth}` as its
  `args`. In `BATCH` mode `documents` replaces `id` and `document`. `firedAt` stays the same on every retry.
- A failed run is retried with a growing backoff up to `triggerMaxAttempts`, then dead-lettered: kept for
  [`LIST_TRIGGER_RUNS`](#list_trigger_runs-admin-only) and [`RESOLVE_TRIGGER_RUN`](#resolve_trigger_run-admin-only). The
  server log has its stack.
- Dropping a collection or project discards its pending and dead-lettered runs.
- There's no dry run for an after trigger. Keep the logic in a procedure and test it with
  [`CALL_PROCEDURE`](#call_procedure).

Errors: `403-1` not allowed, `403-5` replacing another user's trigger, `404-11` unknown collection, `404-8` unknown or
disabled procedure, `400-14` no events, an unknown event or an unknown mode, a negative `timeoutMs`, one above
`triggerMaxTimeoutMs`, or a `timeoutMs` on a before trigger, `400-32` more than
`maxTriggersPerCollection` triggers, `409-8` version conflict.

#### Before triggers

A before trigger runs on the writing request, inside the collection's write lock, before the document is written. Use
it to refuse a write or compute a field on the server.

```js
export default function (document, context) {
    if (!document.customerId) {
        throw new Error("customerId is required");
    }
    if (context.event === "DELETED") {
        return;
    }
    return { ...document, total: document.qty * document.price };
}
```

The procedure is called once per document with `(document, context)`, where `context` is
`{event, project, collection, triggerName, actingUser, firedAt, id}`. What it returns decides the write:

| Returned | Outcome |
|---|---|
| `undefined`, `null` or `true` | The write goes ahead unchanged |
| A plain object | The write goes ahead with that document instead |
| Anything else (number, string, array, `false`) | Rejected with `400-21` |
| A thrown error | Rejected with `400-21`, with the error's message |
| A sandbox limit | Refused with `408-1`, `400-11` or `400-12` |
| A [`CANCEL_SCRIPT_RUN`](#cancel_script_run-admin-only) | Refused with `408-2` |

- Every failure refuses the write, timeouts included.
- A replacement can't change the `_id` and is validated against the schema again. On a `DELETED` event there's nothing
  to replace, so returning a document is an error.
- There is no `db` module, but the procedure can import other procedures. That is also why `mode: "BATCH"` and
  `allowCascade` are refused on a before trigger, and why deleting its definer doesn't disable it.
- Several before triggers on one collection run in name order, each one getting the previous one's output. The first
  refusal stops the chain.
- The instruction budget (`beforeTriggerInstructionBudget`) and timeout (`beforeTriggerTimeoutMs`) cover the whole
  request, so all the documents of a `BULK_SAVE` share them, and the first refusal fails the whole `BULK_SAVE`. A before
  trigger takes no `timeoutMs` of its own.
- A running before trigger shows up in `LIST_SCRIPT_RUNS` and can be cancelled. It doesn't count against the script
  concurrency limits.
- Its `console` output is dropped. Use [`TEST_TRIGGER`](#test_trigger) to see it.
- In a cluster it runs on the collection's owner.

### `TEST_TRIGGER`
Runs a before trigger against a document you send and tells you what it would do, without writing anything. Same
permission as `SAVE_TRIGGER`. It runs on the node you're connected to.
```json
{
  "type": "TEST_TRIGGER",
  "project": "myproject",
  "collection": "orders",
  "name": "normalizeOrder",
  "event": "CREATED",
  "document": {"_id": "o1", "qty": 2, "price": 10}
}
```
```json
{"type":"TEST_TRIGGER","status":"OK","message":"Trigger tested successfully","decision":"REPLACE",
 "document":{"_id":"o1","qty":2,"price":10,"total":20},"logs":["checking o1"],"logsTruncated":false}
```
- `decision` is `ACCEPT`, `REPLACE` (with the resulting `document`) or `REJECT` (with a `reason` and a `stack`). A
  rejection is still an `OK` reply. A trigger that couldn't run at all answers the error the write would have got.
- `console` output comes back in `logs`.

Errors: `403-2` scripting disabled, `403-1` not allowed, `404-11` unknown collection, `404-9` unknown trigger, `404-8`
unknown or disabled procedure, `400-14` an unknown event, an event the trigger doesn't watch, or an after trigger.

### `DELETE_TRIGGER`
```json
{"type":"DELETE_TRIGGER","project":"myproject","collection":"orders","name":"auditWrites"}
```
Answers `OK` whether or not the trigger existed. Only its definer, an owner or an admin can delete or replace a trigger
someone else saved (`403-5`).

### `LIST_TRIGGERS`
```json
{"type":"LIST_TRIGGERS","project":"myproject","collection":"orders"}
```
Without `collection` it lists every trigger of the project. Each entry has its `collection` and `definer`.
Needs `READ` on the project.

### `SAVE_SCHEDULE`
Runs a procedure on a clock. Needs admin, ownership or `MANAGE`. A schedule touches no collection by itself, so
no data grant is needed: every `db` call its procedure makes is checked against the definer's grants. Answers `403-9`
when the server runs with `schedulesEnabled=false`, which also stops saved schedules from firing. Saving an
existing name replaces it and raises its `version`.

```json
{
  "type": "SAVE_SCHEDULE",
  "project": "myproject",
  "name": "nightlyRollup",
  "procedureName": "rollup",
  "cron": "0 3 * * *",
  "args": {"days": 1},
  "timeoutMs": 60000,
  "description": "optional",
  "enabled": true,
  "ifVersion": 2
}
```
```json
{"type":"SAVE_SCHEDULE","status":"OK","message":"Schedule saved successfully","version":3}
```

- Give exactly one of `cron` and `intervalMs`. `intervalMs` fires every so many milliseconds. `cron` is the usual five
  fields (`minute hour day-of-month month day-of-week`) with `*`, values, ranges, `*/n` and `a-b/n` steps, lists and
  three-letter names (`JAN`, `MON`; `7` is Sunday). When both day fields are set they are OR-ed. It's evaluated in
  `scriptTimeZone`, so it means the same instant on every node.
- It runs with its definer's permissions, like a trigger. Only the definer, an owner or an admin can replace or delete
  it (`403-5`). If the definer is deleted or loses script `RUN`, the schedule is disabled with a `disabledReason` until
  it's saved again.
- `args` is handed to the procedure, as with [`CALL_PROCEDURE`](#call_procedure). One procedure can have several
  schedules with different `args`.
- `timeoutMs` bounds one run, and `0` or missing means `scheduleTimeoutMs`. It can't exceed `scheduleMaxTimeoutMs`
  (default `300000`).
- `enabled` defaults to `true`. `ifVersion` works as in `SAVE_PROCEDURE`.
- A run isn't transactional unless the procedure opens its own `db.transaction`.
- It fires at most once per due time. A run still going when the next one is due skips that one, and runs missed while
  the node was down are skipped, not caught up. In a cluster one node owns each schedule, but around a membership
  change it can fire twice or skip a tick (see [docs/clustering.md](clustering.md)).
- When a run can't get a script slot, that occurrence is skipped and recorded as `SKIPPED` in `script_runs`.

Errors: `403-9` schedules disabled, `403-1` not allowed, `403-5` replacing another user's schedule, `404-4` unknown
project, `404-8` unknown procedure, `400-1` an invalid name, `400-16` neither or both of `cron` and `intervalMs`, a bad
cron or a negative `timeoutMs`, `400-17` more than `maxSchedulesPerProject`, `400-29` `timeoutMs` over
`scheduleMaxTimeoutMs`, `400-33` more than `maxSchedulesPerUser` for the user across every project, `400-35`
firing more often than `scheduleMinIntervalMs` allows, `409-8` version conflict.

### `DELETE_SCHEDULE`
```json
{"type":"DELETE_SCHEDULE","project":"myproject","name":"nightlyRollup"}
```
Answers `OK` whether or not the schedule existed. Only its definer, an owner or an admin can delete someone else's
(`403-5`).

### `LIST_SCHEDULES`
```json
{"type":"LIST_SCHEDULES","project":"myproject"}
```
```json
{
  "type": "LIST_SCHEDULES",
  "status": "OK",
  "schedules": [
    {"name":"nightlyRollup","procedureName":"rollup","cron":"0 3 * * *","intervalMs":0,
     "timeoutMs":60000,"enabled":true,"definer":"ops","version":3,
     "createdAt":1756000000000,"updatedAt":1756600000000,"updatedBy":"ops",
     "nextRunAt":1756699200000,"nodeId":"n2"}
  ]
}
```
Needs `READ` on the project. `args` is left out unless the request sets `"includeArgs": true`, which needs `MANAGE`,
ownership or admin (`403-6` otherwise). `nextRunAt` and `nodeId` are the answering node's view, and `nodeId` is missing
when clustering is off.

### `SAVE_ENTRYPOINT`
Maps an HTTP method and path of a project to a procedure, so a plain HTTP client can run it (see
[HTTP entrypoints](#http-entrypoints)). Needs admin, ownership or `MANAGE`. Answers `403-2` when the server runs with
`scriptsEnabled=false`. Saving an existing name replaces it and raises its `version`.

```json
{
  "type": "SAVE_ENTRYPOINT",
  "project": "shop",
  "name": "getOrder",
  "method": "GET",
  "path": "/orders/{id}",
  "procedureName": "getOrder",
  "timeoutMs": 5000,
  "description": "optional",
  "enabled": true,
  "ifVersion": 2
}
```

Or with the procedure inline:

```json
{
  "type": "SAVE_ENTRYPOINT",
  "project": "shop",
  "name": "createOrder",
  "method": "POST",
  "path": "/orders",
  "procedure": {
    "name": "createOrder",
    "source": "import db from \"db\";\nimport args from \"args\";\nconst saved = db.save(db.name, \"orders\", args.body);\nreturn {status: 201, headers: {location: `/shop/orders/${saved._id}`}, body: saved};",
    "description": "optional",
    "enabled": true
  }
}
```
```json
{"type":"SAVE_ENTRYPOINT","status":"OK","message":"Entrypoint saved successfully","version":1,"procedureVersion":1}
```

- `method` is one of `GET`, `POST`, `PUT`, `PATCH`, `DELETE`, `OPTIONS` and `QUERY`, in any letter case. It is stored upper
  case.
- `path` is a route template, described in [Route templates](#route-templates). It is stored without a trailing `/`.
- Give exactly one of `procedureName` and `procedure`. `procedureName` names a procedure that already exists.
  `procedure` is saved first as an ordinary procedure, with every check of [`SAVE_PROCEDURE`](#save_procedure), and
  other entrypoints, triggers, schedules and `CALL_PROCEDURE` can use it too. `procedureVersion` is the version of the
  procedure the entrypoint now runs.
- The entrypoint's `ifVersion` covers the entrypoint only. An inline `procedure` takes its own `ifVersion`, and without
  it the save replaces a procedure that already has that name. `"procedure": {..., "ifVersion": 0}` refuses that with
  `409-8`, and the message names the procedure.
- If the procedure saves but the entrypoint can't be written (`500-38`), the procedure stays saved, so a retry with
  `procedure.ifVersion: 0` is refused. Save the entrypoint again with `procedureName` instead.
- It runs with its definer's permissions, like a schedule. Saving one always makes you its definer. Only the definer,
  an owner or an admin can replace or delete it (`403-5`). If the definer is deleted or loses script `RUN`, the
  entrypoint is disabled with a `disabledReason` until it's saved again.
- `timeoutMs` bounds one run, and `0` or missing means `entrypointTimeoutMs`. It can't exceed `entrypointMaxTimeoutMs`
  (default `300000`).
- `enabled` defaults to `true`. A disabled entrypoint answers `404`. `ifVersion` works as in `SAVE_PROCEDURE`.
- `live: true` makes it a [live entrypoint](#live-entrypoints), whose procedure can answer with a stream of query
  results instead of one reply. It must use `GET` (`400-46`). `live` defaults to `false`.

Errors: `403-2` scripting disabled, `403-1` not allowed, `403-4` an inline procedure bound by another user's trigger,
schedule, entrypoint or middleware, `403-5` replacing another user's entrypoint, `404-4` unknown project, `404-8`
unknown procedure, `400-1` an invalid name, `400-10`, `400-13`, `400-18` and `400-34` for an inline procedure as in
`SAVE_PROCEDURE`, `400-46` a bad method or path, neither or both of `procedureName` and `procedure`, a negative
`timeoutMs`, or `live` with a method other than `GET`, `400-47` more than `maxEntrypointsPerProject`, `400-48` `timeoutMs` over `entrypointMaxTimeoutMs`,
`409-8` version conflict of the entrypoint or the inline procedure, `409-11` a name that differs only by case, `409-19` another entrypoint already serves the
same method and path shape.

### `DELETE_ENTRYPOINT`
```json
{"type":"DELETE_ENTRYPOINT","project":"shop","name":"getOrder"}
```
Answers `OK` whether or not the entrypoint existed. Only its definer, an owner or an admin can delete someone else's
(`403-5`). It never deletes the procedure.

### `LIST_ENTRYPOINTS`
```json
{"type":"LIST_ENTRYPOINTS","project":"shop"}
```
```json
{
  "type": "LIST_ENTRYPOINTS",
  "status": "OK",
  "entrypoints": [
    {"name":"getOrder","method":"GET","path":"/orders/{id}","procedureName":"getOrder","timeoutMs":5000,
     "enabled":true,"live":false,"definer":"alice","description":"Order by id","version":3,
     "createdAt":1763700000000,"updatedAt":1763710000000,"updatedBy":"alice","url":"/shop/orders/{id}"}
  ]
}
```
Needs `READ` on the project. `url` is the path to request on `httpPort`. A disabled entrypoint also carries
`disabledReason`.

### `SAVE_MIDDLEWARE`
Wraps the project's HTTP requests with a procedure that runs before (`INGRESS`) or after (`EGRESS`) the
request's target: an entrypoint's procedure, a static file or the server's `404`/`405` (see
[Middlewares](#middlewares)). Needs admin, ownership or `MANAGE`. Answers `403-2` when
the server runs with `scriptsEnabled=false`. Saving an existing name replaces it and raises its `version`.

```json
{
  "type": "SAVE_MIDDLEWARE",
  "project": "shop",
  "name": "auth",
  "phase": "INGRESS",
  "order": 10,
  "match": {
    "pathPrefix": "/orders",
    "exclude": [{"entrypoints": ["listOrders"]}, {"methods": ["GET"], "pathPrefix": "/orders/public"}]
  },
  "procedureName": "checkToken",
  "timeoutMs": 2000,
  "description": "optional",
  "enabled": true,
  "ifVersion": 2
}
```
```json
{"type":"SAVE_MIDDLEWARE","status":"OK","message":"Middleware saved successfully","version":1,"procedureVersion":1}
```

- `phase` is `INGRESS` or `EGRESS`, upper case exactly. Any other value, `ingress` included, is refused with `400-49`.
- `order` is an integer, `0` when missing. Within a phase, middlewares run by ascending `order`, and ties run in name
  order.
- `match` chooses the requests the middleware wraps, by `targets`, `methods`, `pathPrefix` and `entrypoints` (names).
  Every criterion given must hold, and a missing or empty `match` wraps every entrypoint of the project, including the
  ones saved later. `pathPrefix` holds literal segments only and covers whole segments: `/orders` covers `/orders` and
  `/orders/{id}` but not `/orders-archive` or `/{tenant}/orders`. Names in `entrypoints` don't need to exist yet.
- `targets` lists the kinds of request the middleware wraps: `ENTRYPOINT`, `FILE` (a static mount's answer) and
  `UNROUTED` (the server's `404` or `405`), upper case exactly. In `match` a missing `targets` means `["ENTRYPOINT"]`, so
  a middleware saved without it never runs a script for a static file. For a file or an unrouted path, `methods` tests
  the request's method (a `HEAD` is tested as `GET`) and `pathPrefix` tests the request's path inside the project,
  segment by segment after percent-decoding, as the mount resolves it. `entrypoints` names hold only for an entrypoint,
  so naming entrypoints in a `match` whose `targets` lists `FILE` or `UNROUTED` is refused with `400-49`.
- `match.exclude` is a list of at most 16 rules with the same four criteria. A request the middleware would wrap is
  left out when any rule holds for it, and within a rule every criterion given must hold; a rule without `targets`
  holds for every kind. A rule with no criterion is refused, because it would hold for every request.
- Give exactly one of `procedureName` and `procedure`, as in [`SAVE_ENTRYPOINT`](#save_entrypoint). An inline
  `procedure` takes its own `ifVersion` there too.
- It runs with its definer's permissions. Saving one always makes you its definer, and only the definer, an owner or an
  admin can replace or delete it (`403-5`). If the definer is deleted or loses script `RUN`, the middleware is disabled
  with a `disabledReason`, and every entrypoint it wraps answers `500` until it's saved again or deleted.
- `timeoutMs` caps one run of this middleware, from `0` (no own cap) to `entrypointMaxTimeoutMs`. The entrypoint's
  timeout still bounds the whole chain.
- `enabled` defaults to `true`. A middleware saved with `enabled: false` is skipped. `ifVersion` works as in
  `SAVE_PROCEDURE`.

Errors: `403-2` scripting disabled, `403-1` not allowed, `403-4` an inline procedure bound by another user, `403-5`
replacing another user's middleware, `404-4` unknown project, `404-8` unknown procedure, `400-1` an invalid name,
`400-10`, `400-13`, `400-18` and `400-34` for an inline procedure as in `SAVE_PROCEDURE`, `400-49` a bad phase, method,
`pathPrefix`, entrypoint name, target or `timeoutMs`, an empty `targets`, entrypoint names with `FILE` or `UNROUTED`
targets, an empty `exclude` rule or more than 16 of them, or neither or both of
`procedureName` and `procedure`, `400-50` more than `maxMiddlewaresPerProject`, `409-8` version conflict of the
middleware or the inline procedure, `409-11` a name that differs only by case.

### `DELETE_MIDDLEWARE`
```json
{"type":"DELETE_MIDDLEWARE","project":"shop","name":"auth"}
```
Answers `OK` whether or not the middleware existed. Only its definer, an owner or an admin can delete someone else's
(`403-5`). It never deletes the procedure.

### `LIST_MIDDLEWARES`
```json
{"type":"LIST_MIDDLEWARES","project":"shop"}
```
```json
{
  "type": "LIST_MIDDLEWARES",
  "status": "OK",
  "middlewares": [
    {"name":"auth","phase":"INGRESS","order":10,"match":{"pathPrefix":"/orders"},"procedureName":"checkToken",
     "timeoutMs":0,"enabled":true,"definer":"alice","version":3,"createdAt":1763700000000,
     "updatedAt":1763710000000,"updatedBy":"alice"}
  ]
}
```
Needs `READ` on the project. The list is in execution order: `INGRESS` before `EGRESS`, then by `order`, then by name.
A middleware disabled because its definer lost its rights also carries `disabledReason`.

### Project files

Every project has a file tree of its own, kept beside the documents in `filesPath` (see [files.md](files.md)). The seven
operations below read and change it. Paths are `/`-separated, a leading `/` is optional, and `.` and `..` are resolved
before anything is touched; a path that climbs above the root, holds a character outside printable ASCII or one of
`\ : * ? " < > | % #`, ends a name with a dot or a space, uses a Windows device name (`CON`, `NUL`, `COM1`...), is longer
than 1024 characters, has more than 32 segments or a name longer than 255 characters is `400-51`. Two names in one
directory that differ only by letter case are refused with `409-11`.

Reading (`READ_FILE`, `STAT_FILE`, `LIST_FILES`) needs `READ` on the project and writing (`WRITE_FILE`, `DELETE_FILE`,
`MOVE_FILE`, `MAKE_DIRECTORY`) needs `READ_WRITE` on the project; owners and admins can do both. A `collectionPermissions`
entry never reaches a file, because files are not a collection. The reads are allowed inside a transaction, the writes
answer `409-6` there, because a file change would not roll back with it.

Every change gets a `version`, a string, from the same clock as documents. Under clustering one node coordinates the
file changes of a project and copies them to the others (see [clustering.md](clustering.md#project-files)).

### `WRITE_FILE`
```json
{"type":"WRITE_FILE","project":"shop","path":"/public/index.html","content":"PGgxPmhpPC9oMT4=",
 "encoding":"base64","mode":"REPLACE","createParents":true,"ifVersion":"117673399272407040"}
```
```json
{"type":"WRITE_FILE","status":"OK","message":"File written","path":"/public/index.html","version":"117673399274242048","sizeBytes":11}
```
- `content` is the file's bytes, encoded as `encoding` says: `base64` (the default) or `utf8`. Send `""` for an empty
  file. Content that doesn't decode is `400-52`.
- `mode` is `REPLACE` (the default: the file is replaced in one step, a reader sees the old content or the new one),
  `CREATE` (`409-20` when the path already exists) or `APPEND` (adds to the end, creating the file when it's missing).
- `createParents` (default `true`) creates the missing directories on the way. With `false` a missing directory is
  `404-14`.
- `ifVersion` makes the write conditional: it applies only while the file is at that version, and `"0"` means "only
  if it doesn't exist". Otherwise the answer is `409-23`.
- A directory at `path`, or a file where a parent directory should be, is `409-21`. A file larger than
  `filesMaxFileBytes` (64 MiB by default) is `413-2`, and a project past `filesMaxBytesPerProject` or
  `maxFileEntriesPerProject` is `413-3`. A request is bounded by `maxRequestBytes`, so send a large file in chunks: a
  first `CREATE` and then `APPEND`s, to a hidden name, then `MOVE_FILE` it onto the real one so readers never see half
  of it. The client libraries' `upload` does exactly that.

### `READ_FILE`
```json
{"type":"READ_FILE","project":"shop","path":"/public/index.html","offset":0,"length":1048576,"encoding":"base64"}
```
```json
{"type":"READ_FILE","status":"OK","message":"File read","path":"/public/index.html","version":"117673399274242048",
 "sizeBytes":11,"offset":0,"content":"PGgxPmhpPC9oMT4=","encoding":"base64","eof":true}
```
Answers at most `length` bytes from `offset` (default `0`), and never more than `filesMaxReadBytes` (16 MiB by default),
so a large file is read window by window; check that `version` stays the same between windows. `sizeBytes` is the whole
file's size and `eof` says whether this window reaches its end. An `offset` past the end answers an empty window. With
`encoding` `utf8`, bytes that aren't valid UTF-8 (a binary file, or a window that cuts a character) are `400-52`.
`404-14` when there is no such file, `409-21` for a directory.

### `STAT_FILE`
```json
{"type":"STAT_FILE","project":"shop","path":"/public"}
```
```json
{"type":"STAT_FILE","status":"OK","message":"File found","path":"/public","kind":"DIRECTORY","sizeBytes":0,
 "version":"117673399272407040","updatedAt":1795553577765}
```
`kind` is `FILE` or `DIRECTORY` and `updatedAt` is the time of the change that made `version`, in epoch milliseconds.
`404-14` when nothing is there.

### `LIST_FILES`
```json
{"type":"LIST_FILES","project":"shop","path":"/public","recursive":true,"limit":1000,"after":"/public/app.js"}
```
```json
{"type":"LIST_FILES","status":"OK","message":"Files listed","entries":[
  {"path":"/public/index.html","kind":"FILE","sizeBytes":11,"version":"117673399274242048","updatedAt":1795553577793}],
 "next":null}
```
Lists the directory `path` (the root when missing), only its children unless `recursive`, in path order. At most `limit`
entries (1 to 10000, 10000 by default) come back; when there are more, `next` names the last one, to send as `after`
for the next page. `404-14` for a missing directory, `409-21` for a file.

### `DELETE_FILE`
```json
{"type":"DELETE_FILE","project":"shop","path":"/public","recursive":true}
```
```json
{"type":"DELETE_FILE","status":"OK","message":"Files deleted","deletedCount":2}
```
Answers `OK` whether or not the path existed; `deletedCount` counts the files and directories removed. A directory that isn't
empty needs `recursive` (`409-22`). Deleting `/` with `recursive` empties the project's tree.

### `MOVE_FILE`
```json
{"type":"MOVE_FILE","project":"shop","from":"/public","to":"/www","overwrite":false,"createParents":true}
```
```json
{"type":"MOVE_FILE","status":"OK","message":"Moved","path":"/www","version":"117673399275159552","movedCount":2}
```
Moves or renames a file or a whole directory; `movedCount` counts the entries it moved. An existing `to` is `409-20` unless
`overwrite` is set, and then it must be the same kind and, for a directory, empty (`409-21`, `409-22`). Moving the root
or a directory into itself is `400-51`. `createParents` works as in `WRITE_FILE`.

### `MAKE_DIRECTORY`
```json
{"type":"MAKE_DIRECTORY","project":"shop","path":"/assets/img","createParents":true}
```
```json
{"type":"MAKE_DIRECTORY","status":"OK","message":"Directory created","path":"/assets/img","version":"117673399276470272","createdCount":2}
```
Creates the directory and, with `createParents` (the default), its missing parents; `createdCount` counts the directories made,
and an existing directory answers `OK` with `createdCount` `0`. Without `createParents` an existing path is `409-20` and a
missing parent `404-14`.

### `SAVE_STATIC_MOUNT`
Serves a directory of the project's file tree over HTTP, under a path prefix of the project (see
[Static mounts](#static-mounts)). Needs admin, ownership or script `MANAGE`, like an entrypoint, since it publishes
files to the internet. Saving an existing name replaces it and raises its
`version`.

```json
{
  "type": "SAVE_STATIC_MOUNT",
  "project": "shop",
  "name": "site",
  "pathPrefix": "/",
  "directory": "/public",
  "indexFile": "index.html",
  "fallbackFile": "index.html",
  "cacheControl": "no-cache",
  "serveHidden": false,
  "description": "optional",
  "enabled": true,
  "ifVersion": 2
}
```
```json
{"type":"SAVE_STATIC_MOUNT","status":"OK","message":"Static mount saved successfully","version":1}
```

- `pathPrefix` holds literal segments only, like a middleware's: printable ASCII without `%`, `?`, `#`, `{`, `}` or
  `\`, no empty, `.` or `..` segment, at most 256 characters and 16 segments. A trailing `/` is dropped, and `/` is the
  project's root. It covers whole segments: `/docs` serves `/docs/a.html` but not `/docs-old/a.html`. Two mounts of a
  project can't share a prefix (`409-24`); nested ones can (`/` and `/docs`), and the longest prefix serves.
- `directory` is a path of the project's tree, with the grammar of [Project files](#project-files). It doesn't need to
  exist yet: until it does every request under the prefix answers `404`.
- `indexFile` (default `index.html`) is what a request for a directory serves; `""` turns it off, so a directory answers
  `404`. `fallbackFile` (none by default) is served, with `200`, for any path under the prefix that names no file, which
  is what a single-page app's client-side routes need. Both are paths relative to `directory`, never `directory` itself.
- `cacheControl` (default `no-cache`) is sent as `Cache-Control` with every file, 1 to 256 printable ASCII characters.
  `no-cache` makes browsers revalidate every time, and a file that didn't change answers `304`, so an edit shows on the
  next reload.
- `serveHidden` (default `false`) serves names starting with `.`; otherwise any path with such a segment is `404`.
- The mount serves with its definer's rights: saving one makes you its definer, only the definer, an owner or an admin
  can replace or delete it (`403-5`), and if the definer is deleted or loses `READ` on the project the mount is disabled
  with a `disabledReason` and answers `404` until it's saved again.
- `enabled` defaults to `true`. `ifVersion` works as in `SAVE_PROCEDURE`.

Errors: `403-1` not allowed, `403-5` replacing another user's mount, `404-4` unknown project, `400-1` an invalid name,
`400-53` a bad `pathPrefix`, `directory`, `indexFile`, `fallbackFile` or `cacheControl`, `400-54` more than
`maxStaticMountsPerProject`, `409-8` version conflict, `409-11` a name that differs only by case, `409-24` a prefix
another mount of the project already serves.

### `DELETE_STATIC_MOUNT`
```json
{"type":"DELETE_STATIC_MOUNT","project":"shop","name":"site"}
```
Answers `OK` whether or not the mount existed. Only its definer, an owner or an admin can delete someone else's
(`403-5`). It never deletes the files.

### `LIST_STATIC_MOUNTS`
```json
{"type":"LIST_STATIC_MOUNTS","project":"shop"}
```
```json
{
  "type": "LIST_STATIC_MOUNTS",
  "status": "OK",
  "staticMounts": [
    {"name":"site","pathPrefix":"/","directory":"/public","indexFile":"index.html","fallbackFile":"index.html",
     "cacheControl":"no-cache","serveHidden":false,"enabled":true,"definer":"alice","version":1,
     "createdAt":1763700000000,"updatedAt":1763700000000,"updatedBy":"alice","url":"/shop"}
  ]
}
```
Needs `READ` on the project. `url` is the path to request on `httpPort`; `indexFile` is `null` when it's turned off. A
disabled mount also carries `disabledReason`. A dump keeps a mount's `enabled`, so one disabled because its definer lost
`READ` is restored disabled, by the restoring user and without the reason.

### `CLOSE_CONNECTION`
```json
{"type":"CLOSE_CONNECTION"}
```

## Schema validation

A collection can have one JSON Schema (draft 2020-12) that every write must satisfy. Set it with
[`SAVE_SCHEMA`](#save_schema) and remove it with [`DELETE_SCHEMA`](#delete_schema). With a schema in place:

- A `SAVE` that doesn't comply is refused with `400-7` and nothing is written.
- A `BULK_SAVE` is all or nothing: one bad document refuses the whole batch with `400-7`, and the message names its
  `_id`.
- `_id` is never validated, so `"additionalProperties": false` doesn't need to list it.
- Validation has a step budget per request, `schemaValidationStepBudget` (default 5,000,000), shared by every document of a
  `BULK_SAVE`. A document that runs out is refused with `400-23`, which keeps a catastrophic pattern like `(x+x+)+y`
  from holding the collection forever. Keep it the same on every node of a cluster.

Supported keywords:

- any type: `type` (with `integer`), `enum`, `const`
- objects: `properties`, `required`, `additionalProperties`, `patternProperties`, `propertyNames`, `minProperties`,
  `maxProperties`, `dependentRequired`, `dependentSchemas`
- arrays: `prefixItems`, `items`, `minItems`, `maxItems`, `uniqueItems`, `contains`, `minContains`, `maxContains`
- strings: `minLength`, `maxLength`, `pattern`
- numbers: `minimum`, `maximum`, `exclusiveMinimum`, `exclusiveMaximum`, `multipleOf`
- combining: `allOf`, `anyOf`, `oneOf`, `not`, `if`, `then`, `else`
- local `$ref` (like `#/$defs/foo`) with `$defs`

Patterns use ECMA-262 syntax in Unicode mode, as 2020-12 says, the same as a JavaScript `RegExp` with the `u` flag.
Java-only syntax such as `a++` or `(?i)` is refused with `400-8`. `format` is accepted as an annotation only, and
metadata keywords (`$schema`, `$id`, `title`, `description`) are accepted. An unknown keyword is ignored and reported in
`warnings`. Keywords that are known but not implemented (`unevaluatedProperties`, `unevaluatedItems`, `$dynamicRef`,
remote `$ref`, `$vocabulary`) are refused with `400-8`, so nobody believes a constraint applies when it doesn't.

There's one extra keyword, `customType`, for the custom value types: `{"customType":"geo"}` requires a `#geo(...)`
value, and `vector`, `datetime` and `time` work the same way. Custom values also pass `"type":"string"`, since that's
how they travel.

In a cluster the schema is replicated to every node, and a node that was down when it changed catches up when it
rejoins.

## HTTP entrypoints

An entrypoint maps an HTTP method and path of a project to a procedure, so any HTTP client can run the procedure
without speaking this protocol. Entrypoints are managed with [`SAVE_ENTRYPOINT`](#save_entrypoint),
[`DELETE_ENTRYPOINT`](#delete_entrypoint) and [`LIST_ENTRYPOINTS`](#list_entrypoints), and served by a separate
HTTP/1.1 listener on `httpPort` (default `8990`, every interface). `httpPort=0` turns the listener off. Its keys are in
[operations.md](operations.md#http-entrypoints).

Every entrypoint is public: the listener asks for no credentials. The procedure runs as the entrypoint's definer, the
user who last saved it, so the definer's grants are the most a caller can reach. A definer who is deleted or loses
script `RUN` disables the entrypoint, which then answers `404`.

```
GET /shop/orders/o1?expand=lines HTTP/1.1
Host: api.example.com
Accept: application/json

HTTP/1.1 200 OK
Content-Type: application/json
Content-Length: 42
Connection: keep-alive

{"_id":"o1","qty":2,"price":10,"lines":[]}
```

### URLs and methods

The URL is `/{project}{path}`. `GET /shop/orders/o1` runs the `GET /orders/{id}` entrypoint of project `shop`, and
an entrypoint saved with the path `/` answers at `/shop`. Two projects can define the same route, and a route never
crosses projects.

The methods are `GET`, `POST`, `PUT`, `PATCH`, `DELETE`, `OPTIONS` and `QUERY`. `QUERY` is the safe, idempotent method
that carries a request body (IETF draft "The HTTP QUERY Method"), for searches whose criteria don't fit in a URL: its
body reaches the procedure as `args.body` like a `POST`'s, and declaring a route `QUERY` documents that it changes
nothing. The server can't enforce that, so a `QUERY` procedure should only read. `HEAD` isn't routed to an entrypoint,
because answering it would run the procedure for its side effects and then drop the body; it is served by
[static mounts](#static-mounts) only, and never on a path a `GET` entrypoint serves, where a mount would answer
something the `GET` doesn't. A path that only other methods serve answers `405` with an `Allow` header listing them.

### Route templates

A template starts with `/` and is a list of `/`-separated segments, at most 256 characters and 16 segments. Each
segment is either:

- a literal of one or more of `A-Z a-z 0-9 - . _ ~`, compared exactly;
- a `{param}` whose name matches `[A-Za-z_][A-Za-z0-9_]{0,63}`, unique within the template.

Nothing else is accepted: no empty segments, wildcards, regular expressions, `%` or text mixed with a `{param}` in one
segment (`400-46`). A trailing `/` is dropped, and `/` alone is the root.

Routes are tried from the most specific to the least: at the first segment where two templates differ, a literal beats
a parameter. `GET /shop/orders/latest` runs the `/orders/latest` entrypoint even when `/orders/{id}` also exists, so an
order whose `_id` is `latest` can't be reached through `/orders/{id}`. The only refusal is for two templates of the same
method that no request could tell apart, because they have literals and parameters at exactly the same positions, such
as `/orders/{id}` and `/orders/{orderId}` (`409-19`).

The request path is split on `/` before each segment is percent-decoded, so `%2F` stays inside a parameter value and
never starts a new segment. A trailing `/` on the request is ignored too.

### What the procedure gets

The procedure reads the request from the `args` module (`import args from "args"`):

```json
{
  "entrypointName": "getOrder",
  "method": "GET",
  "path": "/orders/o1",
  "pathParams": {"id": "o1"},
  "query": {"expand": "lines", "tag": ["a", "b"]},
  "headers": {"accept": "application/json", "x-request-id": "r-9"},
  "body": null,
  "remoteAddress": "203.0.113.7"
}
```

- `path` is the request path after the project, as it was sent, without the query.
- `pathParams` holds the decoded value of each `{param}`.
- `query`: a value is a string, a repeated key is an array of strings in order, and a key without `=` is `""`.
- `headers`: names are lower case, and a repeated header is joined with `", "`.
- `body` is `null` when the request has none. With a `Content-Type` of `application/json` or `*/*+json` it is the
  parsed JSON object or array, and a body that doesn't parse (a bare scalar such as `42` included) answers `400`
  without running the procedure. As on the wire protocol, a
  string shaped like a custom type (`"#geo(1,2)"`) parses as that type. A textual `Content-Type` (`text/*`,
  `application/x-www-form-urlencoded`, `application/xml` or `*/*+xml`) makes it a UTF-8 string, and one that isn't
  UTF-8 answers `400`. Any other `Content-Type` (`application/octet-stream`, `image/png`...) makes it a `Buffer` of the
  raw bytes. With no `Content-Type` it is a string when the bytes are valid UTF-8 and a `Buffer` otherwise.

### What the procedure returns

A result that is an object with an integer `status` from 100 to 599 is an envelope: `status` is the HTTP status,
`headers` (optional) are response headers and `body` is what is sent. Any other result is the body, sent with `200`, so
a document with `"status": "active"` isn't taken for an envelope.

```js
import db from "db";
import args from "args";
const saved = db.save(db.name, "orders", args.body);
return {status: 201, headers: {location: `/shop/orders/${saved._id}`}, body: saved};
```

- A body that is `null` or missing is sent empty. A string is sent as is with `Content-Type: text/plain; charset=utf-8`,
  a `Buffer` or `Uint8Array` as its raw bytes with `Content-Type: application/octet-stream`, and anything else as JSON
  with `Content-Type: application/json`, unless the envelope sets its own `Content-Type`. Other typed arrays
  (`Float32Array`...) are sent as JSON arrays of numbers.
- Envelope `headers` is an object whose values are strings, numbers or booleans, or a non-empty array of them for a
  header sent several times: `{"set-cookie": ["sid=abc; HttpOnly; Path=/", "theme=dark; Path=/"]}` writes one
  `set-cookie` line per value, in order. A name must be an HTTP token and a value must not hold control characters, and
  an empty array is refused, or the reply is `500`. `Content-Length`, `Transfer-Encoding`, `Connection` and
  `Keep-Alive` belong to the server and are dropped.
- A `1xx`, `204` or `304` status is sent without a body.
- A script that fails in any way (throws, times out, runs out of a budget, returns too much) answers `500` with
  `{"error":"Internal Server Error","runId":"..."}`, and so does an envelope the server can't send. The error message
  never reaches the caller: it goes to the server log line and to the run history under that `runId`, since failed
  `ENTRYPOINT` runs are recorded by default (`scriptRunHistoryFailureKinds`); an unsendable envelope is recorded with
  `errorName` `InvalidEnvelopeError`.

### Replies from the server

The replies the server writes itself have a JSON body, `{"error":"<reason>"}`:

| Code | When |
|---|---|
| `400` | A malformed request head, path or query, or a body that isn't valid JSON or UTF-8 |
| `404` | Unknown project, no route and no file, a disabled entrypoint or mount, or a definer who lost their rights. Middlewares selecting `UNROUTED` see the no-route `404` |
| `405` | The path matches only other methods. `Allow` lists them. Middlewares selecting `UNROUTED` see it |
| `408` | The head or the body took longer than `httpReadTimeoutMs` |
| `411` | The request has a `Transfer-Encoding`. Chunked bodies aren't supported, send a `Content-Length` |
| `413` | `Content-Length` is over `httpMaxRequestBytes` |
| `431` | The request head is over 16 KiB |
| `500` | The script failed, its envelope can't be sent, or the bound procedure is missing or disabled. Or a middleware failed closed: see [Middlewares](#middlewares) |
| `503` | `httpMaxConnections` connections are open, scripts are disabled, a script limit was reached (with `Retry-After: 1`), or the server is shutting down |

Runs share the script limits of [`RUN_SCRIPT`](#run_script): `maxConcurrentScriptsPerUser`, counted against the
definer, `maxConcurrentScriptsPerProject` and `maxConcurrentScripts`. Past them the request answers `503` with
`Retry-After: 1` and nothing ran. The body is read only once the run has a script slot. A request refused before that
(`404`, `405`, `413`, `503`) is answered without reading its body, and when it has one the connection is closed. A `404`
or `405` for a path no entrypoint or mount serves reaches the middlewares that select `UNROUTED` (see
[Middlewares](#middlewares)), and only then does it take a slot and read the body.

### Static mounts

A static mount serves a directory of the project's [file tree](#project-files) over HTTP, on the same listener as the
entrypoints. Mounts are managed with [`SAVE_STATIC_MOUNT`](#save_static_mount),
[`DELETE_STATIC_MOUNT`](#delete_static_mount) and [`LIST_STATIC_MOUNTS`](#list_static_mounts). Like entrypoints they
are public unless a middleware guards them: one whose `match.targets` lists `FILE` wraps the files it selects (see
[Middlewares](#middlewares)). The files and their caching are described in [files.md](files.md#static-sites).

```
GET /shop/app.js HTTP/1.1
Accept-Encoding: br, gzip

HTTP/1.1 200 OK
Content-Type: text/javascript; charset=utf-8
Content-Encoding: br
Content-Length: 1834
ETag: "117673399274242048"
Last-Modified: Thu, 26 Nov 2026 10:12:57 GMT
Cache-Control: no-cache
Accept-Ranges: bytes
Vary: Accept-Encoding
X-Content-Type-Options: nosniff
```

- **Routing.** An entrypoint that matches the method and path always wins. Otherwise a `GET` or `HEAD` goes to the
  mount with the longest `pathPrefix` covering the path, and the rest of the path, after the prefix, names a file inside
  its `directory`. Any other request keeps the entrypoint table's answer (`404`, or `405` with `Allow`), and so does a
  `HEAD` on a path a `GET` entrypoint serves, so `HEAD` never disagrees with `GET`.
- **Paths.** Segments are split on `/` before they're percent-decoded, so a `%2F` inside a segment, a `..`, a name the
  file grammar refuses or a path leaving `directory` answers `404`. So does a segment starting with `.` unless the mount
  has `serveHidden`.
- **Directories.** A directory requested without its trailing `/` answers `308` to the same path with it, query kept.
  With the `/` it serves the mount's `indexFile`, and `404` when that's turned off or missing.
- **Missing files.** A path that names nothing serves the mount's `fallbackFile` with `200` when it has one, and `404`
  otherwise.
- **Headers.** `Content-Type` comes from the file name's extension (`application/octet-stream` when unknown, text
  types with `charset=utf-8`). `ETag` is the file's version and `Last-Modified` the time of that change.
- **Revalidation.** `If-None-Match` (a list of tags or `*`) answers `304` when the file is still at that version, and
  `If-Modified-Since` when it hasn't changed since; `If-None-Match` wins when both are sent.
- **Ranges.** A single `bytes=` range answers `206` with `Content-Range`, a range that starts past the end `416` with
  `Content-Range: bytes */size`, and a range list, a malformed header or an `If-Range` naming another version the whole
  file with `200`.
- **Compression.** When `app.js.br` or `app.js.gz` sits beside `app.js` and `Accept-Encoding` allows it (`br` first,
  `q=0` refuses), that file is sent with `Content-Encoding`, the `Content-Type` of `app.js`, and its own `ETag`. The
  server never compresses anything itself.
- **Streaming.** A file is sent in 256 KiB windows, each read at the version the response started with. A file replaced,
  moved or deleted while it is being sent cuts the connection short of `Content-Length`, so a client sees a failed
  download, never a mix of two versions.
- **Busy.** A request that waits longer than `transactionLockTimeoutMs` for a project operation such as `DROP_PROJECT`,
  or longer than `httpReadTimeoutMs` for a file write, answers `503` with `Retry-After`.
- **Hosts.** With `httpHostProjects` (see [operations.md](operations.md#http-entrypoints)), a request whose `Host`
  header names a mapped host is routed inside that project from the root: `GET /app.js` with `Host: shop.example.com`
  is `GET /shop/app.js` for every other host. The host is compared case-insensitively, without its port or a trailing
  dot. It applies to entrypoints too.

### Middlewares

A middleware wraps the requests its `match` selects with a procedure of its own. `INGRESS` middlewares run
before the request's *target* and `EGRESS` ones run after it, each phase in its own order. They are managed with
[`SAVE_MIDDLEWARE`](#save_middleware), [`DELETE_MIDDLEWARE`](#delete_middleware) and
[`LIST_MIDDLEWARES`](#list_middlewares). The script side (the `middleware` module and what each run receives) is in
[simplejs.md](simplejs.md#http-middlewares).

```
request → INGRESS (order asc) → target → EGRESS (order asc) → response
              │ reject(...)          ↑
              └──────────────────────┘
```

The target is what answers the request when no ingress middleware rejects it, and `match.targets` picks the kinds a
middleware wraps. Without `targets` a middleware wraps entrypoints only.

| Target | When | What it answers |
|---|---|---|
| `ENTRYPOINT` | An enabled entrypoint matches the method and path | The procedure's reply |
| `FILE` | No entrypoint matched, and a [static mount](#static-mounts) covers a `GET` or `HEAD` | The file, its index or fallback, a `304`, `206` or `308`, or the mount's `404` |
| `UNROUTED` | Neither | The server's `404`, or `405` with `Allow` |

So CORS preflights to any route (`methods: ["OPTIONS"]` with `ENTRYPOINT` and `UNROUTED`), a guard on a directory of
static files (`FILE` with a `pathPrefix`), a custom not-found page (`UNROUTED`, egress) and an access log of every
request are all ordinary middlewares.

- **Deciding.** A middleware calls `next(changes)` to continue or `reject(status, body, headers)` to answer right away.
  An ingress `reject` skips the remaining ingress middlewares and the target. `reject` isn't only for errors: a cache
  hit answers `reject(200, cached)`.
- **Egress runs on every response the chain produced**: the target's reply, an ingress `reject`, and the `500` of a
  failed ingress run or target. An egress `reject` replaces the response and skips the remaining egress middlewares.
- **Static files.** A file is streamed, so an egress middleware sees `response.body` as `null` and the bytes never
  reach the script. Changing `status` or `headers` keeps the file. Replacing the body (`next({body})` or `reject`)
  drops it, and with it the file's `Content-Type`, `Content-Range`, `Content-Encoding`, `ETag`, `Last-Modified` and
  `Accept-Ranges`, which would describe a body no longer sent.
- **Ingress on a file or an unrouted path.** `next` changes to `headers`, `query` or `body` reach the later
  middlewares, but the server's own answer still reads the original request: the file lookup, `Range`,
  `If-None-Match` and `Accept-Encoding` aren't rewritten. Such a request has no `pathParams`.
- **What never reaches a middleware.** An unknown project's `404`, the framing errors (`400`, `408`, `411`, `413`,
  `431`), the `503` refusals of the connection and script limits, and an entrypoint whose definer lost their rights
  (its `404`). A file or unrouted request that no middleware selects is served as if there were none: no script slot,
  no body read.
- **Failing closed.** These answer `500` and run nothing further, egress included: a middleware that ends without
  calling `next` or `reject`, a wrapping middleware whose procedure is missing or disabled, one disabled because its
  definer lost its rights, and a project whose middleware definitions can't be read. That last one covers every target
  kind, static files included, since the unreadable middleware may be the one guarding them. A failed egress run
  answers its own `500`. A middleware saved with `enabled: false` is skipped instead.
- **Excluding.** An entrypoint excluded by name stays excluded under that name, so a different entrypoint saved later
  with the same name is excluded too. A `pathPrefix` exclusion also covers entrypoints saved under it later. Prefer
  excluding by name: it's the narrowest rule.
- **Identity and budgets.** Each middleware runs as its own definer. The chain takes one script slot, counted against
  the entrypoint's definer, the mount's definer for a file, or the first wrapping middleware's definer for an unrouted
  path. The entrypoint's timeout (`entrypointTimeoutMs` for a file or an unrouted path) is a deadline for the whole
  chain: no run starts after it, and a chain that reaches it answers `500`.

### Live entrypoints

An entrypoint saved with `"live": true` can answer with a stream of [server-sent events](https://html.spec.whatwg.org/multipage/server-sent-events.html) instead of one reply. Its
procedure imports `stream` from the `live` module and calls it with one or more queries. The server sends their results
right away, runs them again whenever the collections they read change, like [`LISTEN`](#listen), and sends the new
results when they differ. A browser reads it with `EventSource`; the script side is in
[simplejs.md](simplejs.md#live-entrypoints).

```js
import args from "args";
import { stream } from "live";
stream({
  collection: "orders",
  pipeline: [{type: "FILTER", operator: {fieldOperatorType: "EQUALS", field: "_id", value: args.pathParams.id}}]
});
```

```
GET /shop/orders/o-17/live HTTP/1.1
Accept: text/event-stream

HTTP/1.1 200 OK
Content-Type: text/event-stream; charset=utf-8
Cache-Control: no-cache
X-Accel-Buffering: no
Connection: close

retry: 4127

id: message.a3f5d91e
data: [{"_id":"o-17","status":"paid"}]

: keep-alive

id: message.b7c2f308
data: [{"_id":"o-17","status":"shipped"}]
```

- **Deciding.** Calling `stream()` is the decision: what the procedure returns afterwards is ignored. A procedure that
  never calls it answers like any entrypoint, so it can still `return {status: 401, body: ...}` to a caller it refuses.
- **Queries.** One query `{collection, pipeline, project}` sends its results as unnamed events (`message` for
  `EventSource`). An object of named queries, `{order: {...}, items: {...}}`, sends each one's results as events of
  that name. `pipeline` is that of `LISTEN` and `project` defaults to the entrypoint's project. A stream takes at most `maxLiveQueriesPerStream` queries (default `8`), and a name is 1-64 letters, digits, `_` or `-`
  (`end` is reserved).
- **Identity.** The queries run as the entrypoint's definer, who needs `READ` on every collection they read. A query the
  definer can't read, an invalid query, or first results over `liveMaxEventBytes` answer `500` and nothing streams.
- **Events.** Each event carries `data:`, the JSON array of results, and `id:`, the query's name and the hash of those
  results. Only the latest results of a query are sent: changes made while the client is still reading an older event
  collapse into one. A comment line (`: keep-alive`) is sent after `liveHeartbeatIntervalMs` without events (default 15 s).
- **Reconnecting.** The stream opens with `retry:`, `liveRetryMs` plus a random share of it, so clients cut off together
  don't come back together. `EventSource` reconnects on its own and sends `Last-Event-ID`; when the results of that
  query are still the same, its first event isn't sent again.
- **Headers.** `stream(query, {headers})` adds response headers, with the rules of an envelope's `headers`.
  `Content-Type` and `Cache-Control` belong to the stream.
- **Ending.** `stream(query, {while: query})` keeps the stream open while the `while` query finds something: when it
  comes back empty the stream ends. Each query is recomputed on its own, so the results of the change that empties it
  may arrive just before the `end` events or not at all. Use it for a condition outside the streamed data, such as a
  session, and let the client close the stream when the data itself says it is over. A stream also ends when a collection it
  reads or its project is dropped, when the definer can no longer read it, and on
  [`CLOSE_LIVE_STREAMS`](#close_live_streams). Before closing it sends one `end` event per query,
  `{"name": "...", "reason": "..."}`, so a client can call `close()` instead of reconnecting.
- **Closing without `end`.** After `liveStreamLifetimeMs` (default 1 h), when a result is over `liveMaxEventBytes`
  (default `1Mb`), when the client hasn't read for `clientWriteStallTimeoutMs`, and on shutdown, the connection closes
  without an event and the client reconnects. So does a stream whose entrypoint or procedure was saved again,
  disabled or deleted, or whose definer lost script `RUN`, found at the next heartbeat: the reconnect runs the new
  version or gets its `404`.
- **Limits.** A server keeps at most `maxLiveStreams` streams open (default `10000`, `0` turns live entrypoints off) and
  a project its `liveStreams` [quota](#set_project_quotas) (default `maxLiveStreamsPerProject`, `1000`). Past them the request answers `503` with `Retry-After`. The
  procedure holds a script slot only while it runs. Each stream keeps its HTTP connection, which counts against
  `httpMaxConnections`, and its queries count against `listenMaxRetainedBytes` but not against the `LISTEN`
  registration limits.
- **Middlewares** wrap a live entrypoint like any other. An egress middleware sees `response.body` as `null`; changing
  `status` or `headers` keeps the stream, and replacing the body drops it.
- **Watching.** [`GET_PROJECT_STATS`](#get_project_stats) counts a project's open streams per entrypoint, across the
  cluster, and the `mpp_live_streams` metric counts a node's.

### Connections

HTTP/1.1 connections are kept alive and serve one request at a time, in order. A connection closes when the client
sends `Connection: close`, after an HTTP/1.0 request, after a framing error (`400`, `408`, `411`, `413`, `431`), and
after `httpIdleTimeoutMs` (default 5 s) without a request. On shutdown the server stops accepting, closes idle
connections and lets the requests in flight finish.

### HTTPS

With `tlsEnabled=true` the listener speaks HTTPS only, with the same keystore and protocols as the client port (see
[TLS / secure connections](operations.md#tls--secure-connections)). A plaintext request on that port gets no reply.
ALPN offers only `http/1.1`. There are no extra keys to set.

## Users and permissions

A connection has to authenticate before anything else. Only `AUTHENTICATE`, `CLOSE_CONNECTION` and `SERVER_INFO` work
without it.

### `AUTHENTICATE`
```json
{"type":"AUTHENTICATE","username":"Alice","password":"secret"}
```
A wrong username or password is `401-3`, and an unknown user takes as long to answer as a known one. Failed attempts
are slowed down, never locked out:

- After `k` failures in a row for a username from one address, the next attempt for it from that address waits
  `authFailureDelayBaseMs * 2^(k-1)` ms (250ms, 500ms, 1s... up to `authFailureDelayMaxMs`, 30s by default). A success
  clears it.
- The `maxFailedAuthAttempts`-th failure on one connection (default `5`, `0` for none) answers `401-4` and closes the
  connection.
- With `authVerifierCacheEnabled=true` (the default) a repeated login with the same password skips the expensive
  password hash. The first login of each user after a restart still pays it, so clients that open many short
  connections should pool them.

### `CREATE_USER` (admin only)
```json
{
  "type": "CREATE_USER",
  "username": "bob",
  "password": "secret1234",
  "admin": false,
  "globalPermissions": ["CREATE_PROJECT"],
  "projectPermissions": {"ordersProject": "READ_WRITE"},
  "collectionPermissions": {"analyticsProject|events": "READ"},
  "scriptPermissions": {"ordersProject": "MANAGE"}
}
```
Every permission field is optional. `collectionPermissions` keys are `project|collection`, and `scriptPermissions`
values are `NONE`, `RUN` or `MANAGE`. See [Permission model](#permission-model). The password needs at least 8
characters; only the first admin's `defaultAdminPassword` is also checked against common passwords.

### `DELETE_USER` (admin only)
```json
{"type":"DELETE_USER","username":"bob"}
```
The last admin can't be deleted (`400-4`).

### `CHANGE_PERMISSIONS` (admin only)
Replaces all of the user's permissions. The last admin can't be demoted (`400-5`).
```json
{
  "type": "CHANGE_PERMISSIONS",
  "username": "bob",
  "admin": false,
  "globalPermissions": [],
  "projectPermissions": {"ordersProject": "READ"},
  "collectionPermissions": {},
  "scriptPermissions": {"ordersProject": "RUN"}
}
```

### `SET_PASSWORD`
| Field | Required | Notes |
|---|---|---|
| `username` | yes | The user whose password changes |
| `newPassword` | yes | At least 8 characters |
| `currentPassword` | when changing your own password as a non-admin | A wrong one is `400-6` |

```json
{"type":"SET_PASSWORD","username":"Alice","currentPassword":"old_pass","newPassword":"new_pass_1234"}
{"type":"SET_PASSWORD","username":"Alice","newPassword":"new_pass_1234"}
```
An admin can change anyone's password without `currentPassword`. A non-admin changing someone else's gets `403-1`,
whether or not that user exists.

A change signs the user out everywhere else: their other connections get `401-1` until they authenticate again. The
connection that changed its own password stays signed in, and when an admin changes someone's password every
connection of that user is signed out. In a cluster the other nodes do the same.

### `SET_PROJECT_OWNERS` (admin only)
Replaces the owners of a project. Every user must exist.
```json
{"type":"SET_PROJECT_OWNERS","project":"my_project","owners":["Alice","bob"]}
```

### `GET_PROJECT_STATS`
Returns memory use, totals, and a breakdown per project and collection.
```json
{"type":"GET_PROJECT_STATS"}
```
```json
{"type":"GET_PROJECT_STATS","status":"OK","stats":{
  "memory":{"heapUsedBytes":123456789,"heapMaxBytes":6442450944,"heapCommittedBytes":268435456,
    "userCacheBytes":2097152,"residentTombstoneBytes":0,"cacheMaxBytes":536870912,
    "cachingDisabled":false,"cacheUnlimited":false,
    "adminMetadataCache":{"procedureBytes":18432,"procedureEntryCount":6,"triggerBytes":2048,"triggerEntryCount":2,
      "schemaBytes":4096,"schemaEntryCount":1,"scheduleBytes":1024,"scheduleEntryCount":1,"entrypointBytes":3072,
      "entrypointEntryCount":4,"middlewareBytes":512,"middlewareEntryCount":1,"missEntryCount":3}},
  "inDoubtTransactions":{"count":0,"ids":[]},
  "triggers":{"enabled":true,"fired":128,"failed":0,"dropped":0,"queued":0,"retried":0,"deadLettered":0,
    "runLogEnabled":true,"beforeApplied":310,"beforeReplaced":120,"beforeRejected":4,"beforeFailed":0,"recordedRunCount":0},
  "schedules":{"enabled":true,"registered":1,"fired":24,"failed":0,"skipped":0,"dropped":0,"queued":0},
  "scripts":{"routingEnabled":true,"running":2,"capacity":16,"available":14,"refused":0,
    "capacityPerUser":32,"capacityPerProject":48,"refusedPerUser":0,"refusedPerProject":0,"waited":7,"forwarded":118,"forwardFallbacks":3,
    "outcomeUnknown":0,"localityWeight":50,"localityPreferred":47,"cancelled":1,"compiledCacheEntryCount":9,
    "historyRecorded":152,"historyDropped":0,"historyQueued":0},
  "background":{"indexQueued":0,"maintenanceQueued":0},
  "liveStreams":{"open":40,"capacity":10000,"refused":0},
  "totals":{"userCount":3,"projectCount":1,"collectionCount":2,"indexCount":1,"pageCount":4,
    "documentCount":5000,"sizeBytes":2560000},
  "projects":[{"name":"my_project","collectionCount":2,"indexCount":1,"pageCount":4,"documentCount":5000,"sizeBytes":2560000,
    "collections":[{"name":"my_coll","indexCount":1,"indexes":["email"],"uniqueIndexes":["email"],"textIndexes":[],"pageCount":2,"documentCount":3000,
      "sizeBytes":1536000}],
    "files":{"entryCount":12,"sizeBytes":48211},
    "liveStreams":{"open":52,"entrypoints":[{"name":"orderStatus","open":52}]}}]}}
```
For an admin or one of the project's owners, each project also carries `quotas`: every
[project quota](#set_project_quotas) with its `limit`, `unlimited`, `overridden` and `used`, where `used` counts what
the quota limits (on this node for the runtime ones) and is left out when it couldn't be read. Other users don't get the
section, since `used` covers the whole project (every collection, file and service), not only what they can read.

The node-wide sections describe the node that answered, and their counters start at zero with the server:

| Field | Meaning |
|---|---|
| `memory.heapUsedBytes`, `memory.heapMaxBytes`, `memory.heapCommittedBytes` | The JVM's heap |
| `memory.userCacheBytes` | The cache size `cacheMaxBytes` is enforced against |
| `memory.cacheMaxBytes` | The limit in bytes, with `auto` resolved. `cacheUnlimited` is `true` when the key is `0`, `cachingDisabled` when it is `-1` |
| `memory.residentTombstoneBytes` | Delete markers held in memory |
| `memory.adminMetadataCache` | Bytes and number of entries of each kind of cached definition (`procedureBytes`, `procedureEntryCount` and so on), and the "not found" answers kept (`missEntryCount`) |
| `inDoubtTransactions` | How many distributed transactions are prepared here and unresolved, and their `ids` |
| `triggers.enabled`, `triggers.runLogEnabled` | `triggersEnabled` and `triggerRunLogEnabled` |
| `triggers.fired`, `failed`, `retried`, `deadLettered`, `dropped` | After trigger runs dispatched, failed, tried again, set aside after their last attempt, and dropped by a full queue |
| `triggers.queued`, `triggers.recordedRunCount` | Runs waiting in the queue, and runs recorded on disk, dead-lettered ones included |
| `triggers.beforeApplied`, `beforeReplaced`, `beforeRejected`, `beforeFailed` | Documents the before triggers let through, documents they replaced, writes they rejected, and writes refused because one failed (a timeout, a budget, a missing procedure) |
| `schedules.enabled`, `schedules.registered`, `schedules.queued` | `schedulesEnabled`, the schedules this node knows, and the due runs waiting |
| `schedules.fired`, `failed`, `skipped`, `dropped` | Scheduled runs dispatched, failed, skipped and dropped by a full queue |
| `scripts.running`, `capacity`, `available` | Scripts running, `maxConcurrentScripts` and its free slots |
| `scripts.capacityPerUser`, `capacityPerProject` | `maxConcurrentScriptsPerUser` and `maxConcurrentScriptsPerProject` |
| `scripts.refused`, `refusedPerUser`, `refusedPerProject`, `waited` | Runs refused by each of the three limits, and runs that waited for a slot and got it |
| `scripts.routingEnabled`, `localityWeight` | `scriptRoutingEnabled` and `scriptLocalityWeight` |
| `scripts.forwarded`, `forwardFallbacks`, `outcomeUnknown`, `localityPreferred` | Runs sent to another node, runs kept here because that node couldn't be reached, runs whose node never reported back (`503-7`), and placements that locality decided against load |
| `scripts.cancelled`, `scripts.compiledCacheEntryCount` | Runs cancelled, and compiled scripts cached |
| `scripts.historyRecorded`, `historyDropped`, `historyQueued` | `script_runs` rows written, lost and waiting |
| `background.indexQueued`, `background.maintenanceQueued` | Writes waiting for their index update, and maintenance tasks waiting |

A collection's `indexes` lists its field indexes and `textIndexes` the fields with a text index; `indexCount` counts
both.

Any authenticated user can send it, and the answer only covers what they can see. An admin gets everything. Anyone
else gets the projects [`LIST_PROJECTS`](#list_projects) shows them, the collections in them they own or can read,
and `totals` over that, without `userCount`. The node-wide sections (`memory`, `inDoubtTransactions`, `triggers`,
`schedules`, `scripts`, `background`, `liveStreams`) are for admins only. A project's `files` (`{"entryCount","sizeBytes"}`, its [project
files](#project-files), with `"unreadable":true` when they couldn't be counted) appears
only for a caller who can read them: an admin, an owner, or `READ` on the project.

The node-wide `liveStreams` counts this node's open [live streams](#live-entrypoints), `maxLiveStreams` as `capacity`,
and the streams refused since startup. A project's `liveStreams` counts its open streams on every node of the cluster,
per entrypoint, and appears only for an admin, an owner, or script `MANAGE` on the project. A node that doesn't answer is
left out of the count.

### Snapshots (`START_SNAPSHOT`, `READ_SNAPSHOT`, `RELEASE_SNAPSHOT`)

A snapshot is a consistent view of a project that stays readable while writes go on. It's what
[`--dump`](../README.md#client-shell-exec-dumprestore-uploaddownload-mcp) uses. Any client may send these, but the
[client libraries](../README.md#client-libraries) don't expose them.

`START_SNAPSHOT` needs `READ` on the project and covers the collections the user can read (all of them, or those in
`collections`). It waits at most `transactionLockTimeoutMs` for a point between transactions and answers `409-5`
past it, or `503-18` when a committed transaction is still being applied.
```json
{"type":"START_SNAPSHOT","project":"shop","collections":["orders","customers"]}
{"type":"START_SNAPSHOT","status":"OK","message":"Ok","errorCode":null,"snapshotId":"6f1c0d2e-4b7a-4c1e-9f3a-2d5e8b7c6a10","collections":["customers","orders"]}
```
`READ_SNAPSHOT` pages one collection in `_id` order, `limit` (1 to 100000) ids at a time, starting after the `_id` in
`after` (`null` for the first page). A page can hold fewer documents than `limit` while `done` is `false`; the next page
starts after `next`, so send it as `after`.
```json
{"type":"READ_SNAPSHOT","project":"shop","collection":"orders","snapshotId":"6f1c0d2e-4b7a-4c1e-9f3a-2d5e8b7c6a10","after":null,"limit":1000}
{"type":"READ_SNAPSHOT","status":"OK","message":"Ok","errorCode":null,"documents":[{"_id":"o-1","total":12}],"next":"o-1","done":false}
{"type":"RELEASE_SNAPSHOT","project":"shop","snapshotId":"6f1c0d2e-4b7a-4c1e-9f3a-2d5e8b7c6a10"}
```
- A snapshot belongs to the connection that opened it. Another connection's id answers `404-13`.
- It's released by `RELEASE_SNAPSHOT`, by closing the connection, by not reading it for `snapshotIdleTimeoutMs`
  (default `300000`) and by a restart.
- At most `maxSnapshots` (default `4`) can be open on a node. One more answers `503-22`.
- It's aborted when the old versions it keeps pass `snapshotMaxBytes` (default `1Gb`), or when one of its collections is
  dropped or has its primary-key index rebuilt. Its reads then answer `409-17` until it's released. Writes are never
  affected.
- In a cluster a snapshot only exists on the node the client is connected to.

### `SERVER_INFO`
Says which build a client is talking to and whether the node is ready. It takes no fields, works before
authentication and keeps answering while the server shuts down, so a load balancer or health check can use it without
a password.
```json
{"type":"SERVER_INFO"}
```
How much comes back depends on who asks:

- Anyone gets `state`:
  ```json
  {"type":"SERVER_INFO","status":"OK","message":"Ok","server":{"state":"READY"}}
  ```
- An authenticated user also gets `version` (`dev` when not run from a packaged jar), `protocolVersion`,
  `storageFormatVersion` (see [docs/compatibility.md](compatibility.md)), `startedAt` and `uptimeMs`, and `http`
  while the [HTTP listener](#http-entrypoints) is on (`httpPort` isn't `0`): its `port` and whether it speaks TLS (`tlsEnabled`),
  which is where a project's entrypoints and static mounts answer, at `http(s)://<host>:<port>/<project>`. It is the
  port the server listens on, so a proxy or a container's port mapping in front of it can move it.
  ```json
  {"type":"SERVER_INFO","status":"OK","message":"Ok","server":{"state":"READY","version":"0.1.0",
    "protocolVersion":1,"storageFormatVersion":1,"startedAt":1762790400000,"uptimeMs":5231,
    "http":{"port":8990,"tlsEnabled":false}}}
  ```
- An admin also gets `node`: `clusterEnabled`, `syncWrites` and `tlsEnabled`, plus `nodeId`, `aliveMemberCount` and
  `expectedSize` when clustering is on.
  ```json
  {"type":"SERVER_INFO","status":"OK","message":"Ok","server":{"state":"READY","version":"0.1.0",
    "protocolVersion":1,"storageFormatVersion":1,"startedAt":1762790400000,"uptimeMs":5231,
    "http":{"port":8990,"tlsEnabled":false},
    "node":{"clusterEnabled":true,"nodeId":"n1","aliveMemberCount":3,"expectedSize":3,"syncWrites":true,"tlsEnabled":false}}}
  ```

| `state` | Meaning |
|---|---|
| `READY` | Serving requests |
| `SYNCING` | A cluster node that hasn't finished its first sync; admin changes answer `503-5` until it has |
| `SHUTTING_DOWN` | Stopping; every other request answers `503-13` |

`SERVER_INFO` always describes the node it was sent to and is allowed inside a transaction.

### `LIST_USERS` (admin only)
Returns the users and their permissions, never their password hashes. `pipeline` is optional and works as in
`AGGREGATE`.
```json
{"type":"LIST_USERS"}
{
  "type": "LIST_USERS",
  "pipeline": [
    {"type":"FILTER","operator":{"fieldOperatorType":"EQUALS","field":"admin","value":true}},
    {"type":"SORT","field":"_id","ascending":true}
  ]
}
```
Each user has `_id` (the username), `admin`, `globalPermissions`, `projectPermissions`, `collectionPermissions`,
`scriptPermissions` and `ownedProjects`, so for example a `FILTER` on `ownedProjects CONTAINS "myproject"` finds the
owners of a project. No match answers `404-5`.

## Permission model

| Permission | Grants |
|---|---|
| `admin` flag | Everything |
| Project ownership | Everything in that project, including dropping it |
| `globalPermissions` | `CREATE_PROJECT`, the right to create projects. `DROP_PROJECT` is accepted too, and the first admin has it, but it grants nothing: dropping needs admin or ownership |
| `projectPermissions` | `READ` or `READ_WRITE` on every collection of a project |
| `collectionPermissions` | `READ` or `READ_WRITE` on one `project\|collection` |
| `scriptPermissions` | Per project: `NONE`, `RUN` or `MANAGE` |

Ownership wins over the data grants. A `collectionPermissions` entry replaces the project grant for that collection,
so it can widen it or narrow it: a project `READ_WRITE` with a `READ` entry for one collection leaves that collection
read-only. A collection without its own entry uses the project grant. `READ_WRITE` includes `READ`. There's no way to
deny reads on a single collection.

| Needs | Operations |
|---|---|
| `READ` | `FIND_BY_ID`, `AGGREGATE`, `LIST_COLLECTIONS`, `GET_SCHEMA`, `LISTEN`, `LIST_PROCEDURES`, `LIST_TRIGGERS`, `LIST_SCHEDULES`, `LIST_ENTRYPOINTS`, `LIST_MIDDLEWARES`, `LIST_STATIC_MOUNTS`, `LIST_RESOURCES`, `START_SNAPSHOT`, `READ_FILE`, `STAT_FILE`, `LIST_FILES` (the file reads take the project grant only) |
| `READ_WRITE` | `SAVE`, `BULK_SAVE`, `DELETE`, `CREATE_COLLECTION`, `DROP_COLLECTION`, `CREATE_INDEX`, `DROP_INDEX`, `REINDEX`, `SAVE_SCHEMA`, `DELETE_SCHEMA`, `WRITE_FILE`, `DELETE_FILE`, `MOVE_FILE`, `MAKE_DIRECTORY` (the file writes take the project grant only) |
| Admin or ownership | `DROP_PROJECT`, `SET_PROJECT_QUOTAS` |
| Admin only | `SAVE_SHARED_MODULE`, `DELETE_SHARED_MODULE`, and the other operations marked admin only |
| Any authenticated user | `LIST_PROJECTS`, `GET_PROJECT_STATS`, `LIST_SHARED_MODULES` (all filtered to what the user can see), `START_TRANSACTION`, `COMMIT_TRANSACTION`, `ROLLBACK_TRANSACTION`, `SET_PASSWORD` for their own password, the `DEBUG_*` operations on a session their connection attached (each also re-checks `MANAGE`) |

A `JOIN` also needs `READ` on the joined collection, and a pipeline with a script operator also needs script `RUN`.
Inside a transaction every operation is checked on its own, so a `READ` user can open one but not write in it. Because
`CREATE_COLLECTION` needs `READ_WRITE` on the name it creates, a `READ` entry for a collection that doesn't exist yet
also stops the user from creating it.

`scriptPermissions` levels:

| Level | Allows |
|---|---|
| `NONE` (or missing) | Nothing |
| `RUN` | [`RUN_SCRIPT`](#run_script), [`CALL_PROCEDURE`](#call_procedure) and script operators, in a pipeline, in the `condition` of a `SAVE` or `DELETE` and in the `set` of a `SAVE` |
| `MANAGE` | Everything `RUN` allows, plus [`SAVE_PROCEDURE`](#save_procedure), [`DELETE_PROCEDURE`](#delete_procedure), [`SAVE_TRIGGER`](#save_trigger), [`DELETE_TRIGGER`](#delete_trigger), [`TEST_TRIGGER`](#test_trigger), [`SAVE_SCHEDULE`](#save_schedule), [`DELETE_SCHEDULE`](#delete_schedule), [`SAVE_ENTRYPOINT`](#save_entrypoint), [`DELETE_ENTRYPOINT`](#delete_entrypoint), [`SAVE_MIDDLEWARE`](#save_middleware), [`DELETE_MIDDLEWARE`](#delete_middleware), [`SAVE_STATIC_MOUNT`](#save_static_mount), [`DELETE_STATIC_MOUNT`](#delete_static_mount), [`SAVE_RESOURCE`](#save_resource), [`DELETE_RESOURCE`](#delete_resource) and [`DEBUG_ATTACH`](#debug_attach). The trigger operations also need `READ_WRITE` on the collection |

Admins and owners have `MANAGE` on the projects they reach. `true` is read as `RUN` and `false` as `NONE`; any other
value is `400-1`.

Saving code is its own level, separate from `READ_WRITE`, because triggers, schedules and entrypoints run with
their definer's permissions (a static mount runs no code, but it publishes files to anyone who can reach `httpPort`), and a procedure runs with the permissions of whoever calls it, admins included. Starting
a script doesn't grant anything by itself either: every operation it sends is checked against the caller's data grants.
Triggers, schedules and entrypoints are the exception, they run as their definer.

## Fault injection (testing and debugging only)

These three operations are not for applications. They let the test suites stop a node at an exact point inside the
engine (pause there, crash there, drop one reply to a peer, or fail one `fsync`) to reproduce failures that only happen
between two steps. They only work when the server was started with `faultInjectionEnabled=true`, and answer `403-3`
otherwise. All three are admin only, act on the node you're connected to and are refused inside a transaction.

A fault is armed at a named point and fires once, the first time a thread reaches that point with a matching subject.
The subject is `<project>|<collection>` except where the table says otherwise.

| Point | Fires when |
|---|---|
| `WRITE_OWNERSHIP_RECHECKED` | A clustered write confirmed this node owns the collection and hasn't applied yet |
| `WRITE_OWNER_PROBED` | Same place as `WRITE_OWNERSHIP_RECHECKED`, kept separate to find a collection's owner without releasing a parked write |
| `DELETE_TOMBSTONE_RESERVED` | A clustered delete wrote its tombstone and hasn't deleted the document yet |
| `ANTI_ENTROPY_SNAPSHOTTED` | An anti-entropy round took its snapshot and hasn't sent its digest yet |
| `REPLICATED_APPLY_LOCKED` | A replica locked the collection for a replicated write and hasn't applied it yet |
| `REPLICATED_TOMBSTONES_APPENDED` | A replica wrote a replicated delete batch's tombstones and hasn't deleted the documents yet |
| `PK_INDEX_REPLACED` | A `REINDEX` with `primaryKey` wrote the new primary-key index and hasn't rebuilt the rest yet |
| `INDEX_BATCH_FLUSHED` | A background index batch wrote the first of several index logs and not the others |
| `TEXT_INDEX_RUN_WRITTEN` | A text index build too large for its memory share wrote a sorted run and hasn't merged the runs yet |
| `PAGE_COPY_APPENDED` | An update logged its record and hasn't written the pages yet |
| `PK_ROW_COMMITTED` | An update or delete wrote everything its logged record describes |
| `WAL_REWRITE_BEGUN` | A page rewrite logged its start and hasn't rewritten the page yet |
| `PAGE_VACUUM_RENAMED` | A page rewrite moved the new page into place and hasn't recorded the moved documents yet |
| `WAL_APPENDED` | A write appended its record to the write-ahead log and hasn't written the pages yet |
| `WAL_CHECKPOINT_FORCED` | A checkpoint synced the pages and hasn't rewritten the log yet |
| `WAL_GROUP_APPENDED` | A group of writes appended its records and hasn't synced them yet |
| `WAL_GROUP_FORCED` | A group of writes synced its records and hasn't finished applying them |
| `GROUP_RUNS_STAGED` | A group of writes recorded its trigger runs and hasn't written anything else yet |
| `PEER_REPLY` | A node applied a peer's request and hasn't replied. Subject: the request type, like `COMMIT_TX` |
| `FILE_FORCED` | A file or directory is about to be synced. Subject: the file name, like `orders.wal`, or a directory name ending in `/` |

| Action | Effect |
|---|---|
| `PAUSE` | Parks the thread until `RELEASE_FAULT`, for at most 120 seconds |
| `HALT` | Kills the process at that point with exit status `137`, like `kill -9` |
| `DROP` | Skips the reply (`PEER_REPLY` only) |
| `FAIL` | Makes the sync fail like a failed `fsync` (`FILE_FORCED` only) |

### `ARM_FAULT` (admin only, testing only)
`match` is optional, and without it any subject fires. Arming an armed point releases the previous arm first.
```json
{"type":"ARM_FAULT","point":"PEER_REPLY","action":"DROP","match":"COMMIT_TX"}
{"type":"ARM_FAULT","point":"FILE_FORCED","action":"FAIL","match":"orders.wal"}
```

### `AWAIT_FAULT` (admin only, testing only)
Waits until the armed point has fired, up to `timeoutMs` (1-120000). Answers `408-3` if it didn't, or if the point isn't
armed.
```json
{"type":"AWAIT_FAULT","point":"WRITE_OWNERSHIP_RECHECKED","timeoutMs":30000}
```

### `RELEASE_FAULT` (admin only, testing only)
Lets a paused thread go and disarms the point. Without `point` it does that for every point.
```json
{"type":"RELEASE_FAULT","point":"WRITE_OWNERSHIP_RECHECKED"}
```

Errors: `403-3` fault injection is off, `403-1` not an admin, `400-1` an unknown point or action, `DROP` or `FAIL` on the
wrong point, or a `timeoutMs` out of range, `408-3` the point wasn't reached in time.

## Error codes

Every error reply has an `errorCode`. The `message` may add details, like the offending id or field, to the text below.
Retryable codes are the ones a client may resend on its own (see [Retrying](#retrying)).

| Code | `status` | Retryable | Meaning |
|---|---|---|---|
| `400-1` | `ERROR` |  | The request failed validation; the message says why |
| `400-2` | `ERROR` |  | Document size exceeds `maxDocumentBytes` |
| `400-3` | `ERROR` |  | Duplicate `_id` in a `BULK_SAVE` |
| `400-4` | `ERROR` |  | Cannot delete the last admin user |
| `400-5` | `ERROR` |  | Cannot demote the last admin user |
| `400-6` | `ERROR` |  | Current password is incorrect |
| `400-7` | `ERROR` |  | Document doesn't comply with the collection schema |
| `400-8` | `ERROR` |  | The JSON schema isn't valid or uses an unsupported keyword |
| `400-9` | `ERROR` |  | Script failed: it threw or didn't parse |
| `400-10` | `ERROR` |  | Script source is too big |
| `400-11` | `ERROR` |  | Script exceeded its instruction or depth budget |
| `400-12` | `ERROR` |  | Script exceeded its memory budget |
| `400-13` | `ERROR` |  | The procedure or service source doesn't parse |
| `400-14` | `ERROR` |  | The trigger definition isn't valid, or a trigger still uses the procedure |
| `400-15` | `ERROR` |  | Script result is too big |
| `400-16` | `ERROR` |  | The schedule definition isn't valid, or a schedule still uses the procedure |
| `400-17` | `ERROR` |  | The project has the maximum number of schedules |
| `400-18` | `ERROR` |  | A script source imports a `procedures/<name>` or `shared/<name>` that doesn't exist, is disabled or isn't shared with the project |
| `400-19` | `ERROR` |  | Script operators aren't allowed in a `LISTEN` |
| `400-20` | `ERROR` |  | The script's result promise never settled |
| `400-21` | `ERROR` |  | A before trigger rejected the write |
| `400-22` | `ERROR` |  | The request line is too big; sent as a `CLOSE_CONNECTION` frame, then the connection is closed |
| `400-23` | `ERROR` |  | Schema validation ran out of its step budget |
| `400-24` | `ERROR` |  | The schema is too complex once its `$ref`s are followed |
| `400-25` | `ERROR` |  | Too many listens on the connection or the server |
| `400-26` | `ERROR` |  | The transaction would pass `transactionMaxOperations` or `transactionMaxBytes`; the transaction stays usable |
| `400-27` | `ERROR` |  | The filter or `MAP` has more operands than `maxFilterOperands` |
| `400-28` | `ERROR` |  | A `MAP` value or a `JOIN` array exceeds `maxDocumentBytes` |
| `400-29` | `ERROR` |  | The schedule timeout exceeds `scheduleMaxTimeoutMs` |
| `400-30` | `ERROR` |  | A script array exceeds `scriptMaxArrayLength` |
| `400-31` | `ERROR` |  | A schema regular expression exceeds `schemaMaxPatternLength` |
| `400-32` | `ERROR` |  | The collection has the maximum number of triggers |
| `400-33` | `ERROR` |  | The user has the maximum number of schedules |
| `400-34` | `ERROR` |  | The project has the maximum number of procedures |
| `400-35` | `ERROR` |  | The schedule fires more often than `scheduleMinIntervalMs` allows |
| `400-36` | `ERROR` |  | The aggregation built more than `aggregateMaxResultBytes` |
| `400-37` | `ERROR` |  | The `LISTEN` request exceeds `listenMaxRequestBytes` |
| `400-38` | `ERROR` |  | The user already has `maxListensPerUser` listens |
| `400-39` | `ERROR` |  | The schema has more than `maxPatternsPerSchema` regular expressions |
| `400-40` | `ERROR` |  | The project has the maximum number of collections |
| `400-41` | `ERROR` |  | The server has the maximum number of projects |
| `400-42` | `ERROR` |  | The collection has the maximum number of indexes |
| `400-43` | `ERROR` |  | The request isn't valid (not JSON, unknown `type`, too dense, too deep, a bad value or field); the connection stays open |
| `400-44` | `ERROR` |  | The delete condition matches more than `deleteMaxMatches` documents; nothing was deleted |
| `400-45` | `ERROR` |  | The update condition matches more than `updateMaxMatches` documents; nothing was written |
| `400-46` | `ERROR` |  | The entrypoint definition isn't valid, or an entrypoint still uses the procedure |
| `400-47` | `ERROR` |  | The project has the maximum number of entrypoints |
| `400-48` | `ERROR` |  | The entrypoint timeout exceeds `entrypointMaxTimeoutMs` |
| `400-49` | `ERROR` |  | The middleware definition isn't valid, or a middleware still uses the procedure |
| `400-50` | `ERROR` |  | The project has the maximum number of middlewares |
| `400-51` | `ERROR` |  | A file path isn't valid, climbs above the project's root, or moves a directory into itself |
| `400-52` | `ERROR` |  | File content or its encoding isn't valid, or the bytes read aren't UTF-8 |
| `400-53` | `ERROR` |  | The static mount's `pathPrefix`, `directory`, `indexFile`, `fallbackFile` or `cacheControl` isn't valid |
| `400-54` | `ERROR` |  | The project has the maximum number of static mounts |
| `400-55` | `ERROR` |  | A debug expression threw or did not parse; the message is `Name: message` |
| `400-56` | `ERROR` |  | The shared module gives both or neither of `projects` and `allProjects`, or imports a procedure, the `script` module or a computed name |
| `400-57` | `ERROR` |  | The server has the maximum number of shared modules (`maxSharedModules`) |
| `400-58` | `ERROR` |  | The resource definition is not valid |
| `400-59` | `ERROR` |  | The project has the maximum number of resources (`maxResourcesPerProject`) |
| `400-60` | `ERROR` |  | The `set` of a `SAVE` can't be applied to a matching document, for example because a field it adds to is text. The message names the document and the field, and nothing was written |
| `400-61` | `ERROR` |  | A `REGEX` pattern doesn't compile, its `flags` aren't some of `i`, `m`, `s` once each, it is longer than `filterMaxPatternLength`, or a `TEXT` query has no words. The message says which |
| `400-62` | `ERROR` |  | A `REGEX` filter took more than `filterRegexStepBudget` steps on one value, or recursed deeper than the stack allows, as a backtracking pattern like `^(.*)(.*)(.*)y` does on a long value |
| `400-63` | `ERROR` |  | A project quota is unknown, not a whole number, negative, or below the lowest value its configuration key accepts |
| `401-1` | `UNAUTHENTICATED` |  | Must authenticate first |
| `401-2` | `UNAUTHENTICATED` |  | User no longer exists |
| `401-3` | `ERROR` |  | Wrong username or password |
| `401-4` | `UNAUTHENTICATED` |  | Too many failed logins on this connection; the connection is closed |
| `403-1` | `FORBIDDEN` |  | No permission |
| `403-2` | `FORBIDDEN` |  | Scripts are disabled on this server |
| `403-3` | `FORBIDDEN` |  | Fault injection is disabled on this server |
| `403-4` | `FORBIDDEN` |  | The procedure is used by another user's trigger, schedule, entrypoint, middleware or service |
| `403-5` | `FORBIDDEN` |  | The trigger, schedule, entrypoint, middleware, static mount or service belongs to another user |
| `403-6` | `FORBIDDEN` |  | `includeSource`, `includeArgs` or `includeValues` needs script `MANAGE` |
| `403-7` | `FORBIDDEN` |  | `scriptDebugEnabled` is off |
| `403-8` | `FORBIDDEN` |  | Only an admin may set a project quota above the server default |
| `403-9` | `FORBIDDEN` |  | Schedules are disabled on this server |
| `404-1` | `NOT_FOUND` |  | User not found |
| `404-2` | `NOT_FOUND` |  | Document not found |
| `404-3` | `NOT_FOUND` |  | No results |
| `404-4` | `NOT_FOUND` |  | Project not found |
| `404-5` | `NOT_FOUND` |  | No users found |
| `404-6` | `NOT_FOUND` |  | No index on that field |
| `404-7` | `NOT_FOUND` |  | Listen not found |
| `404-8` | `NOT_FOUND` |  | Procedure not found or disabled |
| `404-9` | `NOT_FOUND` |  | Trigger not found |
| `404-11` | `NOT_FOUND` |  | Collection not found (a clustered node answers `503-10` instead) |
| `404-12` | `NOT_FOUND` |  | The collection has no schema |
| `404-13` | `NOT_FOUND` |  | Snapshot not found: released, expired or another connection's |
| `404-14` | `NOT_FOUND` |  | No such file or directory, or a missing parent directory |
| `404-15` | `NOT_FOUND` |  | No debug session with that id on this connection |
| `404-16` | `NOT_FOUND` |  | No resource with that name in the project (`DELETE_RESOURCE`) |
| `408-1` | `ERROR` |  | Script exceeded its time budget |
| `408-2` | `ERROR` |  | Script was cancelled |
| `408-3` | `ERROR` |  | The armed fault point wasn't reached in time |
| `408-4` | `ERROR` |  | Didn't authenticate within `authTimeoutMs`; sent as a `CLOSE_CONNECTION` frame, then the connection is closed |
| `408-5` | `ERROR` |  | The transaction was rolled back after `transactionMaxAgeMs`; answered once, to the next request |
| `408-6` | `ERROR` |  | The aggregation exceeded `aggregateTimeoutMs` |
| `409-1` | `ERROR` |  | User already exists |
| `409-2` | `ERROR` |  | Project already exists |
| `409-3` | `ERROR` |  | A transaction is already open on this connection |
| `409-4` | `ERROR` |  | No transaction is open on this connection |
| `409-5` | `ERROR` |  | Couldn't lock the collection in time; the transaction is aborted |
| `409-6` | `ERROR` |  | Not allowed while a transaction is open |
| `409-7` | `ERROR` |  | Transaction aborted: a participant couldn't prepare |
| `409-8` | `ERROR` |  | The procedure, trigger, schedule, entrypoint, middleware or resource was changed by someone else (`ifVersion`) |
| `409-9` | `ERROR` |  | The transaction was aborted and must be rolled back |
| `409-10` | `ERROR` |  | The commit was decided but part of it didn't apply; the server finishes it. Never roll back or resend its writes |
| `409-11` | `ERROR` |  | A name that differs only by case already exists |
| `409-12` | `ERROR` |  | A previous transaction on this connection is still being resolved; retry once it finishes |
| `409-13` | `ERROR` |  | A participant lost this transaction's writes; roll back and start over |
| `409-14` | `ERROR` |  | The transaction already committed on its owner and can't be rolled back |
| `409-15` | `ERROR` |  | The primary-key index can't be rebuilt from the page files |
| `409-16` | `ERROR` |  | The transaction was rolled back after `transactionIdleTimeoutMs`; answered once, to the next request |
| `409-17` | `ERROR` |  | The snapshot was aborted; the message says why |
| `409-18` | `ERROR` |  | A document with this `_id` already exists (`failOnUpdate` on a `SAVE` or `BULK_SAVE`) |
| `409-19` | `ERROR` |  | Another entrypoint of the project already serves the same method and path shape |
| `409-20` | `ERROR` |  | The file or directory already exists |
| `409-21` | `ERROR` |  | A directory where a file is expected, or a file where a directory is |
| `409-22` | `ERROR` |  | The directory isn't empty |
| `409-23` | `ERROR` |  | The file isn't at the `ifVersion` the write named |
| `409-24` | `ERROR` |  | Another static mount of the project already serves this path prefix |
| `409-25` | `ERROR` |  | The run is not paused in this debug session, or a frame or variables id outlived its pause |
| `409-26` | `ERROR` |  | Another document already has this value in a [unique index](#create_index); the message names the index, the refused document and the one it collides with |
| `410-1` | `NOT_FOUND` |  | The listen ended; pushed once on its connection |
| `410-2` | `NOT_FOUND` |  | The debug session ended; pushed once on its connection |
| `413-1` | `ERROR` |  | Too many unread responses; sent as a `CLOSE_CONNECTION` frame, then the connection is closed |
| `413-2` | `ERROR` |  | The file would be larger than `filesMaxFileBytes` |
| `413-3` | `ERROR` |  | The project's files would pass `filesMaxBytesPerProject` or `maxFileEntriesPerProject` |
| `413-4` | `ERROR` |  | The project's stored documents have reached its `dataBytes` quota |
| `421-1` | `ERROR` |  | This node doesn't own the collection |
| `421-3` | `ERROR` |  | This read joins collections the transaction wrote on different nodes |
| `500-1` | `ERROR` |  | Error authenticating |
| `500-2` | `ERROR` |  | Error creating the user |
| `500-3` | `ERROR` |  | Error deleting the user |
| `500-4` | `ERROR` |  | Error setting the password |
| `500-5` | `ERROR` |  | Error changing the permissions |
| `500-6` | `ERROR` |  | Error saving the documents |
| `500-7` | `ERROR` |  | Error saving the document |
| `500-8` | `ERROR` |  | Error finding the document |
| `500-9` | `ERROR` |  | Error processing the aggregation |
| `500-10` | `ERROR` |  | Error deleting the document |
| `500-11` | `ERROR` |  | Error creating the project |
| `500-12` | `ERROR` |  | Error setting the project owners |
| `500-13` | `ERROR` |  | Error dropping the project |
| `500-14` | `ERROR` |  | Error listing the projects |
| `500-15` | `ERROR` |  | Error creating the collection |
| `500-16` | `ERROR` |  | Error dropping the collection |
| `500-17` | `ERROR` |  | Error listing the collections |
| `500-18` | `ERROR` |  | Error creating the index |
| `500-19` | `ERROR` |  | Error listing the users |
| `500-20` | `ERROR` |  | Error dropping the index |
| `500-21` | `ERROR` |  | Error reindexing the collection |
| `500-22` | `ERROR` |  | Error gathering the project stats |
| `500-23` | `ERROR` |  | Error processing the listen operation |
| `500-24` | `ERROR` |  | Error processing the transaction operation |
| `500-25` | `ERROR` |  | Error saving the schema |
| `500-26` | `ERROR` |  | Error deleting the schema |
| `500-27` | `ERROR` |  | Error saving the procedure |
| `500-28` | `ERROR` |  | Error deleting the procedure |
| `500-29` | `ERROR` |  | Error saving the trigger |
| `500-30` | `ERROR` |  | Error deleting the trigger |
| `500-31` | `ERROR` |  | Error saving the schedule |
| `500-32` | `ERROR` |  | Error deleting the schedule |
| `500-33` | `ERROR` |  | A committed transaction couldn't be fully applied. It keeps its locks and the server keeps retrying it; other readers of its collections get `503-18` |
| `500-34` | `ERROR` |  | The write was logged but couldn't be applied. It will be, so it may already count: don't resend it blindly |
| `500-35` | `ERROR` |  | Error gathering the server info |
| `500-36` | `ERROR` |  | Error starting the snapshot |
| `500-37` | `ERROR` |  | Error reading the snapshot |
| `500-38` | `ERROR` |  | Error saving the entrypoint |
| `500-39` | `ERROR` |  | Error deleting the entrypoint |
| `500-40` | `ERROR` |  | Error saving the middleware |
| `500-41` | `ERROR` |  | Error deleting the middleware |
| `500-42` | `ERROR` |  | A file change was committed but not applied yet; it is applied on the next access or at startup |
| `500-43` | `ERROR` |  | Error accessing the project's files |
| `500-44` | `ERROR` |  | Error saving the static mount |
| `500-45` | `ERROR` |  | Error deleting the static mount |
| `500-46` | `ERROR` |  | Error saving the shared module |
| `500-47` | `ERROR` |  | Error deleting the shared module |
| `500-48` | `ERROR` |  | Error saving the resource |
| `500-49` | `ERROR` |  | Error deleting the resource |
| `500-50` | `ERROR` |  | Error setting the project quotas |
| `500-51` | `ERROR` |  | Error listing the procedures |
| `500-52` | `ERROR` |  | Error listing the triggers |
| `500-53` | `ERROR` |  | Error listing the schedules |
| `500-54` | `ERROR` |  | Error listing the entrypoints |
| `500-55` | `ERROR` |  | Error listing the middlewares |
| `500-56` | `ERROR` |  | Error listing the static mounts |
| `500-57` | `ERROR` |  | Error listing the shared modules |
| `500-58` | `ERROR` |  | Error listing the resources |
| `500-59` | `ERROR` |  | Error getting the schema |
| `500-60` | `ERROR` |  | Error calling the procedure |
| `500-61` | `ERROR` |  | The server failed unexpectedly while handling the request; the cause is in its log |
| `500-62` | `ERROR` |  | Error listing the script runs |
| `500-63` | `ERROR` |  | Error cancelling the script run |
| `500-64` | `ERROR` |  | Error listing the trigger runs |
| `500-65` | `ERROR` |  | Error resolving the trigger run |
| `500-66` | `ERROR` |  | Error processing the debug operation |
| `503-1` | `ERROR` |  | Too many connections; sent as a `CLOSE_CONNECTION` frame, then the connection is closed (with TLS, closed with no frame) |
| `503-2` | `ERROR` | yes | The cluster has no write quorum |
| `503-3` | `ERROR` |  | Timed out waiting for the replication quorum. The write did happen, so don't resend it blindly |
| `503-4` | `ERROR` | yes | The collection's owner is unreachable |
| `503-5` | `ERROR` | yes | The admin coordinator is synchronizing |
| `503-6` | `ERROR` |  | Too many scripts running; the message names the limit (`node`, `user` or `project`). Nothing ran |
| `503-7` | `ERROR` |  | The node the script was placed on never reported an outcome, so it may have run |
| `503-8` | `ERROR` |  | The collection's owner never reported an outcome, so the write may have been applied |
| `503-9` | `ERROR` | yes | The admin coordinator couldn't be found |
| `503-10` | `ERROR` | yes | The collection hasn't reached this node yet |
| `503-11` | `ERROR` |  | The collection's schema can't be read, so the write can't be validated |
| `503-13` | `ERROR` |  | The server is shutting down; try another node or later. A write refused with it was not applied |
| `503-14` | `ERROR` |  | Too many unauthenticated connections from this address; sent as a `CLOSE_CONNECTION` frame, then the connection is closed (with TLS, closed with no frame) |
| `503-15` | `ERROR` |  | Listens already keep `listenMaxRetainedBytes` of requests; retry once some end |
| `503-16` | `ERROR` | yes | The background index queue is full; nothing was written |
| `503-17` | `ERROR` | yes | Too many bytes of unsent responses on the server; only reads get it |
| `503-18` | `ERROR` | yes | The collection is held by a committed transaction that is still being applied |
| `503-19` | `ERROR` | yes | The collection has logged writes that can't be applied yet (often a full disk) |
| `503-20` | `ERROR` | yes | Running aggregations hold `aggregateTotalMaxBytes` |
| `503-21` | `ERROR` | yes | Open transactions hold `transactionTotalMaxBytes`; the write wasn't buffered |
| `503-22` | `ERROR` | yes | The node has `maxSnapshots` snapshots open |
| `503-23` | `ERROR` | yes | The node holds `maxDebugSessions` debug sessions |
| `503-24` | `ERROR` |  | The node runs `maxServicesPerNode` service instances, and a run let the `TooManyServicesError` of a service call escape |
| `503-25` | `ERROR` |  | The project runs its `services` instances or reserves its `serviceMemoryBytes` on this node, and a run let the `ProjectServiceQuotaError` of a service call escape |
