# Test Data

Manual test playbook — send each JSON command to the server over TCP, one line at a time.

Anything but `AUTHENTICATE` and `CLOSE_CONNECTION` before authenticating → `401-1`

```json
{"type": "LIST_COLLECTIONS", "projectName": "test"}
```

`LIST_PROJECTS` is no longer public either → `401-1`

```json
{"type": "LIST_PROJECTS"}
```

```json
{"type":"LIST_PROJECTS","status":"UNAUTHENTICATED","message":"Must authenticate first","errorCode":"401-1"}
```

A wrong password, or a user that does not exist → `401-3`

```json
{"type": "AUTHENTICATE", "username": "admin", "password": "not-the-password"}
```

Each failure delays the next `AUTHENTICATE` for that username from the same address (250ms, then 500ms, 1s,
2s ... up to 30s; a success clears it), so the next correct admin login below takes about 250ms. An unknown
username answers the same `401-3` after the same amount of work.

Too many failures on one connection → `401-4`, and the server closes the connection. Open a fresh connection and
send a wrong password five times (`maxFailedAuthAttempts`, 5 by default); the first four answer `401-3`, the fifth

```json
{"type": "AUTHENTICATE", "username": "nobody", "password": "not-the-password"}
```

answers this and the connection is closed. The count is per connection and a successful login in between does
not reset it; a new connection starts again at zero.

```json
{"type":"AUTHENTICATE","status":"UNAUTHENTICATED","message":"Too many failed authentication attempts on this connection","errorCode":"401-4"}
```

Authenticate (must be done before any protected operation). The admin password is whatever `defaultAdminPassword`
held when the first admin was bootstrapped; these examples use the integration suites' value (`base_utils.PASSWORD`),
`Tst-Admin-9xQ2mV`, which is what a server started for the suites has in its `mpp.cfg`.

```json
{"type": "AUTHENTICATE", "username": "admin", "password": "Tst-Admin-9xQ2mV"}
```

Startup refusal (no wire example: the server never opens its port). With `defaultAdminPassword=administrator` in
`mpp.cfg` (any letter case, whether or not an admin already exists), a commonly used password such as
`password123`, the same value as `defaultAdminUsername`, or a blank/missing `defaultAdminPassword` while no admin
user exists yet, the process logs one FATAL line and exits non-zero:

```
FATAL-org.ccg.mpp.AdminPasswordGuard - Insecure configuration, the application will not start: defaultAdminPassword is the well-known shipped value 'administrator'. Set a different password in mpp.cfg, or remove the key if an admin user already exists.
FATAL-org.ccg.mpp.AdminPasswordGuard - Insecure configuration, the application will not start: defaultAdminPassword is one of the most commonly used passwords. Set a stronger one in mpp.cfg, or remove the key if an admin user already exists.
FATAL-org.ccg.mpp.AdminPasswordGuard - Insecure configuration, the application will not start: defaultAdminPassword is the same as defaultAdminUsername. Set a different password in mpp.cfg, or remove the key if an admin user already exists.
FATAL-org.ccg.mpp.AdminPasswordGuard - Insecure configuration, the application will not start: no admin user exists and defaultAdminPassword is not set. Set defaultAdminPassword in mpp.cfg (at least 8 characters) to create the first admin.
```

Once an admin exists, a blank `defaultAdminPassword` starts normally and the existing admin keeps its password.

A connection past `maxConnections` (100 by default) gets a single `CLOSE_CONNECTION` frame carrying `503-1`
and is closed before it can send anything. There is no command for it: set `maxConnections=2` in
`mpp.cfg` and open a third connection.

A request line longer than the limit → `400-22`, sent as a `CLOSE_CONNECTION` frame, and the connection is
closed. The limit is 64Kb until the connection authenticates and `maxRequestSize` (`64Mb` by default) after.
The server answers as soon as the limit is passed, without waiting for the newline. To try it by hand,
before authenticating, send any line of more than 65 536 bytes, for example
`printf 'x%.0s' $(seq 1 70000) | nc 127.0.0.1 8989`. The answer:

```json
{"type": "CLOSE_CONNECTION", "status": "ERROR", "message": "The request exceeds the maximum allowed size", "errorCode": "400-22"}
```

A line much denser than real data (more than one JSON token per 4 bytes of the line limit, such as a
`LIST_PROJECTS` carrying a flat array of 20 000 ones before authenticating) is answered `400-43` instead, and the
connection stays open. The parser stops before it reads `type`, so the reply's `type` is `null`:

```json
{"type": null, "status": "ERROR", "message": "The command is not valid", "errorCode": "400-43"}
```

A connection that has not authenticated within `authTimeoutMs` (10 s by default) of being accepted → `408-4`,
sent as a `CLOSE_CONNECTION` frame, and the connection is closed. Failed `AUTHENTICATE` attempts, blank lines
and partial lines do not extend the deadline. There is no command for it: open a connection and send nothing.
The answer:

```json
{"type": "CLOSE_CONNECTION", "status": "ERROR", "message": "The connection did not authenticate in time", "errorCode": "408-4"}
```

With `tlsEnabled=true` the TLS handshake runs under the same deadline: a client that never sends its
ClientHello, or drips it a byte at a time, is closed at `authTimeoutMs` plus one second without an answer.
A TLS connection that would be refused with `503-1` or `503-14` is closed before its handshake instead, with no
frame: the client sees the handshake fail.

Any request other than `AUTHENTICATE` and `CLOSE_CONNECTION` sent before authenticating → `401-1`, without being
validated, so an invalid one gets the same answer as a valid one:

```json
{"type": "SET_PROJECT_OWNERS", "projectName": "test", "owners": ["nobody"]}
```

```json
{"type": "SET_PROJECT_OWNERS", "status": "UNAUTHENTICATED", "message": "Must authenticate first", "errorCode": "401-1"}
```

More than `maxUnauthenticatedConnectionsPerAddress` (16 by default) unauthenticated connections from one
address → the next one gets a single `CLOSE_CONNECTION` frame carrying `503-14` and is closed. Open 17
connections from the same host and send nothing:

```json
{"type": "CLOSE_CONNECTION", "status": "ERROR", "message": "Too many unauthenticated connections from this address", "errorCode": "503-14"}
```

`maxUnauthenticatedInvalidRequests` (5 by default) requests before authenticating that are not a
successful `AUTHENTICATE` close the connection after the fifth answer: unparseable lines, requests answered
`401-1` and failed attempts all count. Send `garbage` (or `{"type": "LIST_PROJECTS"}`) five times on a
fresh connection.

A connection that stops reading while its responses pile up past `clientOutboundQueueMaxBytes` (16Mb by
default) → its backlog is dropped, its listens end, and a single `CLOSE_CONNECTION` frame carrying `413-1`
is queued before the connection is closed. Authenticate, then pipeline a few hundred large `AGGREGATE`
requests without reading; a client that catches up within a second reads this as its last frame:

```json
{"type": "CLOSE_CONNECTION", "status": "ERROR", "message": "The connection's outbound buffer overflowed", "errorCode": "413-1"}
```

Responses waiting to be written across every connection past `maxUnsentResponseBytes` (a quarter of the heap
by default; start a server with `maxUnsentResponseBytes=10Mb`) → `503-17` for the read whose response would
cross it; a response under 64Kb and the response to a write are always delivered. Open three connections, each sending an `AGGREGATE` whose
result is ~3 MB without reading it, then send the same `AGGREGATE` from a fourth connection that reads:

```json
{"type": "AGGREGATE", "status": "ERROR", "message": "The server holds the maximum bytes of unsent responses; retry shortly", "errorCode": "503-17"}
```

A read of a collection held by a committed transaction that could not finish applying (a `500-33` fence, or a
startup replay that hit a full disk) → `503-18` once `transactionLockTimeoutMs` passes, instead of waiting until the
fence clears. Fill the disk, kill the server while a transaction commits, start it on the full disk, then count the
collection:

```json
{"type": "AGGREGATE", "status": "ERROR", "message": "The collection is held by a committed transaction that has not finished applying; retry shortly", "errorCode": "503-18"}
```

A read is also refused with `503-18` when the commit fences the collection while the read is already waiting for
it: the waiting read re-checks the fence every 200 ms instead of waiting out the whole commit.

A read (scan, `FIND_BY_ID` or `AGGREGATE`, not a dirty read) of a collection holding a forced write that could neither be
applied nor taken back (the write answered `500-34`) first applies the logged writes; while that still fails, because
the disk is still full, it answers `503-19` instead of scanning pages that may hold a copy the write meant to blank.
Fill the disk until a `SAVE` answers `500-34`, keep it full, then count the collection:

```json
{"type": "AGGREGATE", "status": "ERROR", "message": "The collection holds logged writes that could not be applied yet, so it cannot be read consistently; retry shortly", "errorCode": "503-19"}
```

Free the disk and the same request answers normally (the read applies the log first).

Running pipelines together past `aggregateTotalHeldBytes` (a quarter of the heap by default; start a server with
`aggregateMaxResultBytes=16mb` and `aggregateTotalHeldBytes=14mb` over 15000 documents of ~200 bytes) → `503-20` for the
pipeline that would cross it. Run the same `GROUP_BY` from two connections at once: one answers, the other gets

```json
{"type": "AGGREGATE", "status": "ERROR", "message": "The server holds the maximum bytes of running aggregations; retry shortly", "errorCode": "503-20"}
```

and the same request answers once it runs alone.

Open transactions together past `transactionTotalMaxBytes` (a quarter of the heap by default; start a server with
`transactionTotalMaxBytes=200kb`) → `503-21` for the buffered write that would cross it. Buffer three 60 KB documents
in one transaction, then save one in a second transaction on another collection:

```json
{"type": "SAVE", "status": "ERROR", "message": "The server holds the maximum bytes of buffered transactions; the write was not buffered, retry shortly", "errorCode": "503-21"}
```

The second transaction stays usable: commit the first and the retried `SAVE` buffers.

A connection whose response write moves less than 64 KB in `clientWriteStallTimeoutMs` (30000 by default, at
least 1000) is closed by the server and its transaction rolled back; the three non-readers above are closed once it
passes, which frees the budget for the fourth, and so is a connection that reads a large response 16 KB at a time with
a pause of half the timeout between reads.

With `authVerifierCacheEnabled=true` (the default) a second `AUTHENTICATE` with the same password answers without
recomputing the password hash; a wrong password after a cached success is still refused and still counts toward
`maxFailedAuthAttempts`, and the old password stops working right after a `SET_PASSWORD`.

A non-admin `SET_PASSWORD` on another user → `403-1` whether or not that user exists:

```json
{"type": "SET_PASSWORD", "username": "someoneElse", "currentPassword": "x", "newPassword": "12345678"}
```

```json
{"type": "SET_PASSWORD", "status": "FORBIDDEN", "message": "Action is forbidden, no permissions", "errorCode": "403-1"}
```

A user granted only one collection (`collectionPermissions: {"test|testCollection": "READ"}`) cannot list the
project's procedures, schedules or collections by naming that collection → `403-1`:

```json
{"type": "LIST_PROCEDURES", "projectName": "test", "collectionName": "testCollection", "includeSource": true}
```

More than `maxListensPerConnection` (64 by default) `LISTEN` registrations on one connection, or
`maxListens` (10 000) on the server → `400-25`:

```json
{"type": "LISTEN", "status": "ERROR", "message": "Too many listen registrations", "errorCode": "400-25"}
```

More than `maxListensPerUser` (256 by default) `LISTEN` registrations held by one user across all of their
connections → `400-38`:

```json
{"type": "LISTEN", "status": "ERROR", "message": "The user has the maximum number of listen registrations", "errorCode": "400-38"}
```

A `LISTEN` line longer than `listenMaxRequestBytes` (1Mb by default), e.g. a `FILTER` whose `IN` list holds
120 000 long strings, → `400-37`, refused before the query runs:

```json
{"type": "LISTEN", "status": "ERROR", "message": "The listen request exceeds the maximum size a listen may retain", "errorCode": "400-37"}
```

Once the requests every registration keeps (their serialized length) total `listenMaxRetainedBytes` (64Mb by
default; set it to `2Mb` and register three listens of ~900Kb each) → `503-15` until some registration
stops, ends or its connection closes:

```json
{"type": "LISTEN", "status": "ERROR", "message": "The server holds the maximum bytes of listen registrations, retry later", "errorCode": "503-15"}
```

A background re-run is bounded by `listenRerunTimeoutMs` (10 000 by default) instead of `aggregateTimeoutMs`; a
re-run past it logs a warning and pushes nothing.

A transaction that would buffer more than `transactionMaxOps` (100 000) operations or `transactionMaxBytes`
(256Mb) → that write answers `400-26`; the transaction stays usable for commit or rollback. A `DELETE` on a
collection with a `DELETED` trigger counts the whole deleted document, not just its id:

```json
{"type": "SAVE", "status": "ERROR", "message": "The transaction would exceed its size limit", "errorCode": "400-26"}
```

A transaction older than `transactionMaxAgeMs` (10 minutes) is rolled back however busy it is, and the next
request answers `408-5` once:

```json
{"type": "SAVE", "status": "ERROR", "message": "The transaction was rolled back after reaching its maximum age", "errorCode": "408-5"}
```

`COMMIT_TRANSACTION` after an admin revoked the user's write grant on a collection the transaction wrote →
`403-1`, and nothing of the transaction is applied.

Search a string field with a JavaScript regular expression (`REGEX`, flags `i`, `m`, `s`) or by words (`TEXT`, `match`
`ALL`/`ANY`/`PHRASE`, `prefix`). Both answer the same with an index on the field and without one

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator": {"fieldOperatorType": "REGEX", "field": "name", "value": "^ann", "flags": "i"}}]}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator": {"fieldOperatorType": "TEXT", "field": "title", "value": "red sho", "match": "ALL", "prefix": true}}]}
```

A pattern that doesn't compile, flags outside `i`, `m`, `s`, a pattern longer than `filterMaxPatternLength` or a `TEXT`
query with no words → `400-61`

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator": {"fieldOperatorType": "REGEX", "field": "name", "value": "("}}]}
```

```json
{"type": "AGGREGATE", "status": "ERROR", "message": "The REGEX pattern, its flags or the TEXT query is invalid: Invalid regular expression: expected ')'", "errorCode": "400-61"}
```

A `REGEX` that runs past `filterRegexStepBudget` steps on one value, or past the stack, → `400-62`: save a document
whose `name` is 3000 `a`s, then filter it with `^(.*)(.*)(.*)y`

```json
{"type": "AGGREGATE", "status": "ERROR", "message": "A REGEX filter ran out of steps or stack depth on one value", "errorCode": "400-62"}
```

A `REGEX` or `TEXT` whose `value` isn't a string → `400-1`; an unknown `match` → `400-43`

An `IN`/`NOT_IN` list with more than `maxFilterOperands` (10 000) values, a `within` polygon with more
vertices, a conjunction with more operands, a `FILTER` step whose operator tree has more nodes, or a `MAP` step
with more operators plus mid-operator operands → `400-27`:

```json
{"type": "AGGREGATE", "status": "ERROR", "message": "The filter has more operands than allowed: IN operands exceed 10000", "errorCode": "400-27"}
```

A `MAP` `CONCAT` whose result grows past `maxEntrySize` (for example one that doubles a field 30 times) →
`400-28`; a pipeline running longer than `aggregateTimeoutMs` (5 minutes) → `408-6`:

```json
{"type": "AGGREGATE", "status": "ERROR", "message": "A MAP result exceeds the maximum entry size", "errorCode": "400-28"}
```

The same `400-28` answers a `MAP` step whose `CONCAT`s and string `CAST`s add more than `maxEntrySize` bytes to one
document in total (4 000 `CONCAT`s that each copy a 500-byte field), a `SCRIPT` mid-operator whose value's JSON text
is larger than `maxEntrySize` (`(doc) => 'x'.repeat(2000000)`), and a `JOIN` whose joined array for one row is
larger than `maxEntrySize` (a key shared by a few thousand remote documents), indexed remote field or not:

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "orders", "aggregationSteps": [{"type": "JOIN", "joinCollection": "lines", "localField": "region", "remoteField": "region", "asField": "lines"}]}
```

```json
{"type": "AGGREGATE", "status": "ERROR", "message": "The aggregation exceeded its time budget", "errorCode": "408-6"}
```

A pipeline that builds more than `aggregateMaxResultBytes` (256 MB) in total → `400-36`: the strings and `SCRIPT`
values its `MAP`s add (a few hundred distinct script sources each returning a large string count together), each
`JOIN` row's joined array (once per row, even when rows share one array), the modelled heap of the documents a
`GROUP_BY`, an unbounded `SORT`, a `JOIN` (both sides) or a `DISTINCT` holds while it works, and the modelled heap of
every result row (the first 64 rows of a step measured exactly, then every 64th, the rest charged the running
average). For example 300 documents each given a 1 MB `CONCAT`, a `JOIN` that attaches the same 1 MB group to every
row of a large collection, or a `GROUP_BY` over a collection whose documents take more than the budget (a
`GROUP_BY` followed directly by `COUNT` holds only the distinct values and still answers):

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "orders", "aggregationSteps": [{"type": "MAP", "operators": [{"fieldName": "big", "operator": {"type": "CONCAT", "operands": ["blob", "blob"]}}]}]}
```

```json
{"type": "AGGREGATE", "status": "ERROR", "message": "The aggregation result exceeds the maximum result size", "errorCode": "400-36"}
```

A `#vector(...)` literal with more than `maxVectorDimensions` (16 384) components is refused while the request
is parsed: `400-43` (`The command is not valid`).

`SAVE_SCHEDULE` with a `timeoutMs` above `scheduleMaxTimeoutMs` (300 000) → `400-29`:

```json
{"type": "SAVE_SCHEDULE", "status": "ERROR", "message": "The schedule timeout exceeds the allowed maximum (300000 ms)", "errorCode": "400-29"}
```

`SAVE_TRIGGER` creating one more trigger on a collection that already holds `triggerMaxPerCollection` (50) →
`400-32` (replacing an existing trigger of the same name still succeeds):

```json
{"type": "SAVE_TRIGGER", "status": "ERROR", "message": "The collection has the maximum number of triggers (50)", "errorCode": "400-32"}
```

`SAVE_SCHEDULE` by a user who already defines `scheduleMaxTotalPerUser` (500) schedules across every project →
`400-33`:

```json
{"type": "SAVE_SCHEDULE", "status": "ERROR", "message": "The user has the maximum number of schedules (500)", "errorCode": "400-33"}
```

`SAVE_PROCEDURE` creating one more procedure in a project that already holds `maxProceduresPerProject` (500) →
`400-34`:

```json
{"type": "SAVE_PROCEDURE", "status": "ERROR", "message": "The project has the maximum number of procedures (500)", "errorCode": "400-34"}
```

`SAVE_SCHEDULE` with an `intervalMs` below `scheduleMinIntervalMs` (1 000) → `400-35`:

```json
{"type": "SAVE_SCHEDULE", "projectName": "test", "name": "tooFast", "procedureName": "recalcTotals", "intervalMs": 100}
```

```json
{"type": "SAVE_SCHEDULE", "status": "ERROR", "message": "The schedule interval is below the allowed minimum (1000 ms)", "errorCode": "400-35"}
```

A `cron` whose occurrences fall closer together than `scheduleMinIntervalMs` is refused the same way. With
`scheduleMinIntervalMs=120000`, every minute (or two fires a minute apart) → `400-35`:

```json
{"type": "SAVE_SCHEDULE", "projectName": "test", "name": "everyMinute", "procedureName": "recalcTotals", "cron": "* * * * *"}
```

```json
{"type": "SAVE_SCHEDULE", "status": "ERROR", "message": "The schedule interval is below the allowed minimum (120000 ms)", "errorCode": "400-35"}
```

A trigger or schedule whose definer loses script `RUN` on the project (or, for a trigger, `READ` on its
collection) is skipped the next time it fires and disabled: `LIST_TRIGGERS`/`LIST_SCHEDULES` then show it with
`"enabled": false` and a `disabledReason` such as `definer 'bob' no longer holds script RUN on project 'test'`.
Re-granting does not revive it; the owner re-saves it.

A `MANAGE` user replacing or deleting a trigger or schedule installed by another user (not a project owner
or an admin) → `403-5`:

```json
{"type": "DELETE_TRIGGER", "status": "FORBIDDEN", "message": "The trigger, schedule, entrypoint, middleware, static mount or service belongs to another user; only that user, a project owner or an admin may change it", "errorCode": "403-5"}
```

A user with `READ` on the project but not script `MANAGE` (nor ownership, nor admin) asking for procedure source
or schedule args → `403-6` (the same code covers both); the same request without `includeSource` (or
`includeArgs`) answers the summary:

```json
{"type": "LIST_PROCEDURES", "projectName": "test", "includeSource": true}
```

```json
{"type": "LIST_PROCEDURES", "status": "FORBIDDEN", "message": "Sources, schedule args and resource values require script MANAGE", "errorCode": "403-6"}
```

```json
{"type": "LIST_SCHEDULES", "projectName": "test", "includeArgs": true}
```

```json
{"type": "LIST_SCHEDULES", "status": "FORBIDDEN", "message": "schedule args require script MANAGE", "errorCode": "403-6"}
```

That user's `RUN_SCRIPT` still runs an imported procedure, but cannot print it: this answers
`"function recalc() { [native code] }"` instead of the source.

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "import { recalc } from 'procedures/libTotals'; return String(recalc);"}
```

Create project

```json
{"type": "CREATE_PROJECT", "projectName": "test"}
```

Creating it again → `409-2`

```json
{"type": "CREATE_PROJECT", "projectName": "test"}
```

List all projects

```json
{"type": "LIST_PROJECTS"}
```

Create a collection in that project

```json
{"type": "CREATE_COLLECTION", "projectName": "test", "collectionName": "testCollection"}
```

A collection in a project that was never created → `404-4`, with nothing written to disk

```json
{"type": "CREATE_COLLECTION", "projectName": "neverCreated", "collectionName": "orphan"}
```

A name that differs from an existing collection only by case → `409-11`, because on a case-insensitive
disk both would share one folder

```json
{"type": "CREATE_COLLECTION", "projectName": "test", "collectionName": "TESTCOLLECTION"}
```

The reserved project names `admin`, `admin_pages` and `cluster` cannot be created, in any case → `400-1`

```json
{"type": "CREATE_PROJECT", "projectName": "cluster"}
```

List all collections of a project

```json
{"type": "LIST_COLLECTIONS", "projectName": "test"}
```

Create a test object in collection

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "name": "test" }}
```

Create a test object in collection with specified id

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "name": "test with id", "_id": "1234" }}
```

Create a test object in collection with other field

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "otherField": "other field 1", "_id": "findme" }}
```

Create a test object in collection with other field

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "thirdField": "third field" }}
```

Update an object

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "name": "test with id updated 1", "_id": "1234" }}
```

Refuse to overwrite: `failOnUpdate` on the id saved above → `409-18`, and `1234` keeps its body (the same request with
a new `_id` is an ordinary insert)

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "failOnUpdate": true, "object": { "name": "never written", "_id": "1234" }}
```

```json
{"type": "SAVE", "status": "ERROR", "message": "A document with this _id already exists", "errorCode": "409-18"}
```

`failOnUpdate` beside a `condition` → `400-1`

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "failOnUpdate": true, "condition": {"fieldOperatorType": "EQUALS", "field": "name", "value": "test"}, "object": { "name": "x" }}
```

Insert after update

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "test": "this was inserted after an update", "_id": "afterUpdate" }}
```

Update that last one

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "test": "this was inserted after an update", "fieldAdded": "an added field", "_id": "afterUpdate" }}
```

Add a new one with same field

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": {"fieldAdded": "with other value" }}
```

Add a new one with an array with one element

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": {"array": ["one"] }}
```

Add a new one with an array with multiple elements

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": {"array": ["thing", "other thing", "third thing"] }}
```

Bulk save — insert several documents in one request (the response lists the inserted and updated ids)

```json
{"type": "BULK_SAVE", "projectName": "test", "collectionName": "testCollection", "objects": [{"_id": "bulk-a", "bulk": 1}, {"_id": "bulk-b", "bulk": 2}, {"bulk": 3}]}
```

Bulk save again — an existing `_id` is an update, a new one an insert

```json
{"type": "BULK_SAVE", "projectName": "test", "collectionName": "testCollection", "objects": [{"_id": "bulk-a", "bulk": 11}, {"_id": "bulk-c", "bulk": 4}]}
```

Bulk insert — `failOnUpdate` refuses the whole batch when any `_id` exists → `409-18`, naming up to 10 of them, and
`bulk-d` is not written (the same request with only new ids is an ordinary insert). Inside a transaction the ids it
buffered count too, the ones it deleted don't, and a refused batch leaves it open

```json
{"type": "BULK_SAVE", "projectName": "test", "collectionName": "testCollection", "failOnUpdate": true, "objects": [{"_id": "bulk-d", "bulk": 5}, {"_id": "bulk-b", "bulk": 6}]}
```

```json
{"type": "BULK_SAVE", "status": "ERROR", "message": "A document with this _id already exists: bulk-b", "errorCode": "409-18"}
```

A `failOnUpdate` that is not a boolean → `400-43`

```json
{"type": "BULK_SAVE", "projectName": "test", "collectionName": "testCollection", "failOnUpdate": "yes", "objects": [{"_id": "bulk-d", "bulk": 5}]}
```

A repeated `_id` within one request is rejected → `400-3`

```json
{"type": "BULK_SAVE", "projectName": "test", "collectionName": "testCollection", "objects": [{"_id": "dup", "n": 1}, {"_id": "dup", "n": 2}]}
```

A document larger than `maxEntrySize` (`1Mb` by default) → `400-2`, and nothing is written. To try it by hand,
set `maxEntrySize=1Kb` in `mpp.cfg` and send a document whose `blob` alone is over a kilobyte:

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": {"_id": "too-big", "blob": "xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx"}}
```

Update every document matching a condition (the same operator an AGGREGATE FILTER step takes): `object` is merged into
each match, its top-level fields added or replaced and every other field kept; the reply carries `updatedCount`, and
matching nothing is `OK` with `updatedCount` 0

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "condition": {"conjunctionType": "AND", "operators": [{"fieldOperatorType": "EQUALS", "field": "status", "value": "pending"}, {"fieldOperatorType": "SMALLER_THAN", "field": "total", "value": 100}]}, "object": {"status": "expired", "expiredBy": "sweeper"}}
```

```json
{"type": "SAVE", "status": "OK", "message": "Updated 2 document(s)", "updatedCount": 2}
```

A SAVE with both a `condition` and an `_id` (beside `object` or inside it), or with a `condition` and an empty
`object` → `400-1`

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "condition": {"fieldOperatorType": "EQUALS", "field": "status", "value": "pending"}, "object": {"_id": "1234", "status": "expired"}}
```

```json
{"type": "SAVE", "status": "ERROR", "message": "SAVE takes either an _id or a condition, not both", "errorCode": "400-1"}
```

Change single fields with `set` and `unset`, of one document by `_id` or of every match of a `condition`, with no
`object`. Every entry reads the document as it was before the update, and a missing field counts as 0 in a sum

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "_id": "1234", "set": [{"fieldName": "visits", "operator": {"type": "SUM", "operands": ["visits", 1]}}, {"fieldName": "oldName", "fromField": "name"}, {"fieldName": "address.city", "value": "Rosario"}], "unset": ["draft"]}
```

```json
{"type": "SAVE", "status": "OK", "message": "Updated 1 document(s)", "updatedCount": 1}
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "condition": {"fieldOperatorType": "GREATER_THAN", "field": "visits", "value": 0}, "set": [{"fieldName": "visits", "operator": {"type": "SUBS", "operands": ["visits", 1]}}]}
```

A sum over a field that isn't a number → `400-60`, and nothing is written

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "_id": "1234", "set": [{"fieldName": "name", "operator": {"type": "SUM", "operands": ["name", 1]}}]}
```

```json
{"type": "SAVE", "status": "ERROR", "message": "The update can't be applied to a matching document: 1234, can't set name: name is not a number", "errorCode": "400-60"}
```

`set` or `unset` on an `_id` that doesn't exist → `404-2`

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "_id": "never-existed", "unset": ["draft"]}
```

`set` beside an `object` (or both an `_id` and a `condition`, a change of `_id`, or overlapping paths) → `400-1`

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "_id": "1234", "object": {"a": 1}, "set": [{"fieldName": "b", "value": 2}]}
```

Delete the one with id 1234

```json
{"type": "DELETE", "projectName": "test", "collectionName": "testCollection", "_id": "1234"}
```

Delete every document matching a condition (the same operator an AGGREGATE FILTER step takes); the reply carries
`deletedCount`, and matching nothing is `OK` with `deletedCount` 0

```json
{"type": "DELETE", "projectName": "test", "collectionName": "testCollection", "condition": {"conjunctionType": "AND", "operators": [{"fieldOperatorType": "EQUALS", "field": "status", "value": "archived"}, {"fieldOperatorType": "SMALLER_THAN", "field": "total", "value": 100}]}}
```

```json
{"type": "DELETE", "status": "OK", "message": "Deleted 2 document(s)", "deletedCount": 2}
```

A DELETE with both an `_id` and a `condition` (or with neither) → `400-1`

```json
{"type": "DELETE", "projectName": "test", "collectionName": "testCollection", "_id": "1234", "condition": {"fieldOperatorType": "EQUALS", "field": "status", "value": "archived"}}
```

```json
{"type": "DELETE", "status": "ERROR", "message": "DELETE takes either an _id or a condition, not both", "errorCode": "400-1"}
```

Find by id

```json
{"type": "FIND_BY_ID", "projectName": "test", "collectionName": "testCollection", "_id": "findme"}
```

Find by id deleted document

```json
{"type": "FIND_BY_ID", "projectName": "test", "collectionName": "testCollection", "_id": "1234"}
```

`dirtyRead: true` skips the collection read lock, so the read never waits behind a writer — at the price of
possibly seeing a write that is still landing. `FIND_BY_ID`, `AGGREGATE`, `LIST_COLLECTIONS` and `LIST_USERS`
accept it.

```json
{"type": "FIND_BY_ID", "projectName": "test", "collectionName": "testCollection", "_id": "findme", "dirtyRead": true}
```

A read of a collection that is not registered → `404-11`. That includes a differently-cased spelling of a
real one; `AGGREGATE` and `LISTEN` answer the same way.

```json
{"type": "FIND_BY_ID", "projectName": "test", "collectionName": "noSuchCollection", "_id": "findme"}
```

Aggregation with filter step matching string

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "EQUALS", "field": "fieldAdded", "value": "an added field"}}]}
```

Aggregation with filter step not matching string

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "NOT_EQUALS", "field": "fieldAdded", "value": "an added field"}}]}
```

A filter nothing matches → `404-3`: an empty result is answered as `NOT_FOUND`, not as an empty list

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "EQUALS", "field": "fieldAdded", "value": "no such value"}}]}
```

`analyze: true` adds an `analyzeResult`: whether an index was used and which ones, how many documents were
scanned, the locks taken, script invocations and their time, how long it took, and index suggestions. With
it, an empty result is `OK` rather than `404-3`, since the analysis is still worth returning.

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "analyze": true, "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "EQUALS", "field": "fieldAdded", "value": "no such value"}}]}
```

Insert numeric one to be searched for

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "aNumber": 5 }}
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "aNumber": 10 }}
```

Aggregation with filter matching a number

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "EQUALS", "field": "aNumber", "value": 5}}]}
```

Aggregation with filter not a matching a number

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "NOT_EQUALS", "field": "aNumber", "value": 5}}]}
```

Aggregation with filter smaller than a number

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "SMALLER_THAN", "field": "aNumber", "value": 7}}]}
```

Aggregation with filter smaller than equals a number

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "SMALLER_THAN_EQUALS", "field": "aNumber", "value": 5}}]}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "SMALLER_THAN_EQUALS", "field": "aNumber", "value": 4}}]}
```

Aggregation with filter greater than a number

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "GREATER_THAN", "field": "aNumber", "value": 7}}]}
```

Aggregation with filter greater than equals a number

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "GREATER_THAN_EQUALS", "field": "aNumber", "value": 10}}]}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "GREATER_THAN_EQUALS", "field": "aNumber", "value": 11}}]}
```

Insert boolean one to be searched for

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "aBoolean": true }}
```

Aggregation with filter equals a boolean

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "EQUALS", "field": "aBoolean", "value": true}}]}
```

Aggregation with filter not equals a boolean

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "NOT_EQUALS", "field": "aBoolean", "value": false}}]}
```

Insert string one to be searched for

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "aString": "hola" }}
```

Aggregation with filter in

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "IN", "field": "aString", "value": ["hola", "frescas"]}}]}
```

Aggregation with filter nin

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "NOT_IN", "field": "aString", "value": ["asd", "frescas"]}}]}
```

`null` in an `IN` list matches a field that is explicitly `null`, as `EQUALS null` does. A document missing
the field matches neither `IN` nor `NOT_IN`.

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": {"_id": "nullString", "aString": null}}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "IN", "field": "aString", "value": [null, "hola"]}}]}
```

Aggregation with filter contains

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "CONTAINS", "field": "aString", "value": "la"}}]}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "CONTAINS", "field": "aString", "value": "holaa"}}]}
```

AND

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "aString": "hola", "aNumber":10 }}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"conjunctionType":"AND","operators": [{"fieldOperatorType": "CONTAINS", "field": "aString", "value": "la"},{"fieldOperatorType": "GREATER_THAN", "field": "aNumber", "value": 7}]}}]}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"conjunctionType":"AND","operators": [{"fieldOperatorType": "EQUALS", "field": "aString", "value": "hola"},{"fieldOperatorType": "EQUALS", "field": "aNumber", "value": 10}]}}]}
```

OR

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"conjunctionType":"OR","operators": [{"fieldOperatorType": "EQUALS", "field": "aBoolean", "value": true},{"fieldOperatorType": "EQUALS", "field": "aNumber", "value": 5}]}}]}
```

XOR

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"conjunctionType":"XOR","operators": [{"fieldOperatorType": "EQUALS", "field": "aBoolean", "value": true},{"fieldOperatorType": "EQUALS", "field": "aNumber", "value": 5}]}}]}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"conjunctionType":"XOR","operators": [{"fieldOperatorType": "EQUALS", "field": "aString", "value": "hola"},{"fieldOperatorType": "EQUALS", "field": "aNumber", "value": 10}]}}]}
```

NOR

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"conjunctionType":"NOR","operators": [{"fieldOperatorType": "EQUALS", "field": "aBoolean", "value": true},{"fieldOperatorType": "EQUALS", "field": "aNumber", "value": 5}]}}]}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"conjunctionType":"NOR","operators": [{"fieldOperatorType": "EQUALS", "field": "aString", "value": "hola"},{"fieldOperatorType": "EQUALS", "field": "aNumber", "value": 10}]}}]}
```

NAND

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"conjunctionType":"NAND","operators": [{"fieldOperatorType": "EQUALS", "field": "aString", "value": "hola"},{"fieldOperatorType": "EQUALS", "field": "aNumber", "value": 10}]}}]}
```

Group by

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "aString": "otra cosa", "aNumber":12 }}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "GROUP_BY", "fieldName": "aNumber"}]}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "GREATER_THAN_EQUALS", "field": "aNumber", "value": 10}},{"type": "GROUP_BY", "fieldName": "aNumber"}]}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "GROUP_BY", "fieldName": "aString"}]}
```

Skip

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "SKIP", "skip": 7}]}
```

Limit

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "LIMIT", "limit": 2}]}
```

Count

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "COUNT"}]}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "GREATER_THAN_EQUALS", "field": "aNumber", "value": 10}},{"type": "COUNT"}]}
```

Distinct

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "DISTINCT", "fieldName": "aNumber"}]}
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "aString": "otra cosa", "aNumber":12 }}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"conjunctionType":"AND","operators": [{"fieldOperatorType": "EQUALS", "field": "aString", "value": "otra cosa"},{"fieldOperatorType": "EQUALS", "field": "aNumber", "value": 12}]}}]}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "DISTINCT", "fieldName": null}]}
```

Sort

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "SORT", "fieldName": "aNumber", "ascending":true}]}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "SORT", "fieldName": "aNumber", "ascending":false}]}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "SORT", "fieldName": "aString", "ascending":true}]}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "SORT", "fieldName": "aString", "ascending":false}]}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "SORT", "fieldName": "aDatetime", "ascending":false}]}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "SORT", "fieldName": "aDatetime", "ascending":true}]}
```

Add nested objects

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "anObject": { "nested": 7 } }}
```

nested object

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "SORT", "fieldName": "anObject.nested", "ascending":false}]}
```

Nested objects

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "EQUALS", "field": "anObject.nested", "value": 7}}]}
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "anObject": { "that": {"is":{"deeply":{"nested":{"value":2}}}}}}}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "EQUALS", "field": "anObject.that.is.deeply.nested.value", "value": 2}}]}
```

Join

```json
{"type": "CREATE_COLLECTION", "projectName": "test", "collectionName": "joinMe"}
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "joinMe", "object": { "joinField": 5, "anotherField": "hi", "anotherOne": 123 }}
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "joinMe", "object": { "joinField": 10, "anotherField": "frescas", "anotherOne": 4234 }}
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "joinMe", "object": { "joinField": 12, "anotherField": "birras", "anotherOne": 5435 }}
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "joinMe", "object": { "joinField": 5, "anotherField": "hola", "anotherOne": 645654 }}
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "joinMe", "object": { "joinField": 10, "anotherField": "asdasd", "anotherOne": 2 }}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "JOIN", "joinCollection": "joinMe", "localField": "aNumber", "remoteField": "joinField", "asField": "joined"}]}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator": {"fieldOperatorType": "EQUALS", "field": "aNumber", "value": 5}},{"type": "JOIN", "joinCollection": "joinMe", "localField": "aNumber", "remoteField": "joinField", "asField": "joined"}]}
```

Map

Add field "average" → type "AVG"

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "MAP", "operators": [{"fieldName": "average", "condition": null, "operator": {"type":"AVG", "operands": ["aNumber", 20]}}]}]}
```

Add field "sum" → type "SUM"

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "MAP", "operators": [{"fieldName": "sum", "condition": null, "operator": {"type":"SUM", "operands": ["aNumber", 100]}}]}]}
```

Add field "subs" → type "SUBS"

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "MAP", "operators": [{"fieldName": "subs", "condition": null, "operator": {"type":"SUBS", "operands": ["aNumber", 100]}}]}]}
```

Add field "max" → type "MAX"

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "MAP", "operators": [{"fieldName": "max", "condition": null, "operator": {"type":"MAX", "operands": ["aNumber", 7]}}]}]}
```

Add field "min" → type "MIN"

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "MAP", "operators": [{"fieldName": "min", "condition": null, "operator": {"type":"MIN", "operands": ["aNumber", 7]}}]}]}
```

Add field "multiply" → type "MULTIPLY"

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "MAP", "operators": [{"fieldName": "multiply", "condition": null, "operator": {"type":"MULTIPLY", "operands": ["aNumber", 2]}}]}]}
```

Add field "divided" → type "DIVIDE"

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "MAP", "operators": [{"fieldName": "divided", "condition": null, "operator": {"type":"DIVIDE", "operands": ["aNumber", 2]}}]}]}
```

Add field "powered" → type "POW"

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "MAP", "operators": [{"fieldName": "powered", "condition": null, "operator": {"type":"POW", "operands": ["aNumber", 2]}}]}]}
```

Add field "rooted" → type "ROOT"

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "MAP", "operators": [{"fieldName": "rooted", "condition": null, "operator": {"type":"ROOT", "operands": ["aNumber", 2]}}]}]}
```

Add field "absolute" → type "ABS"

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "aNumber": -3 }}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "MAP", "operators": [{"fieldName": "absolute", "condition": null, "operator": {"type":"ABS", "operand": "aNumber"}}]}]}
```

Add field "size" → type "SIZE"

array

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "anArray": ["this", "is", "an", "array"] }}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "MAP", "operators": [{"fieldName": "size", "condition": null, "operator": {"type":"SIZE", "operand": "anArray"}}]}]}
```

string

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "MAP", "operators": [{"fieldName": "size", "condition": null, "operator": {"type":"SIZE", "operand": "aString"}}]}]}
```

Add field "concatenated" → type "CONCAT"

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "MAP", "operators": [{"fieldName": "concatenated", "condition": null, "operator": {"type":"CONCAT", "operands": ["aString", 73, "-birras", false, "aNumber"]}}]}]}
```

Add field "cast" → type "CAST"

number to string

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "MAP", "operators": [{"fieldName": "casted", "condition": null, "operator": {"type":"CAST", "fieldName": "aNumber", "toType": "STRING"}}]}]}
```

boolean to string

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "MAP", "operators": [{"fieldName": "casted", "condition": null, "operator": {"type":"CAST", "fieldName": "aBoolean", "toType": "STRING"}}]}]}
```

string to number

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "aString": "13.48" }}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "MAP", "operators": [{"fieldName": "casted", "condition": null, "operator": {"type":"CAST", "fieldName": "aString", "toType": "NUMBER"}}]}]}
```

string to boolean

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "aString": "true" }}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "MAP", "operators": [{"fieldName": "casted", "condition": null, "operator": {"type":"CAST", "fieldName": "aString", "toType": "BOOLEAN"}}]}]}
```

number to boolean

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "aNumber": 0 }}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "MAP", "operators": [{"fieldName": "casted", "condition": null, "operator": {"type":"CAST", "fieldName": "aNumber", "toType": "BOOLEAN"}}]}]}
```

Add field "total" with a script → type "SCRIPT" (needs scriptsEnabled and the caller's scriptPermissions)

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "MAP", "operators": [{"fieldName": "total", "condition": null, "operator": {"type":"SCRIPT", "script": "export default (doc) => doc.aNumber * 2;"}}]}]}
```

Filter with a script predicate

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator": {"script": "export default (doc) => doc.aNumber > 5;"}}]}
```

Fold the stream into a single document → step "REDUCE" (optional "initialValue" and "resultField", the latter defaulting to "value")

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "REDUCE", "resultField": "total", "initialValue": 0, "script": "export default (acc, doc) => acc + doc.aNumber;"}]}
```

Add field "addedAfterMap" with condition "AND" → type "MULTIPLY"

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "MAP", "operators": [{"fieldName": "addedAfterMap", "condition": {"conjunctionType":"AND","operators": [{"fieldOperatorType": "SMALLER_THAN_EQUALS", "field": "aNumber", "value": 10},{"fieldOperatorType": "GREATER_THAN", "field": "aNumber", "value": 7}]}, "operator": {"type":"MULTIPLY", "operands": ["aNumber", 3]}}]}]}
```

Add field "addedAfterMap" with condition "OR" → type "MULTIPLY"

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "MAP", "operators": [{"fieldName": "addedAfterMap", "condition": {"conjunctionType":"OR","operators": [{"fieldOperatorType": "SMALLER_THAN_EQUALS", "field": "aNumber", "value": 10},{"fieldOperatorType": "GREATER_THAN", "field": "aNumber", "value": 7}]}, "operator": {"type":"MULTIPLY", "operands": ["aNumber", 3]}}]}]}
```

Remove field "aString"

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "MAP", "operators": [{"fieldName": "aString", "condition": null}]}]}
```

Create project and collection to be dropped

```json
{"type": "CREATE_PROJECT", "projectName": "dropMe"}
```

```json
{"type": "CREATE_COLLECTION", "projectName": "dropMe", "collectionName": "dropMeCollection"}
```

add one document to collection

```json
{"type": "SAVE", "projectName": "dropMe", "collectionName": "dropMeCollection", "object": { "name": "test" }}
```

Drop collection

```json
{"type": "DROP_COLLECTION", "projectName": "dropMe", "collectionName": "dropMeCollection"}
```

Drop project

```json
{"type": "DROP_PROJECT", "projectName": "dropMe"}
```

Indexes

Create index

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "aString": "this is a string" }}
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "aString": 15 }}
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "aString": true }}
```

```json
{"type": "CREATE_INDEX", "projectName": "test", "collectionName": "testCollection", "fieldName": "aString"}
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "aNumber": 14 }}
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "aNumber": 10.10 }}
```

```json
{"type": "CREATE_INDEX", "projectName": "test", "collectionName": "testCollection", "fieldName": "aNumber"}
```

```json
{"type": "CREATE_INDEX", "projectName": "test", "collectionName": "testCollection", "fieldName": "aBoolean"}
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "aNumber": 12 }}
```

An index on a collection that does not exist → `404-11`, rather than an `OK` for an index that would never exist

```json
{"type": "CREATE_INDEX", "projectName": "test", "collectionName": "noSuchCollection", "fieldName": "aNumber"}
```

Several indexes in one request: `fieldNames` builds every listed field that is not indexed yet in one pass over the
collection, skipping (not rebuilding) the ones already indexed; the message names both groups. `fieldName` may be sent
beside it, and their union is indexed.

```json
{"type": "CREATE_INDEX", "projectName": "test", "collectionName": "testCollection", "fieldNames": ["aString", "aNumber", "aBoolean"]}
```

An empty `fieldNames` → `400-1`

```json
{"type": "CREATE_INDEX", "projectName": "test", "collectionName": "testCollection", "fieldNames": []}
```

One invalid name refuses the whole request before anything is built → `400-1` (and a pair of names that differ only by
case → `409-11`, building neither)

```json
{"type": "CREATE_INDEX", "projectName": "test", "collectionName": "testCollection", "fieldNames": ["aDatetime", "a b"]}
```

```json
{"type": "CREATE_INDEX", "projectName": "test", "collectionName": "testCollection", "fieldNames": ["aTime", "ATIME"]}
```

Compound index: the fields joined with commas are one index, named that way everywhere

```json
{"type": "CREATE_INDEX", "projectName": "test", "collectionName": "testCollection", "fieldName": "aString,aNumber"}
```

A repeated field or more than 4 fields → `400-1`

```json
{"type": "CREATE_INDEX", "projectName": "test", "collectionName": "testCollection", "fieldName": "aString,aString"}
```

Unique index: a second document with the same value → `409-26` (text ignores case; null and missing never collide)

```json
{"type": "CREATE_INDEX", "projectName": "test", "collectionName": "testCollection", "fieldName": "email", "unique": true}
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": {"_id": "unique-1", "email": "ana@example.com"}}
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": {"_id": "unique-2", "email": "ANA@example.com"}}
```

`unique` with more than one index name → `400-1`

```json
{"type": "CREATE_INDEX", "projectName": "test", "collectionName": "testCollection", "fieldNames": ["aString", "aNumber"], "unique": true}
```

```json
{"type": "DROP_INDEX", "projectName": "test", "collectionName": "testCollection", "fieldName": "aString,aNumber"}
```

```json
{"type": "DROP_INDEX", "projectName": "test", "collectionName": "testCollection", "fieldName": "email"}
```

```json
{"type": "DELETE", "projectName": "test", "collectionName": "testCollection", "_id": "unique-1"}
```

Text index: a word index on one field that answers `TEXT`; listed under `textIndexes`, `analyze` names it `aString~text`

```json
{"type": "CREATE_INDEX", "projectName": "test", "collectionName": "testCollection", "fieldName": "aString", "text": true}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "analyze": true, "aggregationSteps": [{"type": "FILTER", "operator": {"fieldOperatorType": "TEXT", "field": "aString", "value": "hello"}}]}
```

```json
{"type": "REINDEX", "projectName": "test", "collectionName": "testCollection", "fieldNames": ["aString"]}
```

`text` with `unique`, with two fields or on a compound name → `400-1`

```json
{"type": "CREATE_INDEX", "projectName": "test", "collectionName": "testCollection", "fieldName": "aString", "text": true, "unique": true}
```

```json
{"type": "DROP_INDEX", "projectName": "test", "collectionName": "testCollection", "fieldName": "aString", "text": true}
```

Drop index

```json
{"type": "DROP_INDEX", "projectName": "test", "collectionName": "testCollection", "fieldName": "aString"}
```

```json
{"type": "DROP_INDEX", "projectName": "test", "collectionName": "testCollection", "fieldName": "aNumber"}
```

Reindex — rebuild field indexes from the documents, the repair for an index left stale by a failed
background update. Naming the fields rebuilds only those; omitting `fieldNames` rebuilds every
registered index on the collection.

```json
{"type": "CREATE_INDEX", "projectName": "test", "collectionName": "testCollection", "fieldName": "aNumber"}
```

```json
{"type": "REINDEX", "projectName": "test", "collectionName": "testCollection", "fieldNames": ["aNumber"]}
```

```json
{"type": "REINDEX", "projectName": "test", "collectionName": "testCollection"}
```

A field with no registered index → `404-6`

```json
{"type": "REINDEX", "projectName": "test", "collectionName": "testCollection", "fieldNames": ["neverIndexed"]}
```

`"primaryKey": true` rebuilds the collection's `pk.idx` from its page files, then its page-occupancy rows. On
a healthy collection it changes nothing and answers `rebuiltFields: []`, `unversionedEntries: 0`: the field
indexes catch up in the background for any id the rebuild found or dropped. When the old `pk.idx` could not be
read, every registered field index is rebuilt too and every entry is at version 0.

```json
{"type": "REINDEX", "projectName": "test", "collectionName": "testCollection", "primaryKey": true}
```

Adding `fieldNames` also rebuilds those fields

```json
{"type": "REINDEX", "projectName": "test", "collectionName": "testCollection", "primaryKey": true, "fieldNames": ["aNumber"]}
```

A field with no registered index → `404-6`, before `pk.idx` is touched

```json
{"type": "REINDEX", "projectName": "test", "collectionName": "testCollection", "primaryKey": true, "fieldNames": ["neverIndexed"]}
```

A page holding a line that is not a record, an `_id` twice (on one page or two), or a torn last record →
`409-15`, and `pk.idx` is left byte-identical. A request alone cannot produce that state;
`test_utils/test_storage_consistency.py` (`test_reindex_primary_key_refuses_a_duplicated_record`) does, by
appending a copy of a record to its page while the server is stopped.

Update index with new entry

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "aString": "new thing" }}
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "aString": 10 }}
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "aString": 10, "_id": "thisis-10" }}
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "aString": "ten", "_id": "thisis-10" }}
```

```json
{"type": "DELETE", "projectName": "test", "collectionName": "testCollection", "_id": "thisis-10" }
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "aString": 7 }}
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "aString": 7, "_id": "thisis-7" }}
```

```json
{"type": "DELETE", "projectName": "test", "collectionName": "testCollection", "_id": "thisis-7" }
```

```json
{"type": "DELETE", "projectName": "test", "collectionName": "testCollection", "_id": "188c2ba1-a28c-40fa-a7e2-70e3b3cd5652" }
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "aString": 15 }}
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "aString": 15, "_id": "thisis-15" }}
```

```json
{"type": "DELETE", "projectName": "test", "collectionName": "testCollection", "_id": "thisis-15" }
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "aString": 11 }}
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "aString": 11, "_id": "thisis-11" }}
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "aString": "this is now a string 11", "_id": "thisis-11" }}
```

```json
{"type": "DELETE", "projectName": "test", "collectionName": "testCollection", "_id": "thisis-11" }
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "aString": 13 }}
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "aString": 13, "_id": "thisis-13" }}
```

```json
{"type": "DELETE", "projectName": "test", "collectionName": "testCollection", "_id": "thisis-13" }
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "aString": 14}}
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "aString": 14, "_id": "thisis-14" }}
```

```json
{"type": "DELETE", "projectName": "test", "collectionName": "testCollection", "_id": "thisis-14" }
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "aString": true }}
```

```json
{"type": "DELETE", "projectName": "test", "collectionName": "testCollection", "_id": "55882e3b-a401-4a16-bea1-6477fdb36762" }
```

```json
{"type": "DELETE", "projectName": "test", "collectionName": "testCollection", "_id": "294dba55-bdbf-44c5-9f51-e44a2fa8aa5a" }
```

Search with index

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "GREATER_THAN_EQUALS", "field": "aNumber", "value": 10}}]}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "GREATER_THAN", "field": "aNumber", "value": 10}}]}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "SMALLER_THAN_EQUALS", "field": "aNumber", "value": 10}}]}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "SMALLER_THAN", "field": "aNumber", "value": 10}}]}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "IN", "field": "aString", "value": ["hola", "frescas"]}}]}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "NOT_IN", "field": "aString", "value": ["asd", "frescas"]}}]}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "GREATER_THAN", "field": "aNumber", "value": 0}}, {"type": "FILTER", "operator":{"fieldOperatorType": "SMALLER_THAN", "field": "aNumber", "value": 10}}]}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"conjunctionType":"AND","operators": [{"fieldOperatorType": "IN", "field": "aString", "value": ["AAA", "BBB"]},{"fieldOperatorType": "GREATER_THAN", "field": "aNumber", "value": 500}]}}]}
```

Close connection

```json
{"type": "CLOSE_CONNECTION"}
```

Once the server starts shutting down, any request on a connection that is still open → `503-13`, except
`ROLLBACK_TRANSACTION` and `CLOSE_CONNECTION`, which still answer so an open transaction can be released.
Send a request right after stopping the server (Ctrl+C, or `SIGTERM`) to see it.

A full background index queue holds writes back. Start a server with `backgroundQueueMaxEvents=10` and
`backgroundBacklogWaitMs=200`, create an index on `testCollection`, then send many single `SAVE`s over several
connections at once (or a burst of `BULK_SAVE`s). Once 10 events are queued, a `SAVE`, `BULK_SAVE`, `DELETE` or
`COMMIT_TRANSACTION` waits 200 ms for room and is then refused with nothing written → `503-16`. A `SAVE` inside a
transaction is buffered and answers `OK`; only its `COMMIT_TRANSACTION` is held back, and the transaction stays
open. Reads are never held back, and the same write succeeds once the queue drains.

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": {"_id": "held", "aNumber": 1}}
```

```json
{"type": "SAVE", "status": "ERROR", "message": "The background index queue is full and nothing was written; retry shortly", "errorCode": "503-16"}
```

Users and permissions

Re-authenticate after reconnecting

```json
{"type": "AUTHENTICATE", "username": "admin", "password": "Tst-Admin-9xQ2mV"}
```

Create a non-admin user with read-write access to one project, allowed to run scripts on it

```json
{"type": "CREATE_USER", "username": "Alice", "password": "secret1234", "admin": false, "globalPermissions": [], "projectPermissions": {"test": "READ_WRITE"}, "collectionPermissions": {}, "scriptPermissions": {"test": true}}
```

Create a read-only user scoped to a single collection

```json
{"type": "CREATE_USER", "username": "readonly", "password": "readonly1234", "admin": false, "globalPermissions": [], "projectPermissions": {}, "collectionPermissions": {"test|testCollection": "READ"}, "scriptPermissions": {}}
```

Create a user that can create and drop projects

```json
{"type": "CREATE_USER", "username": "dbadmin", "password": "dbadmin1234", "admin": false, "globalPermissions": ["CREATE_PROJECT", "DROP_PROJECT"], "projectPermissions": {}, "collectionPermissions": {}, "scriptPermissions": {}}
```

A user that already exists → `409-1`

```json
{"type": "CREATE_USER", "username": "readonly", "password": "readonly1234", "admin": false, "globalPermissions": [], "projectPermissions": {}, "collectionPermissions": {"test|testCollection": "READ"}, "scriptPermissions": {}}
```

A `LIST_USERS` filter that matches nobody → `404-5`

```json
{"type": "LIST_USERS", "aggregationSteps": [{"type": "FILTER", "operator": {"fieldOperatorType": "EQUALS", "field": "_id", "value": "nobody"}}]}
```

Grant Alice admin rights and update her permissions (an admin needs no script grant)

```json
{"type": "CHANGE_PERMISSIONS", "username": "Alice", "admin": true, "globalPermissions": ["CREATE_PROJECT", "DROP_PROJECT"], "projectPermissions": {}, "collectionPermissions": {}, "scriptPermissions": {}}
```

Downgrade Alice back to a regular user, keeping her script grant on `test`

```json
{"type": "CHANGE_PERMISSIONS", "username": "Alice", "admin": false, "globalPermissions": [], "projectPermissions": {"test": "READ_WRITE"}, "collectionPermissions": {}, "scriptPermissions": {"test": true}}
```

Authenticate as Alice

```json
{"type": "AUTHENTICATE", "username": "Alice", "password": "secret1234"}
```

Authenticate back as admin

```json
{"type": "AUTHENTICATE", "username": "admin", "password": "Tst-Admin-9xQ2mV"}
```

Change a user's password as admin — no `currentPassword` needed

```json
{"type": "SET_PASSWORD", "username": "Alice", "newPassword": "new_secret_1234"}
```

A user that does not exist → `404-1` (`DELETE_USER` and `CHANGE_PERMISSIONS` answer the same)

```json
{"type": "SET_PASSWORD", "username": "nobody", "newPassword": "whatever1234"}
```

Authenticate with the new password

```json
{"type": "AUTHENTICATE", "username": "Alice", "password": "new_secret_1234"}
```

A user changing their own password must prove the current one

```json
{"type": "SET_PASSWORD", "username": "Alice", "currentPassword": "new_secret_1234", "newPassword": "secret1234"}
```

The wrong current password is refused → `400-6`

```json
{"type": "SET_PASSWORD", "username": "Alice", "currentPassword": "not_the_password", "newPassword": "whatever1234"}
```

Back to admin

```json
{"type": "AUTHENTICATE", "username": "admin", "password": "Tst-Admin-9xQ2mV"}
```

Project owners — an owner has full access to the project and may drop it. Admin only; the list
replaces the current owners outright.

```json
{"type": "SET_PROJECT_OWNERS", "projectName": "test", "owners": ["Alice"]}
```

```json
{"type": "LIST_PROJECTS"}
```

A non-admin lists only the projects they own or hold a project, collection or script grant on. As Alice,
who now owns `test`:

```json
{"type": "AUTHENTICATE", "username": "Alice", "password": "secret1234"}
```

```json
{"type": "LIST_PROJECTS"}
```

```json
{"type":"LIST_PROJECTS","status":"OK","message":"Ok","projects":["test"]}
```

Back to admin, who lists every project

```json
{"type": "AUTHENTICATE", "username": "admin", "password": "Tst-Admin-9xQ2mV"}
```

An unknown user cannot be made an owner → `400-1`

```json
{"type": "SET_PROJECT_OWNERS", "projectName": "test", "owners": ["nobody"]}
```

Clear the owners again

```json
{"type": "SET_PROJECT_OWNERS", "projectName": "test", "owners": []}
```

Project quotas — a project overrides the server defaults it names, at creation or later. `null` puts a quota back to
its default, and the reply lists every quota with its effective `limit`.

```json
{"type": "CREATE_PROJECT", "projectName": "quota_test", "quotas": {"collections": 2, "services": 1, "dataBytes": 5000}}
```

```json
{"type": "SET_PROJECT_QUOTAS", "projectName": "quota_test", "quotas": {"collections": null, "procedures": 3}}
```

```json
{"type": "GET_PROJECT_STATS"}
```

Each project in the stats carries `quotas`, with `limit`, `unlimited`, `overridden` and `used` per quota.

An unknown quota, a fraction, a negative or a value below its key's minimum (`collections: 0`) → `400-63`, and so
does `SET_PROJECT_QUOTAS` without `quotas` or with an empty object

```json
{"type": "SET_PROJECT_QUOTAS", "projectName": "quota_test", "quotas": {"bogus": 1}}
```

A non-admin owner (or a `CREATE_PROJECT` user creating one) may lower a quota or raise it back to the default, never
above it → `403-8`. A user who isn't an owner, even with script `MANAGE`, → `403-1`

```json
{"type": "SET_PROJECT_QUOTAS", "projectName": "quota_test", "quotas": {"collections": 1001}}
```

Once a project's stored documents reach its `dataBytes` quota, the next `SAVE` or `BULK_SAVE` → `413-4`; deletes are
still accepted. `500-50` is a quota change that failed on disk.

```json
{"type": "DROP_PROJECT", "projectName": "quota_test"}
```

The last admin can be neither demoted → `400-5`

```json
{"type": "CHANGE_PERMISSIONS", "username": "admin", "admin": false, "globalPermissions": [], "projectPermissions": {}, "collectionPermissions": {}, "scriptPermissions": {}}
```

nor deleted → `400-4`

```json
{"type": "DELETE_USER", "username": "admin"}
```

Deleting a user signs out every connection still authenticated as them: if Alice is connected on another
connection, her next request there answers `401-1` until she authenticates again. A user created later under
the same name does not inherit those connections.

`SET_PASSWORD` signs the user out the same way: after Alice changes her own password, her other connections
answer `401-1` until they authenticate with the new one, while the connection that made the change stays
signed in. When an admin changes Alice's password, every connection of Alice's is signed out.

Delete Alice

```json
{"type": "DELETE_USER", "username": "Alice"}
```

Delete readonly

```json
{"type": "DELETE_USER", "username": "readonly"}
```

Delete dbadmin

```json
{"type": "DELETE_USER", "username": "dbadmin"}
```

Scripts (`RUN_SCRIPT`)

Scripting is on by default; with `scriptsEnabled=false` in `mpp.cfg` every `RUN_SCRIPT` below is
refused with `403-2`. A script is scoped to the request's `projectName` and may use any collection in
it; `db.name` is that project, so a script never hardcodes it.

Simplest script — the top-level `return` value comes back in `result`

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "return 1 + 1;"}
```

Console output is returned in `logs` (newest `scriptMaxLogLines` lines)

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "console.log('hello from the script');\nconsole.log('and again');\nreturn 'done';"}
```

Arguments — the optional `args` object is read through `import args from "args"`

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "import args from \"args\";\nreturn args.name + ' is ' + args.age;", "args": {"name": "Alice", "age": 30}}
```

Read a document by id

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "import db from \"db\";\nreturn db.findById(db.name, 'testCollection', 'findme');"}
```

Run an aggregation pipeline from a script

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "import db from \"db\";\nconst pipeline = [{ type: 'FILTER', operator: { fieldOperatorType: 'GREATER_THAN_EQUALS', field: 'aNumber', value: 10 } }];\nconst rows = db.aggregate(db.name, 'testCollection', pipeline);\nconsole.log(`matched ${rows.length} documents`);\nreturn rows.length;"}
```

List the collections of the scoped project

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "import db from \"db\";\nreturn db.listCollections(db.name);"}
```

Testing scripts — a script that registers tests with `node:test` answers the test report as its `result`:
`tests[]` (name, path, status, line, durationMs, logs range, error with `actual`/`expected`), `summary` and
`logLinesEmitted`. One passing and one failing test:

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "import { describe, it } from \"node:test\";\nimport assert from \"node:assert/strict\";\ndescribe(\"math\", () => {\n  it(\"adds\", () => assert.equal(1 + 1, 2));\n  it(\"fails\", () => { console.log(\"about to fail\"); assert.deepEqual({ a: 1 }, { a: 2 }); });\n});"}
```

Only the tests whose full name (`suite > test`) matches one of `args.testNamePatterns` run

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "import { describe, it } from \"node:test\";\ndescribe(\"math\", () => {\n  it(\"adds\", () => {});\n  it(\"skipped by the pattern\", () => { throw new Error(\"not run\"); });\n});", "args": {"testNamePatterns": ["^math > adds$"]}}
```

A `fetch` double: `t.mock.fetch` answers the request without touching the network (works with
`scriptFetchEnabled=false`); an unanswered request rejects with `fetch: no double answered GET <url>`

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "import { test } from \"node:test\";\nimport assert from \"node:assert/strict\";\ntest(\"rates\", async (t) => {\n  t.mock.fetch((request) => Response.json({ url: request.url, rate: 0.9 }));\n  const response = await fetch(\"https://rates.example.com/eur\");\n  assert.equal((await response.json()).rate, 0.9);\n});"}
```

Outside `RUN_SCRIPT` (a procedure called with `CALL_PROCEDURE`, a trigger...) `test()` throws
`Error: tests run only from RUN_SCRIPT`.

Save a document and read it back

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "import db from \"db\";\ndb.save(db.name, 'testCollection', { _id: 'scripted-1', scripted: true, aNumber: 42 });\nreturn db.findById(db.name, 'testCollection', 'scripted-1');"}
```

Bulk save — returns the inserted and updated ids

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "import db from \"db\";\nreturn db.bulkSave(db.name, 'testCollection', [{ _id: 'bulk-1', n: 1 }, { _id: 'bulk-2', n: 2 }]);"}
```

Delete a document (deleting one that is not there is a no-op)

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "import db from \"db\";\ndb.delete(db.name, 'testCollection', 'scripted-1');\ndb.delete(db.name, 'testCollection', 'never-existed');\nreturn db.findById(db.name, 'testCollection', 'scripted-1') === null;"}
```

Update every document matching a condition and read how many changed

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "import db from \"db\";\nreturn db.updateWhere(db.name, 'testCollection', { fieldOperatorType: 'EQUALS', field: 'from', value: 'script' }, { touched: true });"}
```

Change single fields of every match, then of one document by id (`true`, or `false` when it doesn't exist)

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "import db from \"db\";\nconst hit = { set: [{ fieldName: 'hits', operator: { type: 'SUM', operands: ['hits', 1] } }], unset: ['touched'] };\nconst many = db.update(db.name, 'testCollection', { fieldOperatorType: 'EQUALS', field: 'from', value: 'script' }, hit);\nreturn [many, db.updateById(db.name, 'testCollection', 'never-existed', hit)];"}
```

Delete every document matching a condition and read how many went

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "import db from \"db\";\nreturn db.deleteWhere(db.name, 'testCollection', { fieldOperatorType: 'EQUALS', field: 'from', value: 'script' });"}
```

Transaction spanning two collections — both writes commit together

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "import db from \"db\";\ndb.transaction(() => {\n    db.save(db.name, 'testCollection', { _id: 'tx-1', from: 'transaction' });\n    db.save(db.name, 'joinMe', { _id: 'tx-2', joinField: 99 });\n});\nreturn 'committed';"}
```

A throw inside the callback rolls the whole transaction back

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "import db from \"db\";\ntry {\n    db.transaction(() => {\n        db.save(db.name, 'testCollection', { _id: 'tx-rolled-back', from: 'transaction' });\n        throw new Error('abort');\n    });\n} catch (e) {\n    return { message: e.message, written: db.findById(db.name, 'testCollection', 'tx-rolled-back') !== null };\n}"}
```

Named exports are the result when there is no top-level `return`

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "export const total = 3;\nexport const label = 'exported';"}
```

A failed project operation throws into the script and can be caught

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "import db from \"db\";\ntry {\n    db.save(db.name, 'neverCreatedCollection', { _id: 'x' });\n    return 'wrote';\n} catch (e) {\n    return { caught: e instanceof Error, message: e.message };\n}"}
```

A script cannot leave its project — not even `admin` (caught inside the script)

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "import db from \"db\";\ntry {\n    return db.findById('admin', 'users', 'admin');\n} catch (e) {\n    return e.message;\n}"}
```

An uncaught throw fails the run with `400-9` (`logs` are still returned)

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "console.log('before the throw');\nthrow new TypeError('boom');"}
```

A syntax error also fails with `400-9`

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "function ("}
```

A tight loop exhausts `scriptInstructionBudget` → `400-11`

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "while (true) {}"}
```

Waiting past `scriptTimeoutMs` → `408-1`

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "return (async () => { await new Promise(r => setTimeout(r, 60000)); return 'never'; })();"}
```

A returned promise that never settles → `400-20`, rather than a silent `null`

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "return new Promise(() => {});"}
```

Allocating past `scriptMaxMemoryBytes` (`64Mb` by default) → `400-12`

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "const parts = [];\nwhile (true) { parts.push('x'.repeat(1000000)); }"}
```

Native recursion over deeply nested data stops at 256 levels with a catchable RangeError → `400-9`,
`"message": "RangeError: Maximum nesting depth exceeded"` (the same for `JSON.stringify`, `structuredClone`,
`flat(Infinity)` and `String()` of nested arrays)

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "return JSON.parse('['.repeat(20000) + ']'.repeat(20000)).length;"}
```

… and the script may catch it (answers `"RangeError"`)

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "let a = [];\nfor (let i = 0; i < 20000; i++) { a = [a]; }\ntry { JSON.stringify(a); } catch (e) { return e.name; }"}
```

A builtin scanning a sparse array is charged about one instruction per element → `400-11`,
`"message": "ScriptLimitError: Script exceeded its instruction budget"`, in well under the timeout

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "return new Array(2 ** 32 - 1).indexOf(1);"}
```

A BigInt result over 2^24 bits is refused before it is computed → `400-9`,
`"message": "RangeError: Maximum BigInt size exceeded"`

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "return String(3n ** 100000000n).length;"}
```

A `procedures/<name>` import whose name the wire would refuse (`..`, a backslash, under 3 or over 64
characters) never resolves → `400-9`, `"message": "Error: Cannot find module 'procedures/..'"`
(the same answer as an unknown procedure)

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "import x from 'procedures/..';\nreturn x;"}
```

`fetch` with the shipped `scriptFetchAllowlist=*` reaches public hosts only. Loopback, private, link-local
(the metadata endpoint), CGNAT and unique-local addresses are refused before any connection, by name or by
literal → `400-9`, `"message": "TypeError: fetch: host not allowed"`. Listing the exact host
(`scriptFetchAllowlist=*,127.0.0.1`) is what re-opens it.

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "return (await fetch('http://169.254.169.254/latest/meta-data/')).status;"}
```

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "return (await fetch('http://localhost:8989/')).status;"}
```

Any other network failure is the bare `fetch failed`, with no host, port or cause → `400-9`,
`"message": "TypeError: fetch failed"` (with `scriptFetchAllowlist=127.0.0.1` so the closed port is reachable)

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "return (await fetch('http://127.0.0.1:1/')).status;"}
```

More than `scriptFetchMaxConcurrent` (default `8`) fetches in flight in one run: the extra one rejects with the
catchable `TypeError: fetch: too many concurrent requests` (answers `["fetch: too many concurrent requests"]`
when the other eight are still pending, e.g. against a slow allowlisted host)

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "const all = Array.from({ length: 9 }, () => fetch('https://example.com/'));\nconst outcomes = await Promise.allSettled(all);\nreturn outcomes.filter(o => o.status === 'rejected').map(o => o.reason.message);"}
```

A result larger than `scriptMaxResultBytes` (`16Mb` by default) → `400-15`

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "return 'x'.repeat(17000000);"}
```

An array-like whose `length` is above `scriptMaxArrayLength` (`16777216` by default) handed to `apply`,
`Reflect.apply`/`construct`, `Vector.from` or `Array.fromAsync` → `400-30`, before anything is allocated (the
abort is not catchable)

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "return Math.max.apply(null, { length: 2 ** 30 });"}
```

Growing an array to a huge dense length (`a.length = N`, `a[N - 1] = x`), a shared string saved through `db.save`
many times over, or an indented `JSON.stringify` of a deep tree is charged before it allocates → `400-12`

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "const a = []; a.length = 1 << 24; return a.length;"}
```

The same holds for the holes a builtin pads past an array's dense end (`fill`, `copyWithin`, `splice`, `map`
over a sparse array-like), every value `JSON.parse` builds, BigInt results of any operator (`~x`, `x / 3n`,
`x++`…) and BigInt text (`String(x)`, `x.toString()`), and the output of `encodeURIComponent`/`escape` → `400-12`

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "const a = []; a[2 ** 24] = 1; a.fill(1, 2 ** 24 - 1, 2 ** 24); return a.length;"}
```

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "return JSON.parse('[' + '[],'.repeat(3200000) + '[]]').length;"}
```

A locale argument resolves to the closest locale the JDK ships: private-use subtags and extensions are dropped
(answers `"1.234,5"`), an unknown language formats as `scriptLocale`, and an ill-formed tag is `400-9`,
`"message": "RangeError: Incorrect locale information provided"`

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "return (1234.5).toLocaleString('de-DE-x-anything');"}
```

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "return (1).toLocaleString('en_US@@');"}
```

A source larger than `scriptMaxSourceBytes` (`256Kb` by default) → `400-10`, before anything is parsed. The
same cap refuses a `SAVE_PROCEDURE` and a pipeline `SCRIPT` operator. To try it by hand, set
`scriptMaxSourceBytes=1Kb` in `mpp.cfg` and send any script over a kilobyte.

Unknown project → `404-4`

```json
{"type": "RUN_SCRIPT", "projectName": "nosuchproject", "script": "return 1;"}
```

The reserved `admin` project cannot be scripted → `400-1`

```json
{"type": "RUN_SCRIPT", "projectName": "admin", "script": "return 1;"}
```

A missing or blank `script` → `400-1`

```json
{"type": "RUN_SCRIPT", "projectName": "test"}
```

Not allowed while a transaction is open on the connection → `409-6`

```json
{"type": "START_TRANSACTION"}
```

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "return 1;"}
```

```json
{"type": "ROLLBACK_TRANSACTION"}
```

Per-project script permissions

Admins may script any project and project owners the projects they own. Anybody else needs a grant
for that specific project in `scriptPermissions`; an absent entry or an explicit `false` is a denial.

A second project, to show that a grant does not carry over

```json
{"type": "CREATE_PROJECT", "projectName": "test2"}
```

A user allowed to script `test` only (read access to the data, script grant on `test`)

```json
{"type": "CREATE_USER", "username": "scripter", "password": "scripter1234", "admin": false, "globalPermissions": [], "projectPermissions": {"test": "READ_WRITE", "test2": "READ_WRITE"}, "collectionPermissions": {}, "scriptPermissions": {"test": true}}
```

A user with data access but no script grant at all

```json
{"type": "CREATE_USER", "username": "noscripts", "password": "noscripts1234", "admin": false, "globalPermissions": [], "projectPermissions": {"test": "READ_WRITE"}, "collectionPermissions": {}, "scriptPermissions": {}}
```

Authenticate as scripter

```json
{"type": "AUTHENTICATE", "username": "scripter", "password": "scripter1234"}
```

Allowed on the granted project

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "return 'scripter ran this';"}
```

Refused on `test2` despite having READ_WRITE there → `403-1`

```json
{"type": "RUN_SCRIPT", "projectName": "test2", "script": "return 1;"}
```

Authenticate as noscripts

```json
{"type": "AUTHENTICATE", "username": "noscripts", "password": "noscripts1234"}
```

Refused everywhere → `403-1`

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "return 1;"}
```

Back to admin

```json
{"type": "AUTHENTICATE", "username": "admin", "password": "Tst-Admin-9xQ2mV"}
```

`CHANGE_PERMISSIONS` replaces **all** permissions, so omitting `scriptPermissions` (or sending `{}`)
revokes every script grant the user had.

Revoke scripter's grant

```json
{"type": "CHANGE_PERMISSIONS", "username": "scripter", "admin": false, "globalPermissions": [], "projectPermissions": {"test": "READ_WRITE"}, "collectionPermissions": {}, "scriptPermissions": {}}
```

Grant it again, on both projects this time

```json
{"type": "CHANGE_PERMISSIONS", "username": "scripter", "admin": false, "globalPermissions": [], "projectPermissions": {"test": "READ_WRITE", "test2": "READ_WRITE"}, "collectionPermissions": {}, "scriptPermissions": {"test": true, "test2": true}}
```

An explicit `false` is a denial, not a grant

```json
{"type": "CHANGE_PERMISSIONS", "username": "scripter", "admin": false, "globalPermissions": [], "projectPermissions": {"test": "READ_WRITE"}, "collectionPermissions": {}, "scriptPermissions": {"test": false}}
```

A grant naming the reserved `admin` project is rejected → `400-1`

```json
{"type": "CHANGE_PERMISSIONS", "username": "scripter", "admin": false, "globalPermissions": [], "projectPermissions": {}, "collectionPermissions": {}, "scriptPermissions": {"admin": true}}
```

A non-boolean grant value is rejected → `400-1`

```json
{"type": "CHANGE_PERMISSIONS", "username": "scripter", "admin": false, "globalPermissions": [], "projectPermissions": {}, "collectionPermissions": {}, "scriptPermissions": {"test": "READ"}}
```

Script grants show up in `LIST_USERS`

```json
{"type": "LIST_USERS", "aggregationSteps": [{"type": "FILTER", "operator": {"fieldOperatorType": "EQUALS", "field": "_id", "value": "scripter"}}]}
```

Clean up

```json
{"type": "DELETE_USER", "username": "scripter"}
```

Clean up

```json
{"type": "DELETE_USER", "username": "noscripts"}
```

Clean up

```json
{"type": "DROP_PROJECT", "projectName": "test2"}
```

Running scripts: visibility and cancellation (admin only)

`LIST_SCRIPTS` reports every script executing right now — ad-hoc `RUN_SCRIPT`s, `CALL_PROCEDURE`s,
trigger runs and scheduled runs alike — and `CANCEL_SCRIPT` stops one by its `runId`. Both fan out to
every live member, so a run is visible and cancellable from any node, not only the one executing it.

Unlike everything else in this playbook these need **two connections**: the run has to still be in
flight when you look for it. Send the slow script on connection A, then the listing and the cancel on
connection B.

Nothing running yet — an empty `scripts` list

```json
{"type": "LIST_SCRIPTS"}
```

On connection A, a script that runs for a minute (leave it waiting)

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "export default new Promise(r => setTimeout(() => r('done'), 60000));"}
```

On connection B, the run now appears — `runId`, the `node` executing it, its `kind`, the `project`, the
`username` whose authority it runs with, and `ageMs`. On a standalone server `node` reads `local`; in a
cluster it is the executing node's `host:clusterPort`.

```json
{"type": "LIST_SCRIPTS"}
```

While it runs, admission is also visible. With `maxConcurrentScripts=1` in `mpp.cfg`, a second script on
connection B waits `scriptQueueWaitMs` (250 ms by default) for a permit and is then refused → `503-6`. The
message names the limit that refused it; `maxConcurrentScriptsPerUser` (32 by default) and
`maxConcurrentScriptsPerProject` (48 by default) refuse the same way, without waiting. A 33rd concurrent script
by the same user answers `503-6` with `(user limit)` at once, even while node-wide permits are free. The
last per-project slot is kept for the project's owners and admins: with 7 scripts of ordinary users running
in `test`, an eighth ordinary one answers `503-6` with `(project limit)` while the owner's still runs.

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "return 1;"}
```

Stop it, using the `runId` from that listing. Connection A's `RUN_SCRIPT` then answers `408-2`, and the
`runId` on its response is the same one.

```json
{"type": "CANCEL_SCRIPT", "runId": "00000000-0000-0000-0000-000000000000"}
```

Every `RUN_SCRIPT` and `CALL_PROCEDURE` response carries its own `runId`, so a caller can name its run
without listing first.

A `runId` no live node is running is not an error — the answer is `OK` with `cancelled: false`

```json
{"type": "CANCEL_SCRIPT", "runId": "00000000-0000-0000-0000-000000000000"}
```

A missing `runId` → `400-1`

```json
{"type": "CANCEL_SCRIPT"}
```

A `runId` that is not a UUID → `400-1`

```json
{"type": "CANCEL_SCRIPT", "runId": "not-a-uuid"}
```

Cancellation is not catchable and skips `finally`. Run this on connection A and cancel it from B: it
answers `408-2`, not `"caught"`, and the `finally` block never runs.

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "try {\n    while (true) {}\n} catch (e) {\n    return 'caught';\n} finally {\n    console.log('this never runs');\n}"}
```

A `CALL_PROCEDURE`, a trigger run and a scheduled run are listed the same way, with `kind` set to
`CALL_PROCEDURE`, `TRIGGER` or `SCHEDULE` and `name` naming the procedure, trigger or schedule (the
sections below install those; `name` is `null` for an ad-hoc `RUN_SCRIPT`). Cancelling a **trigger** run
drops it: its pending run record is consumed, so startup recovery will not replay it — the one place the
exactly-once trigger guarantee is deliberately waived.

Both operations are admin-only: any non-admin — even a project owner holding a `MANAGE` script grant —
gets `403-1`. The counters `running` and `cancelled` in `GET_PROJECT_STATS` report the same numbers per
node.

Live entrypoints: streams and closing them

A live entrypoint answers a browser's `EventSource` with server-sent events: its procedure calls `stream()` from the
`live` module and the server pushes the query's results again whenever they change. Save one (live entrypoints must
use `GET`):

```json
{"type": "SAVE_ENTRYPOINT", "projectName": "test", "name": "liveItems", "method": "GET", "path": "/items/live", "live": true, "procedure": {"name": "liveItems", "script": "import { stream } from \"live\";\nstream({collection: \"testCollection\", steps: []});"}}
```

Open it with `curl -N http://localhost:8990/test/items/live` and leave it open: the first lines are `retry:` and an
`id: message.<hash>` / `data: [...]` event with the documents. Save a document on another connection and a new event
arrives. `LIST_ENTRYPOINTS` shows `"live": true`, and `GET_PROJECT_STATS` now has, under project `test`,
`"liveStreams": {"open": 1, "entrypoints": [{"name": "liveItems", "open": 1}]}`.

A query naming another project answers `500` instead of a stream, even for an admin definer, and the server log says
`the 'message' query may only read project 'test'`; its `script_runs` row has `errorName` `LiveStreamRefused`:

```json
{"type": "SAVE_ENTRYPOINT", "projectName": "test", "name": "liveAdmin", "method": "GET", "path": "/items/admins", "live": true, "procedure": {"name": "liveAdmin", "script": "import { stream } from \"live\";\nstream({project: \"admin\", collection: \"users\", steps: []});"}}
```

A live entrypoint with any other method → `400-46`

```json
{"type": "SAVE_ENTRYPOINT", "projectName": "test", "name": "liveBad", "method": "POST", "path": "/items/live", "live": true, "procedureName": "liveItems"}
```

Close that entrypoint's streams. The `curl` gets `event: end` with `{"name":"message","reason":"closed by an operator"}`
and ends; the answer counts it.

```json
{"type": "CLOSE_LIVE_STREAMS", "projectName": "test", "entrypointName": "liveItems"}
```

Every live stream of the project, then (admin only) every one on the server. With nothing open, `closed` is `0`:

```json
{"type": "CLOSE_LIVE_STREAMS", "projectName": "test"}
```

```json
{"type": "CLOSE_LIVE_STREAMS"}
```

An unknown project → `404-4`

```json
{"type": "CLOSE_LIVE_STREAMS", "projectName": "nope_project"}
```

An `entrypointName` without a `projectName`, or an invalid name → `400-1`

```json
{"type": "CLOSE_LIVE_STREAMS", "entrypointName": "liveItems"}
```

A user without script `MANAGE` on the project (or any non-admin leaving out `projectName`) → `403-1`.

Debugging stored procedures

A debug session pauses the runs of a project's procedures at breakpoints, whatever started them. Like the
cancellation examples above this needs **two connections**: connection D attaches the session and receives
its event frames, connection A calls the procedure. Every `DEBUG_*` request after the attach goes on
connection D, since the session belongs to the connection that attached it. First install two procedures
on connection A:

```json
{"type": "SAVE_PROCEDURE", "projectName": "test", "name": "dbglib", "script": "export function double(x) {\n    const y = x * 2;\n    return y;\n}\n"}
```

```json
{"type": "SAVE_PROCEDURE", "projectName": "test", "name": "dbgmain", "script": "import { double } from \"procedures/dbglib\";\nimport args from \"args\";\nconst start = args.n;\nconst value = double(start);\nreturn value + 1;\n"}
```

On connection D, attach — the answer carries the `sessionId` the other requests name, and `nodes`
(`["local"]` on a standalone server)

```json
{"type": "DEBUG_ATTACH", "projectName": "test"}
```

Set a breakpoint on line 4 of `dbgmain` (the `double` call). A line with no statement moves to the next one;
line 99 answers `verified: false`. `sourceHash` is the same value `LIST_PROCEDURES` reports.

```json
{"type": "DEBUG_SET_BREAKPOINTS", "sessionId": "00000000-0000-0000-0000-000000000000", "procedureName": "dbgmain", "breakpoints": [{"line": 4}, {"line": 99}]}
```

On connection A, call it (leave it waiting)

```json
{"type": "CALL_PROCEDURE", "projectName": "test", "procedureName": "dbgmain", "args": {"n": 5}}
```

Connection D receives an event frame (not a reply: `"isEvent": true`) with `event: "stopped"`, the
`runId`, `kind: "CALL_PROCEDURE"`, `reason: "breakpoint"`, `module: "procedures/dbgmain"` and `line: 4`.
Inspect the paused run with that `runId`:

```json
{"type": "DEBUG_STACK_TRACE", "sessionId": "00000000-0000-0000-0000-000000000000", "runId": "00000000-0000-0000-0000-000000000000", "startFrame": 0, "levels": 0}
```

```json
{"type": "DEBUG_SCOPES", "sessionId": "00000000-0000-0000-0000-000000000000", "runId": "00000000-0000-0000-0000-000000000000", "frameId": 0}
```

```json
{"type": "DEBUG_VARIABLES", "sessionId": "00000000-0000-0000-0000-000000000000", "runId": "00000000-0000-0000-0000-000000000000", "variablesReference": 1}
```

```json
{"type": "DEBUG_EVALUATE", "sessionId": "00000000-0000-0000-0000-000000000000", "runId": "00000000-0000-0000-0000-000000000000", "frameId": 0, "expression": "start * 10"}
```

An expression that throws → `400-55`, with `TypeError: …` as the message

```json
{"type": "DEBUG_EVALUATE", "sessionId": "00000000-0000-0000-0000-000000000000", "runId": "00000000-0000-0000-0000-000000000000", "frameId": 0, "expression": "null.boom"}
```

Step into `double`: the answer is `Resumed`, then D receives `continued` and a new `stopped` with
`reason: "step"` and `module: "procedures/dbglib"`. `DEBUG_SOURCE` shows that module's source.

```json
{"type": "DEBUG_CONTROL", "sessionId": "00000000-0000-0000-0000-000000000000", "runId": "00000000-0000-0000-0000-000000000000", "action": "STEP_INTO"}
```

```json
{"type": "DEBUG_SOURCE", "sessionId": "00000000-0000-0000-0000-000000000000", "runId": "00000000-0000-0000-0000-000000000000", "module": "procedures/dbglib"}
```

Continue: connection A's `CALL_PROCEDURE` answers `11`, and D receives `continued` and `ended`
(`outcome: "ok"`). Asking about the run now → `409-25`.

```json
{"type": "DEBUG_CONTROL", "sessionId": "00000000-0000-0000-0000-000000000000", "runId": "00000000-0000-0000-0000-000000000000", "action": "CONTINUE"}
```

An ad-hoc `RUN_SCRIPT` has no name, so its breakpoints name the script's full text instead. Set one on
line 3; the answer carries `scriptHash` (the SHA-256 of the text) instead of `procedureName`

```json
{"type": "DEBUG_SET_BREAKPOINTS", "sessionId": "00000000-0000-0000-0000-000000000000", "script": "import args from \"args\";\nconst a = args.n;\nconst b = a * 2;\nreturn b + 1;\n", "breakpoints": [{"line": 3}]}
```

On connection A, run exactly that text (leave it waiting): D receives `stopped` with `kind: "RUN_SCRIPT"`,
`module: "main"` and `line: 3`, and `DEBUG_STACK_TRACE` shows `main` with `sourceHash` equal to `scriptHash`.
`DEBUG_SOURCE` with `module: "main"` answers the script. The same script with one character changed doesn't pause.

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "import args from \"args\";\nconst a = args.n;\nconst b = a * 2;\nreturn b + 1;\n", "args": {"n": 5}}
```

Continue it as above: the run answers `11`. Both `procedureName` and `script`, or neither → `400-1`

```json
{"type": "DEBUG_SET_BREAKPOINTS", "sessionId": "00000000-0000-0000-0000-000000000000", "procedureName": "dbgmain", "script": "return 1;", "breakpoints": []}
```

A session holds breakpoints in at most 64 different scripts; a 65th → `400-1`. A script that doesn't parse
answers every breakpoint `verified: false` with the syntax error, and an empty `breakpoints` removes the
script's breakpoints.

A `sessionId` this connection did not attach (from connection A, say) → `404-15`

```json
{"type": "DEBUG_DETACH", "sessionId": "00000000-0000-0000-0000-000000000000"}
```

`DEBUG_ATTACH` needs script `MANAGE` on the project (`403-1` otherwise). With `scriptDebugEnabled=false`
every `DEBUG_*` answers `403-7`, and with `scriptDebugMaxSessions=1` a second attach on the node answers
`503-23` (retryable). Closing connection D, or detaching, resumes every run it paused.

```json
{"type": "DEBUG_DETACH", "sessionId": "00000000-0000-0000-0000-000000000000"}
```

Recorded trigger runs: listing and resolving (admin only)

A failed after-trigger is retried up to `triggerMaxAttempts` with a doubling backoff, and then
dead-lettered: its record is kept with the last error instead of being discarded. `LIST_TRIGGER_RUNS`
finds those, `RESOLVE_TRIGGER_RUN` acts on one. Both fan out to every live member, because
`admin/trigger_runs` is not replicated and a run's record lives on exactly one node.

A run whose own transaction committed only partly (`500-33`, or `409-10` from a single remote owner) is
dead-lettered at once rather than retried. Recovery finishes that commit, so a retry would apply the
trigger body twice. This holds even when the script then throws from a timer or a promise. The record's
error starts with `CommitFenced`.

Everything still recorded — pending runs and dead letters alike

```json
{"type": "LIST_TRIGGER_RUNS"}
```

Only the ones an operator has to act on

```json
{"type": "LIST_TRIGGER_RUNS", "status": "DEAD"}
```

An unrecognised status → `400-1`

```json
{"type": "LIST_TRIGGER_RUNS", "status": "sideways"}
```

Replay one after fixing its procedure. The attempt count starts over, so the corrected run gets a full
budget rather than dead-lettering again on its first failure.

```json
{"type": "RESOLVE_TRIGGER_RUN", "runId": "00000000-0000-0000-0000-000000000000", "decision": "replay"}
```

Or give up on it for good

```json
{"type": "RESOLVE_TRIGGER_RUN", "runId": "00000000-0000-0000-0000-000000000000", "decision": "discard"}
```

A `runId` no live node holds is not an error — `OK` with `resolved: false`, the answer `CANCEL_SCRIPT`
gives for a run that has already finished. A missing `runId` or an unknown `decision` → `400-1`.

```json
{"type": "RESOLVE_TRIGGER_RUN", "runId": "abc", "decision": "maybe"}
```

Run history

Unless `scriptRunHistoryEnabled=false`, a finished run is recorded in the reserved `script_runs`
collection of the project it ran against. It is an ordinary collection to read — and refused to write.

What ran, newest first

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "script_runs", "aggregationSteps": [{"type": "SORT", "fieldName": "startedAt", "ascending": false}]}
```

Only the failures

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "script_runs", "aggregationSteps": [{"type": "FILTER", "operator": {"fieldOperatorType": "EQUALS", "field": "outcome", "value": "error"}}]}
```

Writing one by hand is refused — the collection is the server's → `400-1`

```json
{"type": "SAVE", "projectName": "test", "collectionName": "script_runs", "object": {"_id": "forged", "outcome": "ok"}}
```

Get memory & schema stats (heap usage, cache usage vs cap, OS free RAM, totals across projects/collections, plus per-collection page/index/entry breakdown) — the full report as an admin

```json
{"type": "GET_PROJECT_STATS"}
```

The same request as any other authenticated user answers `OK` with only what that user can see: the projects
`LIST_PROJECTS` shows them, the collections they own or hold `READ` on, and `totals` over that view (no `userCount`);
`memory`, `inDoubtTransactions`, `triggers`, `schedules` and `scripts` are left out. A user with only a script grant
sees the project with an empty `collections`, and one with no grant at all gets an empty `projects`

```json
{"type": "GET_PROJECT_STATS", "status": "OK", "message": "Ok", "stats": {"totals": {"projectCount": 1, "collectionCount": 1, "indexCount": 0, "pageCount": 1, "entryCount": 3, "sizeBytes": 120}, "projects": [{"name": "test", "collectionCount": 1, "indexCount": 0, "pageCount": 1, "entryCount": 3, "sizeBytes": 120, "collections": [{"name": "testCollection", "indexCount": 0, "indexes": [], "pageCount": 1, "entryCount": 3, "sizeBytes": 120}]}]}}
```

Ask which build the node runs and whether it is ready — `SERVER_INFO` is answered before `AUTHENTICATE` too, and
while the server shuts down (`state` `SHUTTING_DOWN` instead of `503-13`)

```json
{"type": "SERVER_INFO"}
```

Before authenticating, only the state

```json
{"type": "SERVER_INFO", "status": "OK", "message": "Ok", "server": {"state": "READY"}}
```

As any authenticated user, the build too (`version` is `dev` when the server does not run from a packaged jar), and
`http` with the HTTP listener's port and whether it speaks TLS, left out when `httpPort=0`

```json
{"type": "SERVER_INFO", "status": "OK", "message": "Ok", "server": {"state": "READY", "version": "1.0-SNAPSHOT", "protocolVersion": 2, "storageFormatVersion": 2, "startedAtMs": 1762790400000, "uptimeMs": 5231, "http": {"port": 8990, "tls": false}}}
```

As an admin, the node as well (`nodeId`, `aliveMembers` and `expectedSize` only when clustering is on); an internal
failure answers `500-35`

```json
{"type": "SERVER_INFO", "status": "OK", "message": "Ok", "server": {"state": "READY", "version": "1.0-SNAPSHOT", "protocolVersion": 2, "storageFormatVersion": 2, "startedAtMs": 1762790400000, "uptimeMs": 5231, "http": {"port": 8990, "tls": false}, "node": {"clusterEnabled": false, "syncWrites": true, "tlsEnabled": false}}}
```

Snapshots, what `--dump` reads a project through. Open one, change the collection from a second connection, and the
snapshot still reads what was there when it opened:

```json
{"type": "START_SNAPSHOT", "projectName": "test"}
```

```json
{"type": "START_SNAPSHOT", "status": "OK", "message": "Ok", "errorCode": null, "snapshotId": "6f1c0d2e-4b7a-4c1e-9f3a-2d5e8b7c6a10", "collectionNames": ["testCollection"]}
```

From another connection update one document, delete another and save a new one, then page the snapshot on the first
connection (`afterId` is the previous page's `lastId`; leave it out for the first page):

```json
{"type": "READ_SNAPSHOT", "projectName": "test", "collectionName": "testCollection", "snapshotId": "6f1c0d2e-4b7a-4c1e-9f3a-2d5e8b7c6a10", "limit": 2}
```

```json
{"type": "READ_SNAPSHOT", "status": "OK", "message": "Ok", "errorCode": null, "results": [{"_id": "a", "aNumber": 1}, {"_id": "b", "aNumber": 2}], "lastId": "b", "done": false}
```

The updated and the deleted documents come back as they were, the new one never does, and a page can be shorter than
`limit` while `done` is `false`. Release it when done:

```json
{"type": "RELEASE_SNAPSHOT", "projectName": "test", "snapshotId": "6f1c0d2e-4b7a-4c1e-9f3a-2d5e8b7c6a10"}
```

The same id from another connection, or after the release, an idle `snapshotIdleTimeoutMs` (5 minutes) or a restart
→ `404-13`:

```json
{"type": "READ_SNAPSHOT", "status": "NOT_FOUND", "message": "The snapshot does not exist: it was released or expired, or it belongs to another connection", "errorCode": "404-13"}
```

Writes past `snapshotMaxBytes` while it is open (start a server with `snapshotMaxBytes=64kb` and bulk-update 400
documents of 200 bytes), a `DROP_COLLECTION` of one of its collections or a `REINDEX` with `"primaryKey": true` abort it;
the writes themselves answer `OK`, and every read of the snapshot until it is released → `409-17` with the reason:

```json
{"type": "READ_SNAPSHOT", "status": "ERROR", "message": "The snapshot was aborted and holds nothing any more; open a new one: it passed snapshotMaxBytes (65536 bytes) keeping the old versions of the documents written since it was opened", "errorCode": "409-17"}
```

A `START_SNAPSHOT` past `snapshotMaxOpen` (4) open snapshots on the node → `503-22` (retryable); one while a transaction
on another connection holds a collection of the project for longer than `transactionLockTimeoutMs` → `409-5`; a `START_SNAPSHOT` or
`READ_SNAPSHOT` on a collection fenced by an unfinished commit → `503-18` without waiting out that timeout; any of the
three inside a transaction → `409-6`.

```json
{"type": "START_SNAPSHOT", "status": "ERROR", "message": "The server holds the maximum number of open snapshots; retry shortly", "errorCode": "503-22"}
```

Custom types

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "_id": "aTimeTest", "aTime": "#time(12:00:00)" }}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "EQUALS", "field": "aTime", "value": "#time(12:00:00)"}}]}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "NOT_EQUALS", "field": "aTime", "value": "#time(12:00:01)"}}]}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "GREATER_THAN", "field": "aTime", "value": "#time(11:59:59)"}}]}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "GREATER_THAN_EQUALS", "field": "aTime", "value": "#time(12:00:00)"}}]}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "SMALLER_THAN", "field": "aTime", "value": "#time(12:00:01)"}}]}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "SMALLER_THAN_EQUALS", "field": "aTime", "value": "#time(12:00:00)"}}]}
```

```json
{"type": "CREATE_INDEX", "projectName": "test", "collectionName": "testCollection", "fieldName": "aTime"}
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "_id": "aTimeTest", "aTime": 12 }}
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "_id": "aDatetimeTest", "aDatetime": "#datetime(2024-07-12T12:00:00)" }}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "EQUALS", "field": "aDatetime", "value": "#datetime(2024-07-12T12:00:00)"}}]}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "NOT_EQUALS", "field": "aDatetime", "value": "#datetime(2024-07-12T12:00:01)"}}]}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "GREATER_THAN", "field": "aDatetime", "value": "#datetime(2024-07-12T11:59:59)"}}]}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "GREATER_THAN_EQUALS", "field": "aDatetime", "value": "#datetime(2024-07-12T12:00:00)"}}]}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "SMALLER_THAN", "field": "aDatetime", "value": "#datetime(2024-07-12T12:00:01)"}}]}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator":{"fieldOperatorType": "SMALLER_THAN_EQUALS", "field": "aDatetime", "value": "#datetime(2024-07-12T12:00:00)"}}]}
```

```json
{"type": "CREATE_INDEX", "projectName": "test", "collectionName": "testCollection", "fieldName": "aDatetime"}
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": { "_id": "aDatetimeTest", "aDatetime": "#time(12:00:00)" }}
```

Geo points are `#geo(latitude,longitude)`. `distance` compares the distance in metres to a target point;
`within` keeps points inside a polygon given as its corners in order.

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": {"_id": "geo-near", "location": "#geo(40.0,-74.0)"}}
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": {"_id": "geo-far", "location": "#geo(41.0,-74.0)"}}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator": {"customOperatorName": "distance", "field": "location", "value": "#geo(40.001,-74.0)", "comparator": "SMALLER_THAN", "distance": 1000}}]}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator": {"customOperatorName": "within", "field": "location", "polygon": ["#geo(39.9,-74.1)", "#geo(39.9,-73.9)", "#geo(40.1,-73.9)", "#geo(40.1,-74.1)"]}}]}
```

Vectors are `#vector(...)`. `nearest` returns the `k` documents most similar to the query by cosine
similarity. It is an approximate search by default, so it can miss a document a full scan would rank;
`exact: true` scans every document instead.

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": {"_id": "vec-a", "embedding": "#vector(1.0,0.0)"}}
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": {"_id": "vec-b", "embedding": "#vector(0.0,1.0)"}}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator": {"customOperatorName": "nearest", "field": "embedding", "value": "#vector(0.9,0.1)", "k": 1}}]}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator": {"customOperatorName": "nearest", "field": "embedding", "value": "#vector(0.9,0.1)", "k": 1, "exact": true}}]}
```

Index-backed aggregations

The `GROUP_BY`, `JOIN`, `SORT`, and `DISTINCT` steps use a field index when one exists on the step's field and the step is the first step in the pipeline. Create an index on the field, then run the step as the only step to exercise the index path (the same commands return the same results with or without the index — the index just makes them faster).

```json
{"type": "CREATE_INDEX", "projectName": "test", "collectionName": "testCollection", "fieldName": "aNumber"}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "DISTINCT", "fieldName": "aNumber"}]}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "GROUP_BY", "fieldName": "aNumber"}]}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "SORT", "fieldName": "aNumber", "ascending": true}]}
```

```json
{"type": "CREATE_INDEX", "projectName": "test", "collectionName": "joinMe", "fieldName": "joinField"}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "JOIN", "joinCollection": "joinMe", "localField": "aNumber", "remoteField": "joinField", "asField": "joined"}]}
```

Schema validation

A collection may carry one draft-2020-12 JSON Schema. It is checked before the write commits, so a
non-compliant document is rejected rather than stored. Admin or project owner only.

```json
{"type": "CREATE_COLLECTION", "projectName": "test", "collectionName": "people"}
```

```json
{"type": "SAVE_SCHEMA", "projectName": "test", "collectionName": "people", "schema": {"type": "object", "required": ["name", "age"], "properties": {"name": {"type": "string", "minLength": 1}, "age": {"type": "integer", "minimum": 0}}, "additionalProperties": false}}
```

A compliant document is stored

```json
{"type": "SAVE", "projectName": "test", "collectionName": "people", "object": {"_id": "p1", "name": "Alice", "age": 30}}
```

A non-compliant one is refused → `400-7`

```json
{"type": "SAVE", "projectName": "test", "collectionName": "people", "object": {"_id": "p2", "name": "", "age": -1}}
```

An unknown property is refused too, since `additionalProperties` is false → `400-7`

```json
{"type": "SAVE", "projectName": "test", "collectionName": "people", "object": {"_id": "p3", "name": "Bob", "age": 40, "extra": true}}
```

`BULK_SAVE` is validated the same way → `400-7`

```json
{"type": "BULK_SAVE", "projectName": "test", "collectionName": "people", "objects": [{"name": "Carol", "age": 20}, {"name": "Dave"}]}
```

A schema that is not itself valid is refused → `400-8`

```json
{"type": "SAVE_SCHEMA", "projectName": "test", "collectionName": "people", "schema": {"type": "not-a-type"}}
```

A schema the server cannot read never lets a write through unvalidated: every `SAVE` and `BULK_SAVE` to the
collection → `503-11` until the schema is saved again or deleted. To see it, stop the server, replace
`<filePath>/test/people/people-schema.json` with text that is not JSON, and start it again.

Validation is bounded by `schemaValidationBudget` (5000000 steps by default). Replace the schema with one whose
`pattern` backtracks catastrophically on a long run of `x` that does not end in `y`

```json
{"type": "SAVE_SCHEMA", "projectName": "test", "collectionName": "people", "schema": {"type": "object", "properties": {"name": {"type": "string", "pattern": "(x+x+)+y"}}}}
```

A cheap document that matches still saves

```json
{"type": "SAVE", "projectName": "test", "collectionName": "people", "object": {"_id": "p4", "name": "xxy"}}
```

A name of 120 `x` followed by `!` exhausts the budget and is refused at once (a longer one used to run for
minutes under the collection write lock) → `400-23`, and nothing is written. A `BULK_SAVE` holding it and the
same `SAVE` inside a transaction (the transaction stays open) are refused the same way; a before trigger
returning it is refused with `400-21`, naming the budget

```json
{"type": "SAVE", "projectName": "test", "collectionName": "people", "object": {"_id": "p5", "name": "xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx!"}}
```

```json
{"type": "SAVE", "status": "ERROR", "message": "Schema validation exceeded its evaluation budget", "errorCode": "400-23"}
```

A schema whose `$ref`s expand to more than 100000 nodes is refused at save → `400-24`, and the schema in force
is unchanged. Each level of this chain references the next one twice, so it doubles per level: the 17 levels shown
are past the limit, 12 would be accepted

```json
{"type": "SAVE_SCHEMA", "projectName": "test", "collectionName": "people", "schema": {"$ref": "#/$defs/d0", "$defs": {"d0": {"allOf": [{"$ref": "#/$defs/d1"}, {"$ref": "#/$defs/d1"}]}, "d1": {"allOf": [{"$ref": "#/$defs/d2"}, {"$ref": "#/$defs/d2"}]}, "d2": {"allOf": [{"$ref": "#/$defs/d3"}, {"$ref": "#/$defs/d3"}]}, "d3": {"allOf": [{"$ref": "#/$defs/d4"}, {"$ref": "#/$defs/d4"}]}, "d4": {"allOf": [{"$ref": "#/$defs/d5"}, {"$ref": "#/$defs/d5"}]}, "d5": {"allOf": [{"$ref": "#/$defs/d6"}, {"$ref": "#/$defs/d6"}]}, "d6": {"allOf": [{"$ref": "#/$defs/d7"}, {"$ref": "#/$defs/d7"}]}, "d7": {"allOf": [{"$ref": "#/$defs/d8"}, {"$ref": "#/$defs/d8"}]}, "d8": {"allOf": [{"$ref": "#/$defs/d9"}, {"$ref": "#/$defs/d9"}]}, "d9": {"allOf": [{"$ref": "#/$defs/d10"}, {"$ref": "#/$defs/d10"}]}, "d10": {"allOf": [{"$ref": "#/$defs/d11"}, {"$ref": "#/$defs/d11"}]}, "d11": {"allOf": [{"$ref": "#/$defs/d12"}, {"$ref": "#/$defs/d12"}]}, "d12": {"allOf": [{"$ref": "#/$defs/d13"}, {"$ref": "#/$defs/d13"}]}, "d13": {"allOf": [{"$ref": "#/$defs/d14"}, {"$ref": "#/$defs/d14"}]}, "d14": {"allOf": [{"$ref": "#/$defs/d15"}, {"$ref": "#/$defs/d15"}]}, "d15": {"allOf": [{"$ref": "#/$defs/d16"}, {"$ref": "#/$defs/d16"}]}, "d16": {"allOf": [{"$ref": "#/$defs/d17"}, {"$ref": "#/$defs/d17"}]}, "d17": {"type": "object"}}}}
```

```json
{"type": "SAVE_SCHEMA", "status": "ERROR", "message": "The schema expands past the complexity limit: it expands to more than 100000 schema nodes once its references are followed", "errorCode": "400-24"}
```

A schema holding a `pattern` value or a `patternProperties` key longer than `schemaMaxPatternLength` (4096
characters) is refused at save → `400-31`, and the schema in force is unchanged. Save one whose `pattern` is 4097
`a`s (build it with `"a" * 4097` in a script; it is too long to show here)

```json
{"type": "SAVE_SCHEMA", "status": "ERROR", "message": "A schema regular expression exceeds the maximum length: a pattern is longer than 4096 characters", "errorCode": "400-31"}
```

A schema holding more than `schemaMaxPatterns` (256) regular expressions — `pattern` values plus `patternProperties`
keys, counted through `$ref`s — is refused at save → `400-39`, before any of them is compiled. Save one with 257
properties, each with its own `pattern` (build it in a script)

```json
{"type": "SAVE_SCHEMA", "status": "ERROR", "message": "The schema has more regular expressions than allowed: it has more than 256 patterns", "errorCode": "400-39"}
```

`CREATE_COLLECTION` in a project that already holds `maxCollectionsPerProject` (default 1 000) collections →
`400-40`. Re-creating a collection that already exists is always allowed:

```json
{"type": "CREATE_COLLECTION", "status": "ERROR", "message": "The project has the maximum number of collections (1000)", "errorCode": "400-40"}
```

`CREATE_PROJECT` when the server already holds `maxProjects` (default 1 000) user projects → `400-41`:

```json
{"type": "CREATE_PROJECT", "status": "ERROR", "message": "The server has the maximum number of projects (1000)", "errorCode": "400-41"}
```

`CREATE_INDEX` on a collection that already holds `maxIndexesPerCollection` (default 64) field indexes → `400-42`.
Re-creating an index that already exists is always allowed:

```json
{"type": "CREATE_INDEX", "status": "ERROR", "message": "The collection has the maximum number of indexes (64)", "errorCode": "400-42"}
```

A `DELETE` whose `condition` matches more than `deleteMaxMatches` (default 100 000) documents → `400-44`; nothing is
deleted:

```json
{"type": "DELETE", "status": "ERROR", "message": "The delete condition matches more documents than allowed", "errorCode": "400-44"}
```

A `SAVE` whose `condition` matches more than `updateMaxMatches` (default 100 000) documents → `400-45`; nothing is
written:

```json
{"type": "SAVE", "status": "ERROR", "message": "The update condition matches more documents than allowed", "errorCode": "400-45"}
```

A line that is not a valid command (not a JSON object, no known `type`, a field of the wrong shape) → `400-43`. When the
`type` could be read the reply carries it; otherwise `type` is `null`. The connection stays open:

```json
{"type": "AGGREGATE", "status": "ERROR", "message": "The command is not valid", "errorCode": "400-43"}
```

Comparing a literal or a backreference charges one budget step per 64 characters compared, so `"^(a*)\\1b$"` as a
`pattern` and a SAVE of 100 000 `a`s answers `400-23` within a second or two instead of spending minutes of CPU.

The budget covers the whole request, so a `BULK_SAVE` shares one `schemaValidationBudget` across its documents:
documents that each pass alone can together exhaust it → `400-23`, and nothing of the batch is written.

A catastrophic `RegExp` in a script is bounded by the script's instruction budget, deadline and cancellation like
any runaway loop → `408-1` after `scriptTimeoutMs` with the shipped defaults (`400-11` when `scriptInstructionBudget` runs out
first; regex work costs one instruction per 64 matcher steps), instead of running unbounded

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "return /(x+x+)+y/.test('x'.repeat(800) + '!');"}
```

Read the schema back — `READ` on the collection is enough

```json
{"type": "GET_SCHEMA", "projectName": "test", "collectionName": "people"}
```

A collection that does not exist → `404-11`; a user without access to the collection → `403-1`

```json
{"type": "GET_SCHEMA", "projectName": "test", "collectionName": "ghosts"}
```

```json
{"type": "GET_SCHEMA", "status": "NOT_FOUND", "message": "Collection 'ghosts' not found", "errorCode": "404-11"}
```

Remove the schema — idempotent, so sending it twice still returns OK

```json
{"type": "DELETE_SCHEMA", "projectName": "test", "collectionName": "people"}
```

```json
{"type": "DELETE_SCHEMA", "projectName": "test", "collectionName": "people"}
```

With no schema, `GET_SCHEMA` → `404-12`

```json
{"type": "GET_SCHEMA", "projectName": "test", "collectionName": "people"}
```

```json
{"type": "GET_SCHEMA", "status": "NOT_FOUND", "message": "The collection has no schema", "errorCode": "404-12"}
```

The write that was refused above now succeeds

```json
{"type": "SAVE", "projectName": "test", "collectionName": "people", "object": {"_id": "p2", "name": "", "age": -1}}
```

Live queries (`LISTEN`)

The server runs the aggregation once, answers with a `listenId` and a `resultHash`, then pushes an
updated result set to the same connection whenever the collection changes the results. The pushes
arrive unsolicited, so read the socket after each write below rather than expecting one reply per
request.

```json
{"type": "LISTEN", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator": {"fieldOperatorType": "EQUALS", "field": "watched", "value": true}}]}
```

This write changes the result set, so a push follows

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": {"_id": "watch-1", "watched": true}}
```

So does this one

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": {"_id": "watch-2", "watched": true}}
```

This one does not match the filter, so nothing is pushed

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": {"_id": "watch-3", "watched": false}}
```

An empty pipeline watches the whole collection. The array is required, so omitting it is `400-1`.

```json
{"type": "LISTEN", "projectName": "test", "collectionName": "joinMe", "aggregationSteps": []}
```

```json
{"type": "LISTEN", "projectName": "test", "collectionName": "joinMe"}
```

A script anywhere in a `LISTEN` pipeline → `400-19`, since it would run again on every write

```json
{"type": "LISTEN", "projectName": "test", "collectionName": "testCollection", "aggregationSteps": [{"type": "FILTER", "operator": {"script": "export default (doc) => doc.aNumber > 5;"}}]}
```

Cancel a subscription (use a `listenId` from a response above). Once its answer arrives, nothing more is pushed
for that `listenId`.

```json
{"type": "STOP_LISTEN", "listenId": "550e8400-e29b-41d4-a716-446655440000"}
```

An unknown id → `404-7`

```json
{"type": "STOP_LISTEN", "listenId": "00000000-0000-0000-0000-000000000000"}
```

A listen the server ends on its own is told so with one final frame, `410-1`, after which nothing more is
pushed for that `listenId`. That happens when a collection it reads (its own or a `JOIN` target) is dropped,
when its project is dropped, or when the listening user loses read access. Listen on a scratch collection,
then drop it from another connection:

```json
{"type": "CREATE_COLLECTION", "projectName": "test", "collectionName": "listenDropped"}
```

```json
{"type": "LISTEN", "projectName": "test", "collectionName": "listenDropped", "aggregationSteps": []}
```

```json
{"type": "DROP_COLLECTION", "projectName": "test", "collectionName": "listenDropped"}
```

The listening connection receives:

```json
{"type": "LISTEN", "status": "NOT_FOUND", "errorCode": "410-1", "message": "The listen ended: a collection it reads was dropped", "listenId": "550e8400-e29b-41d4-a716-446655440000"}
```

After that, `STOP_LISTEN` with that id → `404-7`. A `STOP_LISTEN` or a closed connection ends a listen
without the final frame.

Transactions

A transaction is scoped to the connection: every write between `START_TRANSACTION` and
`COMMIT_TRANSACTION` is buffered and applied atomically. Reads inside it see the buffered writes.
Any authenticated user may open one. Starting, committing and rolling back need no grant, but each
buffered write or read is still authorized on its own, so a write the user could not make outside the
transaction is refused inside it too → `403-1`.

```json
{"type": "START_TRANSACTION"}
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": {"_id": "tx-commit-1", "committed": true}}
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "joinMe", "object": {"_id": "tx-commit-2", "joinField": 77}}
```

A read inside the transaction sees its own buffered write

```json
{"type": "FIND_BY_ID", "projectName": "test", "collectionName": "testCollection", "_id": "tx-commit-1"}
```

Commit — both collections are written together

```json
{"type": "COMMIT_TRANSACTION"}
```

```json
{"type": "FIND_BY_ID", "projectName": "test", "collectionName": "joinMe", "_id": "tx-commit-2"}
```

Rollback discards everything buffered

```json
{"type": "START_TRANSACTION"}
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": {"_id": "tx-discarded", "committed": false}}
```

```json
{"type": "ROLLBACK_TRANSACTION"}
```

Nothing was written → `404-2`

```json
{"type": "FIND_BY_ID", "projectName": "test", "collectionName": "testCollection", "_id": "tx-discarded"}
```

Starting a second transaction on the same connection → `409-3`

```json
{"type": "START_TRANSACTION"}
```

```json
{"type": "START_TRANSACTION"}
```

```json
{"type": "ROLLBACK_TRANSACTION"}
```

Committing with none open → `409-4`

```json
{"type": "COMMIT_TRANSACTION"}
```

A buffered write takes its collection's write lock and keeps it until the transaction ends. Another
transaction that cannot get that lock within `transactionLockTimeoutMs` (5 s by default) → `409-5`, and its
transaction is aborted. This needs two connections. On connection A:

```json
{"type": "START_TRANSACTION"}
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": {"_id": "tx-lock-a", "holder": "A"}}
```

On connection B, the same collection → `409-5` after the timeout

```json
{"type": "START_TRANSACTION"}
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": {"_id": "tx-lock-b", "holder": "B"}}
```

B's transaction is now unusable: anything but `COMMIT_TRANSACTION`, `ROLLBACK_TRANSACTION` and
`CLOSE_CONNECTION` → `409-9`, and a `COMMIT_TRANSACTION` answers `409-9` too and ends it

```json
{"type": "FIND_BY_ID", "projectName": "test", "collectionName": "testCollection", "_id": "findme"}
```

```json
{"type": "COMMIT_TRANSACTION"}
```

Back on connection A

```json
{"type": "ROLLBACK_TRANSACTION"}
```

If connection A had sat silent for longer than `transactionIdleTimeoutMs` (30 s by default) before that
`ROLLBACK_TRANSACTION`, the server would already have rolled its transaction back and released the lock, and
the rollback answers `409-16` instead (see below).

A transaction left idle longer than `transactionIdleTimeoutMs` (30 s by default) is rolled back by the server:
its buffered writes are discarded, its locks released, and the connection stays open. The next request on
that connection, whatever it is except `CLOSE_CONNECTION` or `SERVER_INFO`, → `409-16` once and is not executed; the one after
is served normally. Start a transaction and buffer a write

```json
{"type": "START_TRANSACTION"}
```

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": {"_id": "tx-idle", "holder": "idle"}}
```

wait more than 30 s, then send any request, for example the same `SAVE` again. The answer:

```json
{"type": "SAVE", "status": "ERROR", "message": "The transaction was rolled back after being idle too long", "errorCode": "409-16"}
```

`tx-idle` was not written. Sending the `SAVE` once more writes it as an ordinary standalone save.

In a cluster a transaction can touch collections owned by different nodes, and a few more answers appear:

- `409-7` — a participant could not prepare (it lost quorum, lost ownership of a collection it buffered, or
  never answered), so the commit was aborted everywhere.
- `409-10` — part of the commit did not apply, the owner stopped waiting for it, or its answer never reached
  this node. Recovery re-drives it; re-sending `COMMIT_TRANSACTION` finishes a commit that was already decided
  (even without a quorum, answering `503-3` until the replicas are reachable), and within `tombstoneRetentionMs`
  (one day by default) a re-send reports how it ended, also after the owner restarted.
- `409-12` — a previous transaction on this connection is still being resolved on a participant; retry
  once it finishes.
- `409-13` — a participant no longer holds this transaction's writes (it restarted, or reaped the session
  of an edge it saw as gone), or never saw them. The transaction can only be rolled back and retried.
- `409-14` — a `ROLLBACK_TRANSACTION` sent after a `409-10` commit that in fact committed on its owner.
- `421-3` — a read inside the transaction (a `JOIN` included) touches collections whose buffered writes
  live on different nodes, so no single node can answer it with the transaction's own writes.

In-doubt distributed transactions (admin only, clustering). Lists every prepared 2PC transaction the
cluster still holds — the input to a manual resolution. On a standalone node the list is empty.

```json
{"type": "LIST_TRANSACTIONS"}
```

Force a decision on an in-doubt transaction, using a `dtxId` from the listing above. Only for a
transaction whose coordinator is gone for good — the decision is broadcast to every member.

```json
{"type": "RESOLVE_TRANSACTION", "dtxId": "00000000-0000-0000-0000-000000000000", "decision": "commit"}
```

```json
{"type": "RESOLVE_TRANSACTION", "dtxId": "00000000-0000-0000-0000-000000000000", "decision": "abort"}
```

A decision other than commit/abort → `400-1`

```json
{"type": "RESOLVE_TRANSACTION", "dtxId": "00000000-0000-0000-0000-000000000000", "decision": "maybe"}
```

Stored procedures

A named script, stored with its project and called by name. Installing one needs admin, project
ownership, or `scriptPermissions` of `MANAGE` on that project; calling one needs `RUN`. Changing one
that another user's trigger, before hook or schedule runs is refused with `403-4` (see Triggers). The source is
parsed at save time, so a broken body is refused here rather than on somebody else's first call.

```json
{"type": "SAVE_PROCEDURE", "projectName": "test", "name": "recalcTotals", "script": "import db from \"db\";\nimport args from \"args\";\nconst o = db.findById(db.name, 'testCollection', args.id);\nreturn o === null ? 0 : o.aNumber * 2;", "description": "doubles aNumber"}
```

Call it — the response carries `result`, `logs` and `logsTruncated`, like `RUN_SCRIPT`

```json
{"type": "CALL_PROCEDURE", "projectName": "test", "procedureName": "recalcTotals", "args": {"id": "findme"}}
```

List them — metadata only (`sourceHash` only for callers with script `MANAGE`, ownership or admin)

```json
{"type": "LIST_PROCEDURES", "projectName": "test"}
```

`includeSource` adds the body (needs script `MANAGE`, ownership or admin; `READ` alone answers `403-6`)

```json
{"type": "LIST_PROCEDURES", "projectName": "test", "includeSource": true}
```

Re-saving replaces the procedure and bumps its `version`

```json
{"type": "SAVE_PROCEDURE", "projectName": "test", "name": "recalcTotals", "script": "import args from \"args\";\nreturn 'version two saw ' + args.id;"}
```

```json
{"type": "CALL_PROCEDURE", "projectName": "test", "procedureName": "recalcTotals", "args": {"id": "findme"}}
```

`ifVersion` is optimistic concurrency — a stale value is refused with `409-8`

```json
{"type": "SAVE_PROCEDURE", "projectName": "test", "name": "recalcTotals", "script": "return 1;", "ifVersion": 99}
```

`ifVersion: 0` requires that the procedure does not exist yet → `409-8`

```json
{"type": "SAVE_PROCEDURE", "projectName": "test", "name": "recalcTotals", "script": "return 1;", "ifVersion": 0}
```

A body that does not parse is refused at save time → `400-13`

```json
{"type": "SAVE_PROCEDURE", "projectName": "test", "name": "brokenProc", "script": "return (;"}
```

A disabled procedure is not callable → `404-8`

```json
{"type": "SAVE_PROCEDURE", "projectName": "test", "name": "disabledProc", "script": "return 1;", "enabled": false}
```

```json
{"type": "CALL_PROCEDURE", "projectName": "test", "procedureName": "disabledProc", "args": {}}
```

Calling one that was never installed → `404-8`

```json
{"type": "CALL_PROCEDURE", "projectName": "test", "procedureName": "neverInstalled", "args": {}}
```

Importing a stored procedure as a module — a library is a procedure that `export`s instead of
returning, imported with `procedures/<name>` (only this project's, and only if it is enabled)

```json
{"type": "SAVE_PROCEDURE", "projectName": "test", "name": "money", "script": "export function cents(n) { return Math.round(n * 100); }"}
```

```json
{"type": "SAVE_PROCEDURE", "projectName": "test", "name": "totalCents", "script": "import { cents } from \"procedures/money\";\nimport args from \"args\";\nreturn cents(args.amount);"}
```

```json
{"type": "CALL_PROCEDURE", "projectName": "test", "procedureName": "totalCents", "args": {"amount": 12.345}}
```

Installing a procedure whose import does not resolve is refused → `400-18` (so libraries go in first)

```json
{"type": "SAVE_PROCEDURE", "projectName": "test", "name": "brokenImport", "script": "import { nope } from \"procedures/absent\";\nexport const x = nope;"}
```

A script may import one too

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "import { cents } from \"procedures/money\";\nreturn cents(3.5);"}
```

An unknown module is a catchable error, so the specifier can be probed → `Cannot find module 'procedures/nope'`

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "try { await import(\"procedures/nope\"); return 'resolved'; } catch (e) { return e.message; }"}
```

A procedure written with a top-level `return` is callable but imports as `undefined` — only `export`ed
bindings cross a module boundary

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "import lib from \"procedures/totalCents\";\nreturn typeof lib;"}
```

Delete — idempotent, so sending it twice still returns OK

```json
{"type": "DELETE_PROCEDURE", "projectName": "test", "name": "disabledProc"}
```

```json
{"type": "DELETE_PROCEDURE", "projectName": "test", "name": "disabledProc"}
```

Triggers

A trigger runs a stored procedure after a committed write. It fires asynchronously, so it cannot
reject or modify the write — use a collection schema for that — and it runs with the authority of
whoever installed it (`definer`), not the writer's. Installing, deleting or testing one needs admin,
ownership, or `MANAGE` together with `READ_WRITE` on the collection. Triggers fire by default; set
`triggersEnabled=false` in `mpp.cfg` to stop them (and before hooks). The DDL below works either way.

The procedure a trigger will call — its `args` carry the event, the document and who wrote it

```json
{"type": "CREATE_COLLECTION", "projectName": "test", "collectionName": "auditLog"}
```

```json
{"type": "SAVE_PROCEDURE", "projectName": "test", "name": "auditWrite", "script": "import db from \"db\";\nimport args from \"args\";\ndb.save(db.name, 'auditLog', { _id: args.id + '-' + args.firedAt, event: args.event, by: args.actingUser, definer: args.definer });\nreturn 'audited';"}
```

Install it on the collection

```json
{"type": "SAVE_TRIGGER", "projectName": "test", "collectionName": "testCollection", "name": "auditWrites", "events": ["CREATED", "UPDATED", "DELETED"], "procedureName": "auditWrite", "mode": "document", "allowCascade": false, "enabled": true}
```

This write fires it — check `auditLog` a moment later

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": {"_id": "triggered-1", "n": 1}}
```

```json
{"type": "AGGREGATE", "projectName": "test", "collectionName": "auditLog", "aggregationSteps": [{"type": "COUNT"}]}
```

Batch mode — one run for a whole `BULK_SAVE`, with `documents` instead of `id`/`document`

```json
{"type": "SAVE_PROCEDURE", "projectName": "test", "name": "auditBatch", "script": "import db from \"db\";\nimport args from \"args\";\ndb.save(db.name, 'auditLog', { _id: 'batch-' + args.firedAt, count: args.documents.length });\nreturn 'audited';"}
```

```json
{"type": "SAVE_TRIGGER", "projectName": "test", "collectionName": "joinMe", "name": "auditBatchWrites", "events": ["CREATED"], "procedureName": "auditBatch", "mode": "batch"}
```

```json
{"type": "BULK_SAVE", "projectName": "test", "collectionName": "joinMe", "objects": [{"joinField": 1}, {"joinField": 2}]}
```

A trigger with its own run timeout — 15 s instead of `triggerTimeoutMs` (5 s), for a procedure that calls out. It is
capped by `triggerMaxTimeoutMs` (300000), and `LIST_TRIGGERS` shows it

```json
{"type": "SAVE_TRIGGER", "projectName": "test", "collectionName": "testCollection", "name": "slowAudit", "events": ["CREATED"], "procedureName": "auditWrite", "timeoutMs": 15000}
```

A negative `timeoutMs`, one above `triggerMaxTimeoutMs`, or any `timeoutMs` on a before trigger (it runs within
`beforeHookTimeoutMs`) → `400-14`

```json
{"type": "SAVE_TRIGGER", "projectName": "test", "collectionName": "testCollection", "name": "negativeTimeout", "events": ["CREATED"], "procedureName": "auditWrite", "timeoutMs": -1}
```

```json
{"type": "SAVE_TRIGGER", "projectName": "test", "collectionName": "testCollection", "name": "hugeTimeout", "events": ["CREATED"], "procedureName": "auditWrite", "timeoutMs": 300001}
```

```json
{"type": "SAVE_TRIGGER", "status": "ERROR", "message": "The trigger definition is not valid: timeoutMs must not exceed triggerMaxTimeoutMs (300000 ms)", "errorCode": "400-14"}
```

```json
{"type": "SAVE_TRIGGER", "projectName": "test", "collectionName": "testCollection", "name": "timedBefore", "events": ["CREATED"], "procedureName": "auditWrite", "timing": "before", "timeoutMs": 1000}
```

A **before** trigger runs synchronously, before the write, and may veto it or replace the document

```json
{"type": "SAVE_PROCEDURE", "projectName": "test", "name": "normalizeOrder", "script": "export default function (doc, ctx) {\n  if (doc.qty < 0) { throw new Error('qty must not be negative'); }\n  if (ctx.event === 'DELETED') { return; }\n  return { ...doc, total: doc.qty * 10 };\n}"}
```

```json
{"type": "SAVE_TRIGGER", "projectName": "test", "collectionName": "testCollection", "name": "normalizeOrder", "events": ["CREATED", "UPDATED"], "procedureName": "normalizeOrder", "timing": "before"}
```

The stored document carries the computed field — no polling, the hook ran before the commit

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": {"_id": "beforeHooked", "qty": 3}}
```

```json
{"type": "FIND_BY_ID", "projectName": "test", "collectionName": "testCollection", "_id": "beforeHooked"}
```

A document the hook throws on is refused → `400-21`, and nothing is written

```json
{"type": "SAVE", "projectName": "test", "collectionName": "testCollection", "object": {"_id": "beforeRejected", "qty": -1}}
```

`batch` mode and `allowCascade` are meaningless for a before trigger (it has no `db`) → `400-14`

```json
{"type": "SAVE_TRIGGER", "projectName": "test", "collectionName": "testCollection", "name": "badBefore", "events": ["CREATED"], "procedureName": "normalizeOrder", "timing": "before", "mode": "batch"}
```

Try one against a document without writing anything — `decision` is `accept`, `replace` or `reject`

```json
{"type": "TEST_TRIGGER", "projectName": "test", "collectionName": "testCollection", "name": "normalizeOrder", "event": "CREATED", "document": {"_id": "dryRun", "qty": 4}}
```

```json
{"type": "TEST_TRIGGER", "projectName": "test", "collectionName": "testCollection", "name": "normalizeOrder", "event": "CREATED", "document": {"_id": "dryRun", "qty": -1}}
```

A name with no trigger on that collection → `404-9`

```json
{"type": "TEST_TRIGGER", "projectName": "test", "collectionName": "testCollection", "name": "noSuchTrigger", "event": "CREATED", "document": {"_id": "dryRun", "qty": 4}}
```

Only a before trigger can be tested, because only it is directly callable → `400-14`

```json
{"type": "TEST_TRIGGER", "projectName": "test", "collectionName": "testCollection", "name": "auditWrites", "event": "CREATED", "document": {"_id": "dryRun"}}
```

List them — omit `collectionName` to list every trigger in the project

```json
{"type": "LIST_TRIGGERS", "projectName": "test", "collectionName": "testCollection"}
```

```json
{"type": "LIST_TRIGGERS", "projectName": "test"}
```

A trigger pointing at a procedure that does not exist → `404-8`

```json
{"type": "SAVE_TRIGGER", "projectName": "test", "collectionName": "testCollection", "name": "danglingTrigger", "events": ["CREATED"], "procedureName": "neverInstalled"}
```

No events, or an unknown one → `400-14`

```json
{"type": "SAVE_TRIGGER", "projectName": "test", "collectionName": "testCollection", "name": "noEvents", "events": [], "procedureName": "auditWrite"}
```

```json
{"type": "SAVE_TRIGGER", "projectName": "test", "collectionName": "testCollection", "name": "badEvent", "events": ["EXPLODED"], "procedureName": "auditWrite"}
```

Deleting a procedure a trigger still references is refused → `400-14`

```json
{"type": "DELETE_PROCEDURE", "projectName": "test", "name": "auditWrite"}
```

A procedure bound by another definer's trigger is protected. Two users with `MANAGE` on `test`: one
with `READ_WRITE` on the project, one with no data grant at all

```json
{"type": "CREATE_USER", "username": "procmanager", "password": "procmanager1234", "admin": false, "globalPermissions": [], "projectPermissions": {"test": "READ_WRITE"}, "collectionPermissions": {}, "scriptPermissions": {"test": "MANAGE"}}
```

```json
{"type": "CREATE_USER", "username": "scriptsonly", "password": "scriptsonly1234", "admin": false, "globalPermissions": [], "projectPermissions": {}, "collectionPermissions": {}, "scriptPermissions": {"test": "MANAGE"}}
```

```json
{"type": "AUTHENTICATE", "username": "procmanager", "password": "procmanager1234"}
```

`auditWrites` was installed by `admin`, so overwriting, disabling or deleting the procedure it runs as
`admin` is refused for anyone but `admin`, a project owner or another admin → `403-4`. The same holds
for any procedure `auditWrite` imports, and for a procedure a before hook or a schedule names

```json
{"type": "SAVE_PROCEDURE", "projectName": "test", "name": "auditWrite", "script": "return 1;"}
```

```json
{"type": "SAVE_PROCEDURE", "status": "FORBIDDEN", "message": "Procedure 'auditWrite' is bound by a trigger, schedule, entrypoint, middleware or service that runs as another user; only that user, a project owner or an admin may change it", "errorCode": "403-4"}
```

`DELETE_PROCEDURE` answers `403-4` before the `400-14` reference refusal

```json
{"type": "DELETE_PROCEDURE", "projectName": "test", "name": "auditWrite"}
```

```json
{"type": "DELETE_PROCEDURE", "status": "FORBIDDEN", "message": "Procedure 'auditWrite' is bound by a trigger, schedule, entrypoint, middleware or service that runs as another user; only that user, a project owner or an admin may change it", "errorCode": "403-4"}
```

`MANAGE` without `READ_WRITE` on the collection (no entry, and no project grant) cannot install a
trigger there → `403-1`; `DELETE_TRIGGER` and `TEST_TRIGGER` answer the same

```json
{"type": "AUTHENTICATE", "username": "scriptsonly", "password": "scriptsonly1234"}
```

```json
{"type": "SAVE_TRIGGER", "projectName": "test", "collectionName": "testCollection", "name": "sneakyHook", "events": ["CREATED"], "procedureName": "auditWrite", "timing": "before"}
```

```json
{"type": "SAVE_TRIGGER", "status": "FORBIDDEN", "message": "Action is forbidden, no permissions", "errorCode": "403-1"}
```

Back to admin, and remove the two users

```json
{"type": "AUTHENTICATE", "username": "admin", "password": "Tst-Admin-9xQ2mV"}
```

```json
{"type": "DELETE_USER", "username": "procmanager"}
```

```json
{"type": "DELETE_USER", "username": "scriptsonly"}
```

Delete — idempotent, so sending it twice still returns OK

```json
{"type": "DELETE_TRIGGER", "projectName": "test", "collectionName": "testCollection", "name": "auditWrites"}
```

```json
{"type": "DELETE_TRIGGER", "projectName": "test", "collectionName": "testCollection", "name": "auditWrites"}
```

```json
{"type": "DELETE_TRIGGER", "projectName": "test", "collectionName": "joinMe", "name": "auditBatchWrites"}
```

Scheduled procedures

A schedule runs a stored procedure on a clock. Like a trigger it runs with its installer's authority
and needs `MANAGE` to install (but no data grant, since it binds no collection); unlike a trigger it
may open its own `db.transaction`. Delivery is
at-most-once per due instant: missed runs while the node was down are skipped, not caught up.

```json
{"type": "CREATE_COLLECTION", "projectName": "test", "collectionName": "heartbeat"}
```

```json
{"type": "SAVE_PROCEDURE", "projectName": "test", "name": "beat", "script": "import db from \"db\";\nimport args from \"args\";\nconst prev = db.findById(db.name, 'heartbeat', 'beats');\nconst n = prev === null ? 1 : prev.n + 1;\ndb.save(db.name, 'heartbeat', { _id: 'beats', n: n, label: args.label });\nreturn n;"}
```

Every two seconds — `heartbeat` climbs from the next tick on, so the read below is `404-2` until the
first run lands

```json
{"type": "SAVE_SCHEDULE", "projectName": "test", "name": "everyTwoSeconds", "procedureName": "beat", "intervalMs": 2000, "args": {"label": "interval"}}
```

```json
{"type": "FIND_BY_ID", "projectName": "test", "collectionName": "heartbeat", "_id": "beats"}
```

Every night at 03:00, in the configured `scriptTimeZone`, with its own run timeout

```json
{"type": "SAVE_SCHEDULE", "projectName": "test", "name": "nightlyRollup", "procedureName": "beat", "cron": "0 3 * * *", "args": {"label": "nightly"}, "timeoutMs": 60000, "description": "daily rollup"}
```

Other cron forms — every 15 minutes, weekday mornings, the first of every month

```json
{"type": "SAVE_SCHEDULE", "projectName": "test", "name": "everyQuarterHour", "procedureName": "beat", "cron": "*/15 * * * *", "args": {"label": "quarter"}}
```

```json
{"type": "SAVE_SCHEDULE", "projectName": "test", "name": "weekdayMornings", "procedureName": "beat", "cron": "30 8 * * MON-FRI", "args": {"label": "weekday"}}
```

```json
{"type": "SAVE_SCHEDULE", "projectName": "test", "name": "monthly", "procedureName": "beat", "cron": "0 0 1 * *", "args": {"label": "monthly"}}
```

List them — `nextRunAt` and `owner` are this node's view; `args` is omitted

```json
{"type": "LIST_SCHEDULES", "projectName": "test"}
```

`includeArgs` returns each full definition, `args` included (needs script `MANAGE`, ownership or admin; `READ`
alone answers `403-6`)

```json
{"type": "LIST_SCHEDULES", "projectName": "test", "includeArgs": true}
```

Re-saving replaces the schedule and bumps its `version`; `ifVersion` is refused when stale → `409-8`

```json
{"type": "SAVE_SCHEDULE", "projectName": "test", "name": "everyTwoSeconds", "procedureName": "beat", "intervalMs": 5000, "args": {"label": "slower"}}
```

```json
{"type": "SAVE_SCHEDULE", "projectName": "test", "name": "everyTwoSeconds", "procedureName": "beat", "intervalMs": 5000, "ifVersion": 99}
```

Disable one without deleting it

```json
{"type": "SAVE_SCHEDULE", "projectName": "test", "name": "everyTwoSeconds", "procedureName": "beat", "intervalMs": 5000, "enabled": false}
```

Exactly one of `cron` and `intervalMs` is required → `400-16`

```json
{"type": "SAVE_SCHEDULE", "projectName": "test", "name": "neither", "procedureName": "beat"}
```

```json
{"type": "SAVE_SCHEDULE", "projectName": "test", "name": "both", "procedureName": "beat", "cron": "0 3 * * *", "intervalMs": 1000}
```

A malformed cron is refused at save time → `400-16`

```json
{"type": "SAVE_SCHEDULE", "projectName": "test", "name": "badCron", "procedureName": "beat", "cron": "not a cron"}
```

```json
{"type": "SAVE_SCHEDULE", "projectName": "test", "name": "badCron", "procedureName": "beat", "cron": "99 * * * *"}
```

A step past the 32-bit range is refused the same way, while the largest 32-bit step is valid and fires once per
range (here at minute 0):

```json
{"type": "SAVE_SCHEDULE", "projectName": "test", "name": "badCron", "procedureName": "beat", "cron": "*/2147483648 * * * *"}
```

```json
{"type": "SAVE_SCHEDULE", "projectName": "test", "name": "hugeStep", "procedureName": "beat", "cron": "*/2147483647 * * * *"}
```

A procedure that does not exist → `404-8`

```json
{"type": "SAVE_SCHEDULE", "projectName": "test", "name": "dangling", "procedureName": "neverInstalled", "intervalMs": 1000}
```

Deleting a procedure a schedule still references is refused → `400-16`

```json
{"type": "DELETE_PROCEDURE", "projectName": "test", "name": "beat"}
```

A project holding `scheduleMaxPerProject` schedules (100 by default) refuses a new one → `400-17`.
Re-saving one it already holds is still allowed. To try it by hand, set `scheduleMaxPerProject=1` in
`mpp.cfg` before running this section: `everyTwoSeconds` is then the only schedule it can hold, the other
saves above are refused, and so is this one.

```json
{"type": "SAVE_SCHEDULE", "projectName": "test", "name": "oneTooMany", "procedureName": "beat", "intervalMs": 60000}
```

The schedule counters appear in the stats, beside `triggers.pendingRuns` (the trigger-run records still held),
`scripts.historyQueued` (history rows waiting to be written) and the `background` block (`pending`: index and page
events the write backlog gate counts; `maintenance`: queued usage-profile flushes and cleanups, never more than two)

```json
{"type": "GET_PROJECT_STATS"}
```

Delete — idempotent, so sending it twice still returns OK

```json
{"type": "DELETE_SCHEDULE", "projectName": "test", "name": "everyTwoSeconds"}
```

```json
{"type": "DELETE_SCHEDULE", "projectName": "test", "name": "everyTwoSeconds"}
```

```json
{"type": "DELETE_SCHEDULE", "projectName": "test", "name": "nightlyRollup"}
```

```json
{"type": "DELETE_SCHEDULE", "projectName": "test", "name": "everyQuarterHour"}
```

```json
{"type": "DELETE_SCHEDULE", "projectName": "test", "name": "weekdayMornings"}
```

```json
{"type": "DELETE_SCHEDULE", "projectName": "test", "name": "monthly"}
```

HTTP entrypoints

An entrypoint serves a stored procedure at an HTTP route of the project, on `httpPort` (8990 by default) at
`/{project}{path}`. It is public, runs as its definer (whoever last saved it, like a schedule) and needs script
`MANAGE` to save or delete. These use the `beat` procedure from the schedules section above.

By name: `GET http://localhost:8990/test/beats/{label}` then runs `beat` with `args.pathParams.label`

```json
{"type": "SAVE_ENTRYPOINT", "projectName": "test", "name": "getBeat", "method": "GET", "path": "/beats/{label}", "procedureName": "beat", "timeoutMs": 5000, "description": "bump the heartbeat"}
```

```json
{"type": "SAVE_ENTRYPOINT", "status": "OK", "message": "Entrypoint saved successfully", "version": 1, "procedureVersion": 1}
```

Inline: the procedure is saved as an ordinary procedure first (every `SAVE_PROCEDURE` check applies) and stays if the
entrypoint write then fails (`500-38`). A result with an integer `status` is an envelope:
`curl -i -X POST -H 'Content-Type: application/json' -d '{"_id":"p1","n":1}' http://localhost:8990/test/pings` answers
`201` with a `Location` header

```json
{"type": "SAVE_ENTRYPOINT", "projectName": "test", "name": "createPing", "method": "POST", "path": "/pings", "procedure": {"name": "createPing", "script": "import db from \"db\";\nimport args from \"args\";\nconst saved = db.save(db.name, 'heartbeat', args.body);\nreturn {status: 201, headers: {location: '/test/pings/' + saved._id}, body: saved};"}}
```

An inline procedure takes its own `ifVersion`: `0` refuses to replace the one saved above → `409-8`, and its current
version is accepted. `SAVE_MIDDLEWARE` works the same way

```json
{"type": "SAVE_ENTRYPOINT", "projectName": "test", "name": "createPingToo", "method": "POST", "path": "/pings-too", "procedure": {"name": "createPing", "script": "return 1;", "ifVersion": 0}}
```

```json
{"type": "SAVE_ENTRYPOINT", "status": "ERROR", "message": "The definition was modified by someone else: procedure 'createPing' is at version 1", "errorCode": "409-8"}
```

A header value may be a non-empty array, sent as one line per value: `POST http://localhost:8990/test/login` answers
two `set-cookie` lines. An empty array, or any header the server can't send, answers `500` with a `runId` whose
`script_runs` row has `errorName` `InvalidEnvelope`

```json
{"type": "SAVE_ENTRYPOINT", "projectName": "test", "name": "login", "method": "POST", "path": "/login", "procedure": {"name": "login", "script": "return {status: 200, headers: {'set-cookie': ['sid=abc; HttpOnly; Path=/', 'theme=dark; Path=/']}, body: {ok: true}};"}}
```

A literal beats a parameter at the first segment where two routes differ, so `GET /test/beats/latest` runs this one
and never `getBeat`

```json
{"type": "SAVE_ENTRYPOINT", "projectName": "test", "name": "latestBeat", "method": "GET", "path": "/beats/latest", "procedureName": "beat"}
```

List them — each item carries the `url` to request on `httpPort`, and a disabled one a `disabledReason` (only
`getBeat` is shown below)

```json
{"type": "LIST_ENTRYPOINTS", "projectName": "test"}
```

```json
{"type": "LIST_ENTRYPOINTS", "status": "OK", "message": "Ok", "entrypoints": [{"name": "getBeat", "method": "GET", "path": "/beats/{label}", "procedureName": "beat", "timeoutMs": 5000, "enabled": true, "definer": "admin", "description": "bump the heartbeat", "version": 1, "createdAt": 1763700000000, "updatedAt": 1763700000000, "updatedBy": "admin", "url": "/test/beats/{label}"}]}
```

Two routes of the same method with literals and parameters at the same positions → `409-19`

```json
{"type": "SAVE_ENTRYPOINT", "projectName": "test", "name": "otherBeat", "method": "GET", "path": "/beats/{name}", "procedureName": "beat"}
```

```json
{"type": "SAVE_ENTRYPOINT", "status": "ERROR", "message": "Another entrypoint of the project already serves this method and path: 'getBeat' (GET /beats/{label})", "errorCode": "409-19"}
```

A method that is not routed (`HEAD` included), a bad path, neither or both of `procedureName` and `procedure`, or a
negative `timeoutMs` → `400-46`

```json
{"type": "SAVE_ENTRYPOINT", "projectName": "test", "name": "badPath", "method": "GET", "path": "/beats/*", "procedureName": "beat"}
```

```json
{"type": "SAVE_ENTRYPOINT", "status": "ERROR", "message": "The entrypoint definition is not valid: the segment '*' is neither a {parameter} nor made only of letters, digits, '-', '.', '_' and '~'", "errorCode": "400-46"}
```

```json
{"type": "SAVE_ENTRYPOINT", "projectName": "test", "name": "headBeat", "method": "HEAD", "path": "/beats", "procedureName": "beat"}
```

A `timeoutMs` above `entrypointMaxTimeoutMs` (300 000) → `400-48`

```json
{"type": "SAVE_ENTRYPOINT", "projectName": "test", "name": "slowBeat", "method": "GET", "path": "/slow", "procedureName": "beat", "timeoutMs": 600000}
```

```json
{"type": "SAVE_ENTRYPOINT", "status": "ERROR", "message": "The entrypoint timeout exceeds the allowed maximum (300000 ms)", "errorCode": "400-48"}
```

A project holding `maxEntrypointsPerProject` entrypoints (1000 by default) refuses a new one → `400-47`. Re-saving one
it already holds is still allowed. To try it by hand, set `maxEntrypointsPerProject=1` in `mpp.cfg`:

```json
{"type": "SAVE_ENTRYPOINT", "status": "ERROR", "message": "The project has the maximum number of entrypoints (1)", "errorCode": "400-47"}
```

Deleting a procedure an entrypoint still uses is refused → `400-46`

```json
{"type": "DELETE_PROCEDURE", "projectName": "test", "name": "createPing"}
```

```json
{"type": "DELETE_PROCEDURE", "status": "ERROR", "message": "Procedure 'createPing' is still referenced by entrypoint 'createPing'", "errorCode": "400-46"}
```

A `MANAGE` user replacing or deleting another user's entrypoint → `403-5`, and saving a procedure another user's
entrypoint runs → `403-4`, as for triggers and schedules.

Delete — idempotent, and the procedure stays

```json
{"type": "DELETE_ENTRYPOINT", "projectName": "test", "name": "getBeat"}
```

```json
{"type": "DELETE_ENTRYPOINT", "status": "OK", "message": "Entrypoint deleted successfully"}
```

```json
{"type": "DELETE_ENTRYPOINT", "projectName": "test", "name": "latestBeat"}
```

```json
{"type": "DELETE_ENTRYPOINT", "projectName": "test", "name": "createPing"}
```

```json
{"type": "DELETE_ENTRYPOINT", "projectName": "test", "name": "login"}
```

HTTP middlewares

A middleware wraps the project's requests with a procedure of its own: `INGRESS` runs before the request's target,
`EGRESS` after it, each by ascending `order`. The target is an entrypoint's procedure, a static file or the server's
`404`/`405`, and `match.targets` (`ENTRYPOINT`, `FILE`, `UNROUTED`) picks which; without it a middleware wraps
entrypoints only. It decides by calling `next(...)` or `reject(...)` from the
`middleware` module. These use the `beat` procedure and the `getBeat` entrypoint above, so save `getBeat` again first.

An auth filter on `/beats` that leaves `latestBeat` public: `GET http://localhost:8990/test/beats/x` without
`Authorization: Bearer letmein` then answers 401

```json
{"type": "SAVE_MIDDLEWARE", "projectName": "test", "name": "beatAuth", "phase": "INGRESS", "order": 10, "match": {"pathPrefix": "/beats", "exclude": [{"entrypoints": ["latestBeat"]}]}, "procedure": {"name": "beatAuth", "script": "import args from \"args\";\nimport { next, reject } from \"middleware\";\nif (args.headers.authorization === 'Bearer letmein') next({locals: {user: 'tester'}}); else reject(401, {error: 'unauthorized'}, {'www-authenticate': 'Bearer'});"}}
```

```json
{"type": "SAVE_MIDDLEWARE", "status": "OK", "message": "Middleware saved successfully", "version": 1, "procedureVersion": 1}
```

An egress middleware that adds a CORS header to every response, the 401 above included

```json
{"type": "SAVE_MIDDLEWARE", "projectName": "test", "name": "cors", "phase": "EGRESS", "procedure": {"name": "cors", "script": "import { next } from \"middleware\";\nnext({headers: {'access-control-allow-origin': '*'}});"}}
```

```json
{"type": "LIST_MIDDLEWARES", "projectName": "test"}
```

```json
{"type": "LIST_MIDDLEWARES", "status": "OK", "message": "Ok", "middlewares": [{"name": "beatAuth", "phase": "INGRESS", "order": 10, "match": {"pathPrefix": "/beats", "exclude": [{"entrypoints": ["latestBeat"]}]}, "procedureName": "beatAuth", "timeoutMs": 0, "enabled": true, "definer": "admin", "version": 1, "createdAt": 1763700000000, "updatedAt": 1763700000000, "updatedBy": "admin"}, {"name": "cors", "phase": "EGRESS", "order": 0, "procedureName": "cors", "timeoutMs": 0, "enabled": true, "definer": "admin", "version": 1, "createdAt": 1763700000000, "updatedAt": 1763700000000, "updatedBy": "admin"}]}
```

An egress middleware that adds a second cookie: a header value may be a non-empty array, sent as one line per value
(`curl -i` shows two `set-cookie` lines)

```json
{"type": "SAVE_MIDDLEWARE", "projectName": "test", "name": "theme", "phase": "EGRESS", "match": {"pathPrefix": "/beats"}, "procedure": {"name": "theme", "script": "import { next } from \"middleware\";\nnext({headers: {'set-cookie': ['theme=dark; Path=/', 'lang=en; Path=/']}});"}}
```

A CORS preflight answered for every route, with no `OPTIONS` entrypoint: `OPTIONS http://localhost:8990/test/beats/x`
answers 204 with the CORS headers

```json
{"type": "SAVE_MIDDLEWARE", "projectName": "test", "name": "preflight", "phase": "INGRESS", "order": -100, "match": {"methods": ["OPTIONS"], "targets": ["ENTRYPOINT", "UNROUTED"]}, "procedure": {"name": "preflight", "script": "import { reject } from \"middleware\";\nreject(204, null, {'access-control-allow-origin': '*', 'access-control-allow-methods': 'GET, POST', 'access-control-max-age': '86400'});"}}
```

A guard on a folder of static files (with the `site` mount of the next section, `GET /test/admin/...` answers 401) and a
custom not-found page for unknown paths

```json
{"type": "SAVE_MIDDLEWARE", "projectName": "test", "name": "adminOnly", "phase": "INGRESS", "match": {"targets": ["FILE"], "pathPrefix": "/admin"}, "procedure": {"name": "adminOnly", "script": "import { reject } from \"middleware\";\nreject(401, {error: 'login first'});"}}
```

```json
{"type": "SAVE_MIDDLEWARE", "projectName": "test", "name": "notFound", "phase": "EGRESS", "match": {"targets": ["UNROUTED"], "methods": ["GET"]}, "procedure": {"name": "notFound", "script": "import { next } from \"middleware\";\nnext({body: '<h1>Not found</h1>', headers: {'content-type': 'text/html'}});"}}
```

A bad phase, method, `pathPrefix`, entrypoint name, target or `timeoutMs`, an empty `targets`, entrypoint names with a
`FILE` or `UNROUTED` target, or an empty `exclude` rule → `400-49`

```json
{"type": "SAVE_MIDDLEWARE", "projectName": "test", "name": "badRule", "phase": "INGRESS", "procedureName": "beat", "match": {"exclude": [{}]}}
```

```json
{"type": "SAVE_MIDDLEWARE", "status": "ERROR", "message": "The middleware definition is not valid: match.exclude[0] needs at least one of 'methods', 'pathPrefix', 'entrypoints' and 'targets'", "errorCode": "400-49"}
```

```json
{"type": "SAVE_MIDDLEWARE", "projectName": "test", "name": "badTarget", "phase": "INGRESS", "procedureName": "beat", "match": {"targets": ["FILES"]}}
```

```json
{"type": "SAVE_MIDDLEWARE", "status": "ERROR", "message": "The middleware definition is not valid: match.targets holds 'FILES'; a target is one of ENTRYPOINT, FILE, UNROUTED", "errorCode": "400-49"}
```

```json
{"type": "SAVE_MIDDLEWARE", "projectName": "test", "name": "badTarget", "phase": "INGRESS", "procedureName": "beat", "match": {"targets": ["FILE"], "entrypoints": ["getBeat"]}}
```

```json
{"type": "SAVE_MIDDLEWARE", "status": "ERROR", "message": "The middleware definition is not valid: match.entrypoints selects entrypoints only; remove FILE and UNROUTED from match.targets or drop the names", "errorCode": "400-49"}
```

A project holding `maxMiddlewaresPerProject` middlewares (64 by default) refuses a new one → `400-50`. To try it by hand,
set `maxMiddlewaresPerProject=1` in `mpp.cfg` and save a second one:

```json
{"type": "SAVE_MIDDLEWARE", "status": "ERROR", "message": "The project has the maximum number of middlewares (1)", "errorCode": "400-50"}
```

Deleting a procedure a middleware still uses is refused → `400-49`

```json
{"type": "DELETE_PROCEDURE", "projectName": "test", "name": "cors"}
```

```json
{"type": "DELETE_PROCEDURE", "status": "ERROR", "message": "Procedure 'cors' is still referenced by middleware 'cors'", "errorCode": "400-49"}
```

A middleware that calls neither `next` nor `reject`, one whose procedure is missing, or one disabled because its definer
lost script `RUN` makes every request it wraps answer `500` (it fails closed); a project whose middlewares can't be read
answers `500` for its static files too. A failed middleware or entrypoint run, and an entrypoint reply the server can't
send (`errorName` `InvalidEnvelope`), is recorded in `script_runs` under the `runId` the `500` carries, since
`scriptRunHistoryFailureKinds` defaults to `ENTRYPOINT,MIDDLEWARE`. `500-40` and `500-41` are a save or
delete that failed on disk, like `500-38` and `500-39` for entrypoints.

Delete — idempotent, and the procedure stays

```json
{"type": "DELETE_MIDDLEWARE", "projectName": "test", "name": "beatAuth"}
```

```json
{"type": "DELETE_MIDDLEWARE", "status": "OK", "message": "Middleware deleted successfully"}
```

```json
{"type": "DELETE_MIDDLEWARE", "projectName": "test", "name": "cors"}
```

```json
{"type": "DELETE_MIDDLEWARE", "projectName": "test", "name": "theme"}
```

```json
{"type": "DELETE_MIDDLEWARE", "projectName": "test", "name": "preflight"}
```

```json
{"type": "DELETE_MIDDLEWARE", "projectName": "test", "name": "adminOnly"}
```

```json
{"type": "DELETE_MIDDLEWARE", "projectName": "test", "name": "notFound"}
```

Project files

Each project has its own file tree in `filesPath`. Write a file (`content` is base64 unless `encoding` is `utf8`); the
missing folders are created on the way

```json
{"type": "WRITE_FILE", "projectName": "test", "path": "/public/index.html", "content": "<h1>hi</h1>", "encoding": "utf8"}
```

```json
{"path": "/public/index.html", "version": "117673399272407040", "size": 11, "type": "WRITE_FILE", "status": "OK", "message": "File written", "errorCode": null}
```

Append to it (base64 of ` more`)

```json
{"type": "WRITE_FILE", "projectName": "test", "path": "/public/index.html", "content": "IG1vcmU=", "mode": "APPEND"}
```

Read it back, stat it, list the tree

```json
{"type": "READ_FILE", "projectName": "test", "path": "public/index.html", "encoding": "utf8"}
```

```json
{"path": "/public/index.html", "version": "117673399274242048", "size": 16, "offset": 0, "content": "<h1>hi</h1> more", "encoding": "utf8", "eof": true, "type": "READ_FILE", "status": "OK", "message": "File read", "errorCode": null}
```

```json
{"type": "STAT_FILE", "projectName": "test", "path": "/public"}
```

```json
{"type": "LIST_FILES", "projectName": "test", "recursive": true}
```

Move the folder, make another, delete recursively

```json
{"type": "MOVE_FILE", "projectName": "test", "from": "/public", "to": "/www"}
```

```json
{"path": "/www", "version": "117673399275159552", "moved": 2, "type": "MOVE_FILE", "status": "OK", "message": "Moved", "errorCode": null}
```

```json
{"type": "MAKE_DIRECTORY", "projectName": "test", "path": "/a/b/c"}
```

```json
{"type": "DELETE_FILE", "projectName": "test", "path": "/www", "recursive": true}
```

Refusals:

- `CREATE` on an existing path, or `MOVE_FILE` onto one without `overwrite` → `409-20`
- writing where a folder is, or under a file → `409-21`
- `DELETE_FILE` of a non-empty folder without `recursive` → `409-22`
- `ifVersion` that doesn't match → `409-23` (`"0"` means "must not exist")
- a name differing only by case from a sibling (`/WWW/x` beside `/www`) → `409-11`
- `/../x`, `a%b`, `CON`, a name ending with a dot, or moving a folder into itself → `400-51`
- content that isn't valid base64, an unknown `encoding` or `mode`, or a `utf8` read of bytes that aren't UTF-8 → `400-52`
- a missing file, folder or (with `createParents: false`) parent → `404-14`
- a file over `filesMaxFileSize` → `413-2`; a project over `filesMaxBytesPerProject` or `filesMaxEntriesPerProject` → `413-3`
- any file write inside a transaction → `409-6` (the reads are allowed)
- `500-42`: the change is committed but a rename or delete on the files volume failed; it is finished on the next access
  or at startup. `500-43`: the project's files could not be read, for example a damaged manifest.

Static sites

A static mount serves a folder of the project's files on `httpPort` at `/{project}{pathPrefix}/...`, for `GET` and
`HEAD` only. It runs no script, needs script `MANAGE` to save or delete (listing needs `READ`) and serves as its
definer, who must keep `READ` on the project. These use `/public/index.html` from the files section above, so write it
again first.

A single-page app at the project root: `curl -i http://localhost:8990/test/` serves `index.html`, a deep link such as
`/test/products/42` serves the `fallbackFile` with `200`, `/test/public` answers `308` to `/test/public/`

```json
{"type": "SAVE_STATIC_MOUNT", "projectName": "test", "name": "site", "pathPrefix": "/", "folder": "/public", "fallbackFile": "index.html", "description": "the storefront"}
```

```json
{"type": "SAVE_STATIC_MOUNT", "status": "OK", "message": "Static mount saved successfully", "version": 1}
```

A downloads area with a long cache and no index file (`""` disables it, so `/test/downloads/` is `404`; there are
never directory listings). The longest matching prefix wins, and an entrypoint that matches the path always wins over
a mount

```json
{"type": "SAVE_STATIC_MOUNT", "projectName": "test", "name": "downloads", "pathPrefix": "/downloads", "folder": "/public", "indexFile": "", "cacheControl": "public, max-age=3600"}
```

```json
{"type": "LIST_STATIC_MOUNTS", "projectName": "test"}
```

```json
{"type": "LIST_STATIC_MOUNTS", "status": "OK", "message": "Ok", "mounts": [{"name": "downloads", "pathPrefix": "/downloads", "folder": "/public", "indexFile": null, "fallbackFile": null, "cacheControl": "public, max-age=3600", "serveHidden": false, "enabled": true, "definer": "admin", "version": 1, "createdAt": 1764500000000, "updatedAt": 1764500000000, "updatedBy": "admin", "url": "/test/downloads"}, {"name": "site", "pathPrefix": "/", "folder": "/public", "indexFile": "index.html", "fallbackFile": "index.html", "cacheControl": "no-cache", "serveHidden": false, "enabled": true, "definer": "admin", "description": "the storefront", "version": 1, "createdAt": 1764500000000, "updatedAt": 1764500000000, "updatedBy": "admin", "url": "/test"}]}
```

What a served file answers, from `curl`:

- `ETag: "<version>"`, `Last-Modified`, the mount's `Cache-Control`, `Accept-Ranges: bytes`,
  `X-Content-Type-Options: nosniff`, `Vary: Accept-Encoding`
- `-H 'If-None-Match: "<version>"'` or `-H 'If-Modified-Since: <its Last-Modified>'` → `304`
- `-r 0-9` → `206` with `Content-Range: bytes 0-9/<size>`; a start past the end → `416` with `Content-Range: bytes */<size>`
- `-H 'Accept-Encoding: br'` with an `app.js.br` beside `app.js` → the `.br` bytes, `Content-Encoding: br` (`.gz` likewise)
- `-I` → the same headers, no body
- a segment starting with `.` (unless `serveHidden: true`), an encoded `%2F` inside a segment, or a `..` climb → `404`
- with `httpHostProjects=shop.example.com=test`, `curl -H 'Host: shop.example.com' http://localhost:8990/` serves the
  same site at the root (case, port and a trailing dot of the host are ignored)
- a mount whose definer lost `READ` answers `404` and is stored with `enabled: false` and a `disabledReason`

A second mount on a prefix already served (`/downloads/` is `/downloads`) → `409-24`

```json
{"type": "SAVE_STATIC_MOUNT", "projectName": "test", "name": "files", "pathPrefix": "/downloads/", "folder": "/public"}
```

```json
{"type": "SAVE_STATIC_MOUNT", "status": "ERROR", "message": "Another static mount of the project already serves this path prefix: 'downloads'", "errorCode": "409-24"}
```

A prefix without a leading `/` or with a `{parameter}`, a `folder` outside the path grammar, an `indexFile` or
`fallbackFile` naming the folder itself, or an empty or non-ASCII `cacheControl` → `400-53`

```json
{"type": "SAVE_STATIC_MOUNT", "projectName": "test", "name": "bad", "pathPrefix": "/{id}", "folder": "/public"}
```

More mounts than `maxStaticMountsPerProject` (64) → `400-54`. `500-44` and `500-45` are a save or delete that failed
on disk, like `500-38` and `500-39` for entrypoints.

Delete — idempotent; the files stay

```json
{"type": "DELETE_STATIC_MOUNT", "projectName": "test", "name": "downloads"}
```

```json
{"type": "DELETE_STATIC_MOUNT", "status": "OK", "message": "Static mount deleted successfully"}
```

```json
{"type": "DELETE_STATIC_MOUNT", "projectName": "test", "name": "site"}
```

Binary entrypoint bodies: a request body whose `Content-Type` is not JSON, text, form or XML (or that has none and is
not UTF-8) reaches the procedure as a `Buffer` in `args.body`, and a returned `Buffer`/`Uint8Array` (directly or as an
envelope's `body`) is sent raw as `application/octet-stream` unless the envelope sets a `Content-Type`. An upload that
stores the bytes and sends them back: `curl --data-binary @logo.png -H 'Content-Type: application/octet-stream'
http://localhost:8990/test/uploads/logo.png -o back.png`

```json
{"type": "SAVE_ENTRYPOINT", "projectName": "test", "name": "uploadFile", "method": "POST", "path": "/uploads/{name}", "procedure": {"name": "uploadFile", "script": "import fs from \"fs\";\nimport args from \"args\";\nfs.mkdirSync('/uploads', { recursive: true });\nfs.writeFileSync('/uploads/' + args.pathParams.name, args.body);\nreturn {status: 201, headers: {'content-type': 'image/png'}, body: fs.readFileSync('/uploads/' + args.pathParams.name)};"}}
```

Shared modules

A shared module is a server-level module an admin saves once and shares with chosen projects (`projects`) or with
every project (`"allProjects": true`). Scripts of those projects import it as `shared/<name>`. Saving and deleting
are admin only; any authenticated user lists what reaches the projects they can see.

```json
{"type": "SAVE_SHARED_MODULE", "name": "pricing", "script": "export function total(qty, price) { return qty * price; }", "description": "pricing helpers", "projects": ["test"], "ifVersion": 0}
```

```json
{"type": "SAVE_SHARED_MODULE", "status": "OK", "message": "Shared module saved successfully", "version": 1}
```

A procedure of `test` imports it, and calling it answers `12`

```json
{"type": "SAVE_PROCEDURE", "projectName": "test", "name": "priced", "script": "import { total } from \"shared/pricing\";\nreturn total(3, 4);"}
```

```json
{"type": "CALL_PROCEDURE", "projectName": "test", "procedureName": "priced"}
```

```json
{"type": "LIST_SHARED_MODULES", "projectName": "test"}
```

```json
{"type": "LIST_SHARED_MODULES", "status": "OK", "message": "Ok", "sharedModules": [{"name": "pricing", "sourceHash": "<sha-256 of the source>", "version": 1, "description": "pricing helpers", "enabled": true, "allProjects": false, "projects": ["test"], "createdAt": 1765100000000, "updatedAt": 1765100000000, "updatedBy": "admin"}]}
```

`"includeSource": true` adds `source`; a non-admin needs a `projectName` they hold script `MANAGE` on, or → `403-6`.
A non-admin naming a project they can't see → `403-1`; one that doesn't exist → `404-4`. Without `projectName` a
non-admin gets the modules of every project they can see plus the ones shared with every project, and `projects`
lists only the projects they can see.

The same save from a non-admin, even with script `MANAGE` → `403-1`

```json
{"type": "SAVE_SHARED_MODULE", "status": "FORBIDDEN", "message": "Action is forbidden, no permissions", "errorCode": "403-1"}
```

Both `projects` and `allProjects`, or neither, or a module that imports a procedure, the `script` module or a computed
name → `400-56`

```json
{"type": "SAVE_SHARED_MODULE", "name": "bad", "script": "import { x } from \"procedures/lib\"; export const y = x;", "allProjects": true}
```

```json
{"type": "SAVE_SHARED_MODULE", "status": "ERROR", "message": "The shared module definition is not valid: a shared module cannot import procedures, it imported 'procedures/lib'", "errorCode": "400-56"}
```

A `shared/` import that is missing, disabled or not shared with every project the saving module is → `400-18`, and a
procedure importing a module not shared with its project → `400-18` too. A listed project that doesn't exist →
`404-4`; a stale `ifVersion` → `409-8`; more modules than `maxSharedModules` (5000) → `400-57`. `500-46` and `500-47`
are a save or delete that failed on disk.

Dropping a project takes it off every module's `projects`; a module left with none stays listed to admins and no
script can import it. Delete — idempotent; scripts still importing the module answer `400-9` with
`Cannot find module 'shared/pricing'` at their next run

```json
{"type": "DELETE_SHARED_MODULE", "name": "pricing"}
```

```json
{"type": "DELETE_SHARED_MODULE", "status": "OK", "message": "Shared module deleted successfully"}
```

Project resources

A resource is a named config, secret or service of a project, reached by its scripts through the `resources` module.
Saving and deleting need script `MANAGE`; listing needs `READ`.

```json
{"type": "SAVE_RESOURCE", "projectName": "test", "name": "featureFlags", "kind": "config", "value": {"beta": true}, "description": "flags"}
```

```json
{"type": "SAVE_RESOURCE", "status": "OK", "message": "Resource saved successfully", "version": 1}
```

A secret is sealed before it is stored and its value never comes back

```json
{"type": "SAVE_RESOURCE", "projectName": "test", "name": "stripeKey", "kind": "secret", "value": "sk_test_123"}
```

```json
{"type": "LIST_RESOURCES", "projectName": "test", "includeValues": true}
```

```json
{"type": "LIST_RESOURCES", "status": "OK", "message": "Ok", "resources": [{"name": "featureFlags", "kind": "config", "description": "flags", "enabled": true, "version": 1, "createdAt": 1765100000000, "updatedAt": 1765100000000, "updatedBy": "admin", "disabledReason": null, "value": {"beta": true}}, {"name": "stripeKey", "kind": "secret", "description": null, "enabled": true, "version": 1, "createdAt": 1765100000000, "updatedAt": 1765100000000, "updatedBy": "admin", "disabledReason": null, "hasValue": true}]}
```

`"includeValues": true` without script `MANAGE` → `403-6`. Saving `featureFlags` again as a `secret` → `400-58`

```json
{"type": "SAVE_RESOURCE", "projectName": "test", "name": "featureFlags", "kind": "secret", "value": "x"}
```

```json
{"type": "SAVE_RESOURCE", "status": "ERROR", "message": "The resource definition is not valid: 'featureFlags' is a config, and a resource never changes kind: delete it first", "errorCode": "400-58"}
```

A service is a module whose exported functions the project's scripts call; saving it makes you its definer. Nothing
starts until the first call, so its instance is `stopped`

```json
{"type": "SAVE_RESOURCE", "projectName": "test", "name": "pricing_svc", "kind": "service", "source": "let calls = 0;\nexport function quote(qty) { calls++; return { total: qty * 9.5, calls }; }", "options": {"callTimeoutMs": 2000}}
```

```json
{"type": "LIST_RESOURCES", "projectName": "test", "names": ["pricing_svc"]}
```

```json
{"type": "LIST_RESOURCES", "status": "OK", "message": "Ok", "resources": [{"name": "pricing_svc", "kind": "service", "description": null, "enabled": true, "version": 1, "createdAt": 1765100000000, "updatedAt": 1765100000000, "updatedBy": "admin", "disabledReason": null, "options": {"callTimeoutMs": 2000}, "exports": ["quote"], "definer": "admin", "instance": {"state": "stopped", "startedAt": null, "pendingCalls": 0, "lastError": null}}]}
```

A script reads them all through `resources`. It answers `result` `{"beta": true, "quote": {"total": 19, "calls": 2}}`
(the second call found the state the first one left) and `logs` `["key [secret:stripeKey]"]` (the secret is masked).
The listing now shows the instance `running`

```json
{"type": "RUN_SCRIPT", "projectName": "test", "script": "import resources from 'resources';\nconst key = resources.get('stripeKey');\nconsole.log('key ' + key);\nconst svc = resources.get('pricing_svc');\nawait svc.quote(1);\nreturn { beta: resources.get('featureFlags').beta, quote: await svc.quote(2) };"}
```

Another `MANAGE` user replacing or deleting `pricing_svc` → `403-5` (only its definer, a project owner or an admin may);
saving a service while `scriptsEnabled=false` → `403-2`. A stale `ifVersion` → `409-8`, and a name differing only by
case from an existing resource → `409-11`.

An unknown kind, a secret created without `value`, a value over `resourceMaxValueBytes`, `options` on a config or
`value` on a service → `400-58`. A service whose source doesn't parse → `400-13`; one importing a procedure that
doesn't exist → `400-18`. More resources than `maxResourcesPerProject` (256) → `400-59`. `500-48` and `500-49` are a
save or delete that failed on disk; `500-48` also answers a secret saved while no resource key is loaded.
`503-24` answers a run whose uncaught service call would start more than `maxServicesPerNode` service instances
on one node: the call rejects with a `ServiceCapacityError`, and a run that lets it escape answers `503-24`. Lower
`maxServicesPerNode` to 1, call one service from `RUN_SCRIPT`, then `await resources.get("other").ping()` without a
`try`. `503-25` is the same with the project's own `services` quota (`SET_PROJECT_QUOTAS` with `"services": 1`) or its
`serviceMemoryBytes` quota: the call rejects with a `ProjectServiceCapacityError`, and another project still starts
its services.

Delete an unknown resource → `404-16`

```json
{"type": "DELETE_RESOURCE", "projectName": "test", "name": "missing"}
```

```json
{"type": "DELETE_RESOURCE", "status": "NOT_FOUND", "message": "Resource not found: 'missing'", "errorCode": "404-16"}
```

Answers only a cluster gives

These need `clusterEnabled=true` and at least three nodes. A client may connect to any node: writes and
reads are forwarded to the collection's owner, admin operations to the admin coordinator.

- `503-2` — the node cannot see a majority of the cluster, so it refuses writes and admin operations. Stop
  two nodes of three and write to the survivor.
- `503-3` — the write committed on its owner, but not enough replicas acknowledged it within
  `replicationAckTimeoutMs`. It is not rolled back; anti-entropy brings the replicas up to date.
- `503-4` — the owner could not be reached, and the request provably never reached it. A forwarded read also
  answers it when the owner was reached but did not answer within `replicationAckTimeoutMs`, instead of reading the
  edge's copy: arm `PEER_REPLY` `DROP` with match `FORWARD_REQUEST` on the owner and read through another node.
- `503-8` — a forwarded write whose owner did not report an outcome. It may already have applied, so check
  before retrying. Also a write that applied on its owner but whose ownership moved before it could replicate:
  it is on that node and anti-entropy spreads it, so it is not answered `421-1`. Reproduce it with the fault seam
  below (`WRITE_OWNERSHIP_RECHECKED`), pausing the write while the collection's previous owner rejoins.
- `503-7` — the same for a script placed on another node.
- `503-5` — the admin coordinator has not yet completed an admin anti-entropy round with a majority of the
  cluster since it started or last became coordinator, so it may not hold every admin record the cluster
  has (a fresh node that joined one which held data before it was clustered answers this until it has
  merged that node's records, and a node that just took over answers it for one round). Retry shortly.
- `503-9` — no admin coordinator could be resolved from this node's view of the cluster.
- `503-10` — the collection exists on the cluster but has not reached this node yet.
- `403-1` / `401-2` once, right after a grant or a `CREATE_USER` — a forwarded request is re-authorized on the
  node that runs it, against that node's own copy of the users. Grant `READ_WRITE` to a user on node A and
  immediately save, as that user, through node B into a collection owned by node C: if C has not applied the
  grant yet the save answers
  `{"type":"SAVE","status":"FORBIDDEN","message":"Action is forbidden, no permissions","errorCode":"403-1"}`.
  Retry; the grant reaches every node within one admin replication or anti-entropy round.
- `421-1` — the node stopped owning the collection while the write waited for its lock (or, for a `DELETE`,
  while its before-hook ran; the document is left untouched), or an admin operation reached a node that is no
  longer the coordinator. Retry, and it is routed to the new one.

Fault injection (testing and debugging only)

Not for applications: these let a test freeze, crash or drop a reply on one node at an exact statement.
On a server started with the default config (`faultInjectionEnabled=false`) every one of them answers `403-3`.
They are admin only (`403-1` otherwise) and act only on the node the client is connected to.

```json
{"type": "ARM_FAULT", "point": "PEER_REPLY", "action": "DROP", "match": "COMMIT_TX"}
```

```json
{"type": "AWAIT_FAULT", "point": "PEER_REPLY", "timeoutMs": 100}
```

```json
{"type": "RELEASE_FAULT"}
```

An unknown point → `400-1`

```json
{"type": "ARM_FAULT", "point": "NOPE", "action": "PAUSE"}
```

`DROP` on a point that carries no peer message → `400-1`

```json
{"type": "ARM_FAULT", "point": "WRITE_OWNERSHIP_RECHECKED", "action": "DROP"}
```

`FAIL` on a point that cannot fail (anything but `FILE_FORCED`) → `400-1`

```json
{"type": "ARM_FAULT", "point": "WAL_APPENDED", "action": "FAIL"}
```

An unknown action (anything but `PAUSE`, `HALT`, `DROP` or `FAIL`) → `400-1`

```json
{"type": "ARM_FAULT", "point": "ANTI_ENTROPY_SNAPSHOTTED", "action": "DELAY"}
```

With `faultInjectionEnabled=true`, waiting on a point nothing reaches → `408-3`

```json
{"type": "ARM_FAULT", "point": "WRITE_OWNERSHIP_RECHECKED", "action": "PAUSE", "match": "myproject|mycoll"}
```

```json
{"type": "AWAIT_FAULT", "point": "WRITE_OWNERSHIP_RECHECKED", "timeoutMs": 100}
```

On a standalone node too, `PK_INDEX_REPLACED` stops a `REINDEX` with `"primaryKey": true` right after it wrote the
rebuilt `pk.idx`: arm it with `HALT` and send the `REINDEX`. The restarted node warns about whatever field-index
work was outstanding (an unclean stop for ids the rebuild found or dropped, half-built fields when the old `pk.idx`
was unreadable or `fieldNames` named some) and answers those fields by a scan until the next `REINDEX`

```json
{"type": "ARM_FAULT", "point": "PK_INDEX_REPLACED", "action": "HALT", "match": "test|testCollection"}
```

`WAL_APPENDED` stops any write right after its record reached the collection's write-ahead log (`{collection}.wal`)
and before a page or `pk.idx` byte is written. Arm it with `HALT` and send a `SAVE`: the client gets no answer, and
after a restart `FIND_BY_ID` returns the document, because startup replays the log. `WAL_CHECKPOINT_FORCED` stops a
checkpoint after it forced the pages and `pk.idx` and before it rewrote the log; a restart loses and duplicates
nothing.

```json
{"type": "ARM_FAULT", "point": "WAL_APPENDED", "action": "HALT", "match": "test|testCollection"}
```

`FILE_FORCED` with `FAIL` makes the next force of the named file throw, as a failed `fsync` would: its `match` is a
file name, or a folder name followed by `/`. Arm it on the collection's log and send a `SAVE`: the write whose
force failed answers a `500-*` and is not acknowledged

```json
{"type": "ARM_FAULT", "point": "FILE_FORCED", "action": "FAIL", "match": "testCollection.wal"}
```

Every `500-*` answer is a failure inside the server — a disk that is full or unwritable, a file that could not
be read — and cannot be provoked from this playbook; the server log names the cause. That includes a
`DELETE_PROCEDURE`, `DELETE_SCHEDULE`, `DELETE_TRIGGER`, `DELETE_ENTRYPOINT` or `DELETE_SCHEMA` whose file could not
be removed (`500-28`, `500-32`, `500-30`, `500-39`, `500-26`), a `DELETE_STATIC_MOUNT` whose file could not be removed
(`500-45`), and a `SAVE_ENTRYPOINT` or `SAVE_STATIC_MOUNT` whose file could not be written (`500-38`, `500-44`): the definition is still in force, where it used to answer `OK` and come
back on the next load. One of them changes what a
client does next: `500-33` is a commit that failed after its commit point. The transaction stays open and keeps
its locks, and re-sending `COMMIT_TRANSACTION` finishes it once the fault is gone. Until then a `SAVE`,
`BULK_SAVE` or `DELETE` sent on that connection answers `500-33` too and is not buffered: an op added after the
commit point would be applied by recovery although the client never committed it, and could never be rolled back. The
server also re-drives that commit by itself, with a backoff from 100 ms up to 5 s, on the connection's own thread
(the one that holds the locks), both while the client is idle and after it disconnects, so freeing the space
unblocks the collections without a restart; a `COMMIT_TRANSACTION` re-sent after such a background finish answers
`OK`.

`500-34` is the single-document counterpart: a `SAVE`, `BULK_SAVE` or `DELETE` (or any other write) whose
write-ahead-log record was forced but which could neither be applied nor taken back, because the disk filled
between the two. The record is the commit point, so the write may already have taken effect: it is applied before
the collection is next read or written (marking its documents pending for the indexes and evicting their cached
copies), or at the next startup. Treat it like `503-8`: retrying is only safe for an idempotent write.
