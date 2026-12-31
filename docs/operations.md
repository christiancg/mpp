# MPP operations guide

How to run an MPP server for other people: what to set before the first start, how much memory and disk it needs,
how to secure, watch, back up and stop it, what its log lines mean and how to recover when something goes wrong.

To try it on your own machine first, follow the [Quickstart](../QUICKSTART.md). The wire protocol is in
[protocol.md](protocol.md), clusters are in [clustering.md](clustering.md) and upgrades in
[compatibility.md](compatibility.md). MPP is still experimental (see the [README](../README.md#status)), so this
guide describes what the server does today, not a promise that it is ready for data you can't afford to lose.

- [Deployment checklist](#deployment-checklist)
- [Running the server](#running-the-server)
- [Bootstrap](#bootstrap)
- [Configuration](#configuration)
- [Sizing](#sizing)
- [Security hardening](#security-hardening)
- [Monitoring](#monitoring)
- [Logs](#logs)
- [Backups](#backups)
- [Shutdown and restart](#shutdown-and-restart)
- [Durability](#durability)
- [Upgrades](#upgrades)
- [Recovery runbook](#recovery-runbook)
- [Running a cluster](#running-a-cluster)

## Deployment checklist

| Item | What to set | Why |
|---|---|---|
| Runtime | JDK 27 or newer, or the Docker image | The build requires it |
| Admin password | `defaultAdminPassword` for the first start, then a second admin with [`CREATE_USER`](protocol.md#create_user-admin-only) | The server won't start without one, and a lost admin password can't be reset ([Bootstrap](#bootstrap), [Recovery](#a-lost-admin-password)) |
| Data directory | `dataPath` on a local disk that honours `fsync`, with `syncWrites=true` | Otherwise a power loss can lose acknowledged writes ([Durability](#durability)) |
| Files directory | `filesPath` on its own volume (`/app/files` in Docker), on a disk that honours `fsync` | Uploaded files never share space or I/O with the documents, and a full files volume doesn't stop document writes ([files.md](files.md)) |
| File modes | `chmod 700` on `dataPath`, `filesPath` and `logPath`, `chmod 600` on `mpp.cfg`, the keystore and the resource key | They hold password hashes, data and secrets ([File permissions](#file-permissions)) |
| Resource key | `resourceKeyPath` on a volume that outlives the container (mount `/app/certs` in Docker), backed up with the data, and the same file copied to every node of a cluster before it starts | Every [secret](simplejs.md#configs-and-secrets) is sealed with it: without the file no secret can be read, so a server whose projects hold a secret, and every cluster node, refuses to start without it ([Backups](#backups)) |
| Network | `bindAddress` set to the interface clients use | Blank binds every interface |
| HTTP entrypoints | `httpPort=0` if you don't use [entrypoints](protocol.md#http-entrypoints), otherwise `httpBindAddress` and a firewall rule for `8990` | The listener is on by default on every interface, HTTPS-only with the client port's keystore when `tlsEnabled=true` |
| TLS | `tlsEnabled=true`, a CA-issued keystore and your own `tlsKeystorePassword` | Without it passwords and documents travel in plaintext ([TLS](#tls--secure-connections)) |
| Limits | Every protective limit above `0` | `0` turns a limit off ([Security hardening](#security-hardening)) |
| Script fetch | `scriptFetchAllowlist` narrowed to the hosts your scripts call, or `scriptFetchEnabled=false` | The shipped `*` lets any script call any public host |
| Script net | `scriptNetAllowlist` narrowed to the `host:port` pairs your scripts connect to, or `scriptNetEnabled=false` | The shipped `*` lets any script open a TCP connection to any public host and port |
| Shutdown | `shutdownTimeoutMs` below the supervisor's kill grace period | Docker kills after 10 s, the default budget is 15 s ([Shutdown and restart](#shutdown-and-restart)) |
| Memory | A container memory limit or `-Xmx`, and `cacheMaxBytes=auto` unless you measured | [Sizing](#sizing) |
| Monitoring | `metricsPort`, a `metricsToken` if it leaves loopback, and the alerts below | [Monitoring](#monitoring) |
| Backups | A scheduled `--dump`, a script that recreates users, grants, shared modules and secrets, and a restore drill | A dump carries no users, no shared modules and no secret values ([Backups](#backups)) |
| Logs | `logPath` with room for `(maxLogFiles + 1) x 2 x maxLogFileBytes` | [Logs](#logs) |
| Health check | The image's `HEALTHCHECK`, or `--health` from your supervisor | [Health checks](#health-checks) |

## Running the server

The server ships without an admin password, so put one in the `mpp.cfg` of the working directory before the first
start:

```bash
mvn clean package -DskipTests
echo "defaultAdminPassword=<choose-a-strong-password>" >> mpp.cfg
java -XX:+UseG1GC -XX:G1PeriodicGCInterval=60000 -Djdk.nio.maxCachedBufferSize=262144 -jar target/mpp.jar
```

Keep those three JVM flags, they are explained in [Sizing](#sizing).

With Docker, set `MPP_ADMIN_PASSWORD` and the entrypoint writes it into the container's config. There is no build
argument for it, because a password given to `docker build` stays in the image layers. For anything else, including
the TLS and cluster secrets, mount your own `mpp.cfg` over the image's (and then put the password in that file, the
variable can't write into a read-only mount):

```bash
docker build -t mpp .
docker run -p 8989:8989 -p 8990:8990 -v ./db:/app/db -v ./files:/app/files -v ./certs:/app/certs -v ./mpp.cfg:/app/mpp.cfg:ro mpp
```

Port `8990` is the [HTTP entrypoint](protocol.md#http-entrypoints) listener. Leave out `-p 8990:8990` if you don't use
entrypoints.

The image runs as the unprivileged `mpp` user, so a host directory mounted over `/app/db`, `/app/logs` or `/app/certs`
must be writable by its uid, and so must one over `/app/files`, the projects' files (`docker run --rm --entrypoint id mpp` prints it). It also has a `HEALTHCHECK`, see
[Health checks](#health-checks).

`/app/certs` is not a volume, but it holds the resource key the server generates on its first start
(`certs/resources.key`), and the projects' [secrets](simplejs.md#configs-and-secrets) can't be read without it. Once a
project holds a secret, mount it (`-v ./certs:/app/certs`): a container created again from the image without it
refuses to start with `The server will not start: the resource key ... does not exist (resourceKeyPath)` until the file
is back.

### On Windows

The jar runs unchanged on Windows with a JDK 27 for its architecture (Temurin for x64, Zulu or Liberica for ARM64). Start
it from PowerShell with the same command. The data directory and dumps use line feeds everywhere, so they move between
Windows, Linux and macOS as they are. What differs:

- Java can't sync a directory to disk on Windows, so the server logs a `DURABILITY WARNING` and runs with
  `syncWrites=false` ([Durability](#durability)). Set `syncWrites=false` yourself to silence it.
- The owner-only file modes are POSIX only. On NTFS put `dataPath`, `logPath`, the keystore and the resource key under
  a directory only the server's account can read.
- Windows Defender Firewall blocks `java.exe` until you allow it:
  `New-NetFirewallRule -DisplayName mpp -Direction Inbound -Protocol TCP -LocalPort 8989 -Action Allow`.
- Ctrl+C in the server's console runs the normal shutdown. `Stop-Process` or Task Manager is a hard kill, and the next
  start recovers as after a crash.
- Each connection holds a platform thread on Windows, so keep that in mind when you size `maxConnections`.
- Windows PowerShell 5.1 strips the double quotes inside `--exec '<json>'`. Put the requests in a file instead:
  `cmd /c "java -jar mpp.jar --exec < requests.jsonl"`.

## Bootstrap

On the first start, when no admin user exists, the server creates one from `defaultAdminUsername` and
`defaultAdminPassword`. It refuses to start, with one `FATAL` line and no port opened, when:

- `defaultAdminPassword` is `administrator` (the old default), one of the most common passwords (`password123`,
  `changeme`, `12345678` and so on) or the same as the username, in any letter case. This applies even when an admin
  already exists.
- `defaultAdminPassword` is blank or shorter than 8 characters and no admin exists yet.

Once the admin exists both keys are ignored and you can remove the password from `mpp.cfg`. The server only checks
the configured value, never the stored hash, so if your admin was created with `administrator` in an older setup,
change its password with [`SET_PASSWORD`](protocol.md#set_password).

## Configuration

The server reads `mpp.cfg` from its working directory. It only needs the keys you want to change, every missing key
takes the default below. Lines starting with `#` are comments. Every value is checked at startup, and any invalid one
stops the server with a `FATAL` line listing all of the problems.

Sizes are written like `64Kb`, `2Mb` or `1Gb`, times are in milliseconds. For the protective limits, `0` turns the
limit off and the server names it in a `SECURITY WARNING` at every start.

A typical production `mpp.cfg`:

```
bindAddress=10.0.0.5
defaultAdminPassword=<choose-a-strong-password>
tlsEnabled=true
tlsKeystorePath=certs/mpp.p12
tlsKeystorePassword=<your-keystore-password>
# the metrics port leaves loopback, so it needs a token
metricsPort=9100
metricsBindAddress=0.0.0.0
metricsToken=<a-long-random-token>
# only the hosts scripts really call
scriptFetchAllowlist=api.example.com
# below Docker's 10 s kill grace period
shutdownTimeoutMs=8000
```

### Network and connections

| Key | Default | What it does |
|---|---|---|
| `port` | `8989` | Client port |
| `bindAddress` | blank | Interface the client port binds to. Blank binds all of them, `127.0.0.1` only accepts local clients |
| `maxConnections` | `100` | Client connections open at once. `0` means unlimited |
| `maxUnauthenticatedConnectionsPerAddress` | `16` | Connections one address may hold before logging in, then `503-14`. Clients behind one NAT share it |
| `maxUnauthenticatedInvalidRequests` | `5` | Bad requests a connection may send before logging in, then it is closed |
| `authTimeoutMs` | `10000` | Time a new connection has to log in, then `408-4` and it is closed |
| `maxRequestBytes` | `64Mb` | Largest request line once logged in (64 KiB before), then `400-22` and the connection is closed |
| `clientOutboundQueueMaxBytes` | `16Mb` | Unread responses and LISTEN updates one connection may pile up before it is closed with `413-1` |
| `maxUnsentResponseBytes` | `auto` | Unsent responses the whole server may hold before large reads answer `503-17`. `auto` is a quarter of the heap |
| `clientWriteStallTimeoutMs` | `30000` | A client that reads less than 64 KiB of its responses in this time is disconnected |

### Authentication

| Key | Default | What it does |
|---|---|---|
| `defaultAdminUsername` | `admin` | Name of the first admin, 3-64 characters from `A-Z a-z 0-9 _ -` |
| `defaultAdminPassword` | blank | Password of the first admin, see [Bootstrap](#bootstrap) |
| `maxFailedAuthAttempts` | `5` | Failed logins one connection may make. The last one answers `401-4` and closes it |
| `authFailureDelayBaseMs` | `250` | Delay after a failed login for the same user and address, doubled on each failure |
| `authFailureDelayMaxMs` | `30000` | Longest delay |
| `maxConcurrentPasswordChecks` | `auto` | Password hashes computed at once. `auto` is one per processor |
| `authVerifierCacheEnabled` | `true` | Lets a repeated correct login skip the slow hash. The password itself is never kept |

### TLS

| Key | Default | What it does |
|---|---|---|
| `tlsEnabled` | `false` | Encrypt client connections and refuse plaintext ones |
| `tlsKeystorePath` | `certs/mpp.p12` | PKCS12 keystore with the key and certificate. A self-signed one is generated here if missing |
| `tlsKeystorePassword` | `change_it` | Password of the keystore |

### Metrics endpoint

| Key | Default | What it does |
|---|---|---|
| `metricsPort` | `0` | Port of the [Prometheus endpoint](#metrics). `0` turns it off |
| `metricsBindAddress` | `127.0.0.1` | Interface the metrics port binds to |
| `metricsToken` | blank | Bearer token a scrape must send. Blank asks for none |

### Storage and durability

| Key | Default | What it does |
|---|---|---|
| `dataPath` | `db` | Data directory, created `0700` if missing |
| `maxPageBytes` | `2Mb` | Size of a page file, larger than `maxDocumentBytes` |
| `maxDocumentBytes` | `1Mb` | Largest document |
| `syncWrites` | `true` | Force every write to disk before answering, see [Durability](#durability) |
| `walCheckpointBytes` | `8Mb` | Write-ahead log size that starts a checkpoint. Bigger means fewer checkpoints and a longer replay after a crash |
| `walIdleCheckpointMs` | `60000` | Checkpoint a log that has been idle this long. `0` turns it off |
| `shutdownTimeoutMs` | `15000` | Time budget of a graceful shutdown |

### Logging

| Key | Default | What it does |
|---|---|---|
| `logPath` | `logs` | Log directory, created `0700` if missing. Only expired `yyyy-MM-dd.log` files are ever deleted from it |
| `logLevel` | `INFO` | Lowest severity written: `FATAL`, `ERROR`, `WARNING` or `INFO` |
| `maxLogFiles` | `7` | Days of logs kept |
| `maxLogFileBytes` | `100Mb` | Size at which the day's file rolls over to `yyyy-MM-dd.1.log` |

### Memory and caches

| Key | Default | What it does |
|---|---|---|
| `cacheMaxBytes` | `auto` | Document and index cache. `auto` is 40% of the heap, a size is capped at 60%, `0` is unlimited and `-1` turns caching off |
| `transientLoadPermits` | `4` | Index loads too big for the cache that may run at once. The rest wait |
| `metadataCacheMaxBytes` | `72Mb` | Cache of procedures, schemas, schedules and entrypoints, on top of `cacheMaxBytes` |
| `metadataCacheMaxEntries` | `4096` | Cache of trigger lists and "not found" answers, by count. `0` reads from disk every time |
| `procedureCacheMaxEntries` | `128` | Compiled procedures kept. `0` compiles on every call |
| `procedureCacheMaxBytes` | `16Mb` | Heap the compiled procedures and scripts may hold |
| `schemaPatternCacheMaxBytes` | `32Mb` | Heap the compiled schema regular expressions may hold |

### Background work

| Key | Default | What it does |
|---|---|---|
| `backgroundThreads` | `10` | Workers that update the field indexes and admin data after a write |
| `backgroundQueueMaxEvents` | `200000` | Background events queued. When full, writes wait and then answer `503-16` with nothing written |
| `backgroundBacklogWaitMs` | `5000` | How long such a write waits for room. `0` refuses at once |

### Queries

| Key | Default | What it does |
|---|---|---|
| `indexScanFallbackPercent` | `25` | Share of a collection of 4096+ documents an index match may cover before the query scans instead. `100` always uses the index |
| `maxFilterOperands` | `10000` | Values in an `IN`/`NOT_IN`, vertices of a `within` polygon, operators in a filter or `MAP`, and `set` and `unset` entries of a `SAVE` with their operands, then `400-27`. `0` means no limit |
| `maxVectorDimensions` | `16384` | Components of a `#vector(...)` value |
| `aggregateTimeoutMs` | `300000` | Time budget of an `AGGREGATE` or a `LISTEN`'s first run, then `408-6` |
| `aggregateMaxResultBytes` | `auto` | Memory one `AGGREGATE` may build, then `400-36`. `auto` is a quarter of the heap |
| `aggregateTotalMaxBytes` | `auto` | Memory all running pipelines may hold together, then `503-20`. `auto` is a quarter of the heap |
| `deleteMaxMatches` | `100000` | Documents a `DELETE` with a `condition` may delete, then `400-44` and nothing is deleted |
| `updateMaxMatches` | `100000` | Documents a `SAVE` with a `condition` may update, then `400-45` and nothing is written |

### Transactions and snapshots

| Key | Default | What it does |
|---|---|---|
| `transactionLockTimeoutMs` | `5000` | How long a transactional write waits for a busy collection before the transaction aborts with `409-5` |
| `transactionIdleTimeoutMs` | `30000` | A transaction idle this long is rolled back, then `409-16` |
| `transactionMaxAgeMs` | `600000` | Oldest a transaction may get before it is rolled back with `408-5` |
| `transactionMaxOperations` | `100000` | Operations one transaction may buffer, then `400-26` |
| `transactionMaxBytes` | `256Mb` | Document bytes one transaction may buffer, then `400-26` |
| `transactionTotalMaxBytes` | `auto` | Document bytes all open transactions may buffer together, then `503-21`. `auto` is a quarter of the heap |
| `snapshotMaxBytes` | `1Gb` | Old document versions one [snapshot](protocol.md#snapshots-start_snapshot-read_snapshot-release_snapshot) may keep, then `409-17` |
| `maxSnapshots` | `4` | Snapshots open at once, then `503-22` |
| `snapshotIdleTimeoutMs` | `300000` | A snapshot unread this long is released |

### LISTEN

| Key | Default | What it does |
|---|---|---|
| `maxListensPerConnection` | `64` | Registrations per connection, then `400-25` |
| `maxListensPerUser` | `256` | Registrations per user across connections, then `400-38` |
| `maxListens` | `10000` | Registrations on the server, then `400-25` |
| `listenMaxRequestBytes` | `1Mb` | Largest `LISTEN` request, then `400-37` |
| `listenMaxRetainedBytes` | `64Mb` | Request bytes all registrations keep together, then `503-15` |
| `listenRerunTimeoutMs` | `10000` | Time budget of a re-run after a write. A late one pushes nothing |
| `listenThreads` | `2` | Workers that re-run the queries after a write |

### Schemas and object limits

| Key | Default | What it does |
|---|---|---|
| `schemaValidationStepBudget` | `5000000` | Validation steps one write may spend on its schema, then `400-23`. A big `BULK_SAVE` may need more |
| `schemaMaxPatternLength` | `4096` | Longest regular expression in a schema, then `400-31`. Keep it equal on every node |
| `maxPatternsPerSchema` | `256` | Regular expressions in one schema, then `400-39`. Keep it equal on every node |
| `filterMaxPatternLength` | `4096` | Longest pattern of a `REGEX` filter operator, then `400-61`. Keep it equal on every node |
| `filterRegexStepBudget` | `1000000` | Steps a `REGEX` filter operator may take on one value, then `400-62`. Keep it equal on every node |
| `maxProjects` | `1000` | User projects, then `400-41` |
| `maxCollectionsPerProject` | `1000` | Collections per project, then `400-40` |
| `maxIndexesPerCollection` | `64` | Field indexes per collection, then `400-42` |
| `maxProceduresPerProject` | `500` | Procedures per project, then `400-34` |
| `maxSharedModules` | `5000` | Shared modules on the server, then `400-57` |

### Scripts

What scripts can do is in [simplejs.md](simplejs.md).

| Key | Default | What it does |
|---|---|---|
| `scriptsEnabled` | `true` | Allow scripts, procedures and [script operators](protocol.md#script-operators-simplejs-in-the-pipeline). Off answers `403-2` |
| `scriptInstructionBudget` | `10000000` | Instructions per run, then `400-11` |
| `scriptTimeoutMs` | `5000` | Time per run, then `408-1` |
| `scriptMaxDepth` | `200` | Call depth, then `400-11` |
| `scriptMaxSourceBytes` | `256Kb` | Largest source, then `400-10` |
| `scriptMaxMemoryBytes` | `64Mb` | Memory for long strings and big arrays per run, then `400-12` |
| `scriptHeapCeilingPercent` | `75` | Heap use, in percent, above which a script asking for more memory is stopped, when the heap is still above it after the latest garbage collection |
| `scriptMaxResultBytes` | `16Mb` | Largest returned value, then `400-15`. Use `db.cursor` for more |
| `scriptMaxArrayLength` | `16777216` | Longest array a single native call may expand, then `400-30` |
| `scriptCursorBatchSize` | `500` | Default batch of `db.cursor` |
| `scriptCursorMaxBatchSize` | `5000` | Largest batch a script may ask `db.cursor` for |
| `scriptMaxLogLines` | `1000` | `console` lines returned, newest kept |
| `scriptMaxLogLineChars` | `4096` | Characters kept per `console` line |
| `scriptTextImportEnabled` | `false` | Allow `importText`, which runs a string as a module |
| `scriptProcedureImportEnabled` | `true` | Allow importing a procedure of the same project as a module |
| `scriptTimeZone` | `UTC` | Time zone scripts see, so every node answers the same |
| `scriptLocale` | `en-US` | Locale scripts format and compare with |
| `scriptOperatorInstructionBudget` | `1000000` | Instructions all script operators of one pipeline may run, then `400-11` |
| `scriptOperatorTimeoutMs` | `2000` | Time for the same, then `408-1` |
| `scriptOperatorMaxSourceBytes` | `16Kb` | Largest script operator, then `400-10` |
| `maxConcurrentScripts` | `64` | Client script runs at once on the node, then `503-6` |
| `maxConcurrentScriptsPerUser` | `32` | Script runs at once per user, triggers, schedules and entrypoints included |
| `maxConcurrentScriptsPerProject` | `48` | Script runs at once per project. The last slot is kept for owners and admins |
| `scriptDebugEnabled` | `true` | Allow [debug sessions](simplejs.md#debugging) (`DEBUG_ATTACH`); off answers `403-7` |
| `maxDebugSessions` | `16` | Debug sessions attached through a node at once (`503-23` past it); `0` lifts it |
| `maxPausedRunsPerDebugSession` | `8` | Runs one debug session keeps paused at once; a further run reaching a breakpoint runs on |
| `scriptDebugMaxPauseMs` | `600000` | Longest single pause; past it the run is released and runs to its end |
| `scriptQueueWaitMs` | `250` | How long a run waits for a free slot before `503-6` |

### Script fetch

| Key | Default | What it does |
|---|---|---|
| `scriptFetchEnabled` | `true` | Allow `fetch` from scripts, procedures, triggers and schedules. Needs the server running from its jar |
| `scriptFetchAllowlist` | `*` | Hosts scripts may call: exact hosts, `*.example.com`, or `*` for every public host. Private addresses need an exact entry, an empty list denies all |
| `maxConcurrentFetchesPerRun` | `8` | Fetches one run may have in flight |
| `scriptFetchProxy` | empty | HTTP proxy for every script fetch, `host:port` or `http://host:port`; https tunnels with CONNECT. A target that doesn't resolve locally goes to the proxy only when `scriptFetchAllowlist` names it exactly. No proxy authentication |
| `scriptFetchMaxResponseBytes` | `1Mb` | Largest response body read whole (`text()`, `json()`, `arrayBuffer()`...); a body read through `response.body` is bound by `scriptMaxMemoryBytes` instead |
| `scriptFetchTimeoutMs` | `5000` | Time budget of one fetch |

### Script net

| Key | Default | What it does |
|---|---|---|
| `scriptNetEnabled` | `true` | Allow raw TCP from scripts through the [`net` module](simplejs.md#the-net-module), on the same surfaces as `fetch` |
| `scriptNetAllowlist` | `*` | `host:port` pairs scripts may connect to: `host:*`, `*.example.com:port`, `*:port`, `[::1]:port`, or `*` for every public host and port. Private addresses need an exact host, an entry without a port fails startup, an empty list denies all |
| `scriptNetConnectTimeoutMs` | `5000` | Time budget of one connect |
| `scriptNetReadTimeoutMs` | `5000` | Longest wait of one read for data; a timeout closes the socket |
| `maxSocketsPerRun` | `8` | Sockets one run may have open at once |
| `scriptNetMaxBytes` | `64Mb` | Bytes one run may read and write in total |

### Script run history

| Key | Default | What it does |
|---|---|---|
| `scriptRunHistoryEnabled` | `true` | Record finished runs in each project's `script_runs` collection, best effort |
| `scriptRunHistoryKinds` | `CALL_PROCEDURE,TRIGGER,SCHEDULE,SERVICE` | Kinds recorded; `SERVICE` is one row per service instance lifetime. `RUN_SCRIPT`, `ENTRYPOINT`, `MIDDLEWARE` and `BEFORE_TRIGGER` (failures only) can be added |
| `scriptRunHistoryFailureKinds` | `ENTRYPOINT,MIDDLEWARE` | Kinds whose failed runs (an error, a cancelled or a dead-lettered run) are recorded even when the kind isn't in `scriptRunHistoryKinds`, so the `runId` of a failed HTTP request finds its row while successful requests write nothing. Empty records no extra failures |
| `scriptRunHistoryIncludeLogs` | `false` | Keep the run's console output on its row |
| `scriptRunHistoryMaxErrorChars` | `2000` | Characters of an error message kept |
| `scriptRunHistoryQueueMaxRuns` | `10000` | Rows waiting to be written. More are dropped and counted |
| `scriptRunHistoryMaxRows` | `100000` | Rows kept per project. `0` means no cap |
| `scriptRunHistoryRetentionMs` | `604800000` | How long a row is kept (7 days) |
| `scriptRunHistorySweepIntervalMs` | `3600000` | How often old rows are deleted |

### Triggers

| Key | Default | What it does |
|---|---|---|
| `triggersEnabled` | `true` | Fire after triggers on committed writes and run before triggers on writes |
| `triggerThreads` | `2` | Trigger workers |
| `triggerQueueMaxRuns` | `10000` | Trigger runs queued. When full the oldest is dropped and counted |
| `triggerQueueMaxBytes` | `64Mb` | The same queue, in bytes |
| `maxTriggersPerCollection` | `50` | Triggers per collection, then `400-32` |
| `triggerMaxDepth` | `3` | How deep a chain of trigger-fired writes may go |
| `triggerTimeoutMs` | `5000` | Time per trigger run, unless the trigger sets its own `timeoutMs` |
| `triggerMaxTimeoutMs` | `300000` | Largest `timeoutMs` a trigger may ask for, then `400-14`. It also caps saved triggers at run time |
| `triggerRunLogEnabled` | `true` | Record a run before it starts, so a crash doesn't lose it. The record stays on the node |
| `triggerRunRetentionMs` | `86400000` | How long an orphaned pending run is kept (1 day) |
| `triggerMaxAttempts` | `3` | Attempts before a failing run is [dead-lettered](#dead-lettered-trigger-runs) |
| `triggerRetryBackoffMs` | `1000` | Pause before a retry, doubled each time |
| `triggerRetryMaxBackoffMs` | `60000` | Longest pause between retries |
| `triggerDeadLetteredRunRetentionMs` | `604800000` | How long a dead-lettered run is kept (7 days) |
| `maxDeadLetteredRunsPerProject` | `10000` | Dead-lettered runs kept per project. `0` means no cap |
| `beforeTriggerInstructionBudget` | `200000` | Instructions all the before triggers of one request may run |
| `beforeTriggerTimeoutMs` | `200` | Time for the same. Past it the write is refused with `408-1` |

### Schedules

| Key | Default | What it does |
|---|---|---|
| `schedulesEnabled` | `true` | Fire schedules. Off answers `403-9` to the schedule operations |
| `scheduleThreads` | `2` | Schedule workers |
| `scheduleQueueMaxRuns` | `100` | Due runs waiting. When full the oldest is dropped |
| `scheduleTickIntervalMs` | `1000` | How often due schedules are checked, the finest a schedule can fire |
| `scheduleRefreshIntervalMs` | `60000` | How often the schedule list is reloaded from disk |
| `scheduleTimeoutMs` | `30000` | Default time per run |
| `scheduleMaxTimeoutMs` | `300000` | Largest `timeoutMs` a schedule may ask for, then `400-29` |
| `maxSchedulesPerProject` | `100` | Schedules per project |
| `maxSchedulesPerUser` | `500` | Schedules one user defines across all projects, then `400-33` |
| `scheduleMinIntervalMs` | `1000` | Smallest `intervalMs`, below it `400-35` |

### HTTP entrypoints

What an entrypoint does is in [protocol.md](protocol.md#http-entrypoints), and what a static mount serves in
[protocol.md](protocol.md#static-mounts).

Behind a reverse proxy, forward the original `Host` header (nginx `proxy_set_header Host $host;`), or `httpHostProjects`
never sees the name the browser asked for.

| Key | Default | What it does |
|---|---|---|
| `httpPort` | `8990` | Port of the HTTP entrypoint listener, different from `port`, `metricsPort` and `clusterPort`. `0` turns it off. HTTPS when `tlsEnabled=true` |
| `httpBindAddress` | blank | Interface the entrypoint listener binds to. Blank binds all of them |
| `httpMaxConnections` | `10000` | HTTP connections open at once, then `503` and the connection is closed. `0` means no cap |
| `httpMaxRequestBytes` | `64Mb` | Largest request body, then `413` without reading it |
| `httpReadTimeoutMs` | `10000` | Time the request head, and then its body, has to arrive, then `408` and the connection is closed |
| `httpIdleTimeoutMs` | `5000` | Time a kept-alive connection may wait for its next request |
| `entrypointTimeoutMs` | `30000` | Default time per run |
| `entrypointMaxTimeoutMs` | `300000` | Largest `timeoutMs` an entrypoint may ask for, then `400-48` |
| `maxEntrypointsPerProject` | `1000` | Entrypoints per project, then `400-47` |
| `maxLiveStreams` | `10000` | [Live entrypoint](protocol.md#live-entrypoints) streams open on a node, then `503`. `0` turns live entrypoints off |
| `maxLiveStreamsPerProject` | `1000` | Live streams open in one project on a node, then `503`. `0` means no per-project cap |
| `maxLiveQueriesPerStream` | `8` | Queries one `stream()` call may name, then the run throws `RangeError` |
| `liveStreamLifetimeMs` | `3600000` | Longest a live stream stays open before it closes and the browser reconnects, re-running the procedure |
| `liveHeartbeatIntervalMs` | `15000` | Keep-alive interval on a live stream; a redeployed entrypoint or procedure closes its open streams within this time |
| `liveMaxEventBytes` | `1Mb` | Largest result one live event may carry; a larger one closes the stream |
| `liveRetryMs` | `3000` | The `retry:` a live stream sends, plus up to the same again at random, so reconnects after a restart spread out |
| `maxMiddlewaresPerProject` | `64` | HTTP middlewares per project, then `400-50` |
| `maxStaticMountsPerProject` | `64` | Static mounts per project, then `400-54` |
| `httpHostProjects` | blank | `host=project` pairs separated by commas, like `shop.example.com=shop,admin.example.com=backoffice`. A request whose `Host` names a mapped host is routed inside that project from the root path, entrypoints and static mounts alike. Hosts compare case-insensitively, without a port or a trailing dot; a host that isn't a DNS name, an invalid project name or a host listed twice stops the server at startup. Blank maps none |

### Project files

What project files are and how they behave is in [files.md](files.md).

| Key | Default | What it does |
|---|---|---|
| `filesPath` | `files` | Directory of the projects' files, created `0700` if missing. It must neither equal, contain nor sit inside `dataPath` or `logPath`; in Docker it is its own volume, `/app/files` |
| `filesMaxFileBytes` | `64Mb` | Largest file, then `413-2` |
| `filesMaxReadBytes` | `16Mb` | Most bytes one `READ_FILE` answers; a client reads a larger file window by window |
| `filesMaxBytesPerProject` | `0` | Most bytes of files one project holds, then `413-3`. `0` means no cap |
| `maxFileEntriesPerProject` | `100000` | Most files and directories one project holds, then `413-3`. A project's file index stays in memory once used, about 200 bytes per entry |
| `dataMaxBytesPerProject` | `0` | Default `dataBytes` [project quota](#project-quotas): bytes of stored documents one project holds, then `413-4` on the next save. `0` means no cap |

### Project resources

Configs, secrets and services a project's scripts reach through the `resources` module, managed with
[`SAVE_RESOURCE`](protocol.md#save_resource), [`DELETE_RESOURCE`](protocol.md#delete_resource) and
[`LIST_RESOURCES`](protocol.md#list_resources). How services start, run and stop is in
[simplejs.md](simplejs.md#a-services-lifecycle). An option a service sets in its definition wins over the matching
default below, within the `serviceMax*` ceilings.

| Key | Default | What it does |
|---|---|---|
| `resourceKeyPath` | `certs/resources.key` | The key every secret is sealed with: 32 random bytes in Base64 on one line, relative to the working directory. A standalone server creates it owner-only when it is missing and no project holds a secret yet, forced to the device with its directory before it is used (a failed force removes it and stops the start, and the next start creates it again), and never rewrites it. Back it up with the data ([Backups](#backups)): a new key can't read what the old one sealed, so once some project holds a secret a missing file stops the start instead. A cluster node never creates one: without the file it refuses to start, and every node must hold the same file. A file that can't be read stops the start when some project holds a secret, and is a warning otherwise |
| `maxResourcesPerProject` | `256` | Resources per project, then `400-59` |
| `resourceMaxValueBytes` | `64Kb` | Largest config or secret value, serialized as JSON, then `400-58` |
| `servicesEnabled` | `true` | Whether this node starts service instances. With `false`, a script's `resources.get` of a service throws, while services can still be saved |
| `maxServicesPerNode` | `64` | Service instances running on one node at once; a call that would start one more rejects, and a run that lets it escape answers `503-24` (never retried, since the run may have written first) |
| `maxServicesPerProject` | `16` | Default `services` [project quota](#project-quotas): service instances one project runs on one node; past it a call that would start one more rejects with `ProjectServiceQuotaError`, `503-25` if it escapes (never retried) |
| `serviceMaxMemoryBytesPerProject` | `auto` | Default `serviceMemoryBytes` [project quota](#project-quotas): memory one project's running service instances reserve on one node, each reserving `serviceTurnMaxMemoryBytes`. `auto` is half the JVM's max heap |
| `serviceMaxInstructionsPerSecondPerProject` | `50000000` | Default `serviceInstructionsPerSecond` [project quota](#project-quotas): SimpleJS instructions per second one project's services run on one node, averaged over 10 seconds; past it the next turn waits instead of failing |
| `serviceIdleTimeoutMs` | `300000` | A service instance with no call for this long is stopped, unless the service sets `idleTimeoutMs` |
| `serviceStartTimeoutMs` | `10000` | Budget of a service's `start()` |
| `serviceStopTimeoutMs` | `2000` | When an instance is retired, how long the calls it is running get to finish, and then how long its `stop()` may take, before what is left is rejected and its sockets are closed |
| `serviceCallTimeoutMs` | `5000` | Longest wait for one call into a service, unless the service sets `callTimeoutMs`. A caller with less time left waits only that long |
| `serviceMaxCallTimeoutMs` | `60000` | Largest `callTimeoutMs` a service may set, then `400-58` |
| `serviceMaxPendingCalls` | `256` | Calls one instance may have waiting or running at once, and the largest `maxPendingCalls` a service may set (then `400-58`) |
| `serviceTurnInstructionBudget` | `10000000` | Instructions one service turn (a call, a timer or a finished read, with its promise callbacks) may run before the instance fails |
| `serviceTurnTimeoutMs` | `5000` | Time one service turn may spend running JavaScript before the instance fails. Waiting on I/O between turns doesn't count |
| `serviceTurnMaxMemoryBytes` | `64Mb` | Memory one service turn may allocate, less what the instance's event loop still holds, before the instance fails |
| `maxSocketsPerService` | `32` | Sockets one service instance may hold open. A service has no `scriptNetMaxBytes` budget |
| `serviceRestartBackoffMs` | `1000` | How long a failed instance keeps answering its failure before the next call starts a new one |

### Cluster

How a cluster behaves is in [clustering.md](clustering.md).

| Key | Default | What it does |
|---|---|---|
| `clusterEnabled` | `false` | Run as a cluster node |
| `clusterPort` | `9990` | Node-to-node port, different from `port` |
| `clusterBindAddress` | `0.0.0.0` | Interface the cluster port binds to |
| `clusterAdvertisedAddress` | `127.0.0.1` | Address the other nodes use to reach this one |
| `clusterSeeds` | blank | Comma-separated `host:port` of nodes to join through. Empty on the first node |
| `nodeId` | blank | Stable node id. Blank generates one and keeps it in `dataPath/cluster/node.id` |
| `clusterExpectedSize` | `1` | Node count the write quorum is based on until membership settles |
| `clusterSecret` | blank | Shared secret of the cluster port, at least 32 characters. Required in a cluster |
| `clusterTlsEnabled` | `false` | Mutual TLS between nodes, with one keystore shared by all of them |
| `clusterMaxFrameBytes` | `256Mb` | Largest node-to-node message, at least twice `maxRequestBytes` |
| `clusterHandshakeTimeoutMs` | `5000` | Time a new peer connection has to introduce itself |
| `clusterMaxClockSkewMs` | `3600000` | A version further than this in the future is refused. Keep it above the real clock skew |
| `gossipIntervalMs` | `1000` | Heartbeat interval |
| `suspectTimeoutMs` | `5000` | Silence before a node is SUSPECT and the others take over its collections |
| `deadTimeoutMs` | `15000` | Silence before a node is DEAD and the transactions its clients had open on other nodes are rolled back, more than `suspectTimeoutMs` |
| `deadEvictionMs` | `86400000` | Time a DEAD node still counts for the quorum before it is dropped. Longer than any outage you expect to come back from |
| `deadProbeIntervalMs` | `10000` | How often a SUSPECT or DEAD node is probed, so two sides of a healed partition find each other |
| `replicationAckTimeoutMs` | `5000` | Longest wait for the replication quorum |
| `virtualNodesPerNode` | `128` | Points per node on the hash ring |
| `readFallbackToLocal` | `true` | Serve a read locally when the owner can't be reached |
| `antiEntropyIntervalMs` | `60000` | How often a node reconciles its collections with its peers |
| `tombstoneRetentionMs` | `86400000` | How long delete markers are kept. Longer than any node downtime you expect |
| `scriptRoutingEnabled` | `true` | Let a script run on a less loaded node. The script settings must match on every node |
| `scriptLocalityWeight` | `50` | 0-100, how much script placement prefers a node owning the project's collections over load |

### Testing only

| Key | Default | What it does |
|---|---|---|
| `faultInjectionEnabled` | `false` | Lets an admin pause or halt the node over the wire. Never in production |
| `powerLossShadowPath` | blank | Directory for the power-loss test harness. Needs `faultInjectionEnabled`, outside `dataPath` |

## Sizing

The heap holds four things:

- the document and index cache, `cacheMaxBytes` (40% of the heap with `auto`);
- the metadata caches, `metadataCacheMaxBytes` (72 MiB) plus the procedure and schema caches;
- scripts, up to `maxConcurrentScripts x scriptMaxMemoryBytes` (64 x 64 MiB) when every slot runs a greedy script, though
  `scriptHeapCeilingPercent` stops scripts once the heap passes 75%;
- script sockets, up to `maxConcurrentScripts x maxSocketsPerRun` (64 x 8) open connections, each holding a virtual
  thread and one read's worth of bytes while a read is pending; a busy `net` user needs a file-descriptor limit to
  match;
- [services](simplejs.md#services), up to `maxServicesPerNode x serviceTurnMaxMemoryBytes` (64 x 64 MiB) while every
  instance runs a greedy turn, plus whatever each one keeps between turns, which only `scriptHeapCeilingPercent` bounds,
  and up to `maxServicesPerNode x maxSocketsPerService` (64 x 32) more open connections. Services don't take script
  slots, so this comes on top of the scripts' share;
- everything else: the collector's headroom, requests and responses in flight, open transactions and running
  aggregates (the last two capped at a quarter of the heap each).

The image gives the JVM 70% of the container's memory limit, so in Docker the only number to pick is that limit. Change
the share with `-e JDK_JAVA_OPTIONS=-XX:MaxRAMPercentage=50` (or `-Xmx`). The startup log warns when the budgets don't
fit the heap. A small cached document takes about 3 KiB of heap, against under 200 bytes on disk, so plan the cache
around the data you query most. The README's [performance section](../README.md#performance) shows what the server
does with 100,000 documents in 4 GiB.

A `REGEX` or `TEXT` filter on an indexed field tests each distinct indexed value once and reads no documents, so it
costs in proportion to the number of distinct values: cheap on names, emails, titles and tags, close to a scan on long
free text where almost every value is distinct. A `REGEX` anchored with a literal prefix (`^abc`) only walks that
prefix's slice of the index. On long free text, give the field a [text index](protocol.md#pattern-and-word-search)
instead: it costs one posting per word per document, about the size of the text it covers, and a `TEXT` over it reads
only the documents holding the query words. Its build keeps the words in memory up to the build's share of `cacheMaxBytes`
and spills sorted runs next to the index past that, which are merged into the index and deleted when it finishes.

### Memory management

`cacheMaxBytes` is the cache's own estimate of the heap it holds, checked every 5 seconds. When it goes over, the least
used collections and indexes are evicted, documents first and primary keys last. `0` never evicts and `-1` reads
everything from disk (admin data is always cached). With `auto` nothing needs sizing. With an explicit value, give the
heap about twice `cacheMaxBytes` plus the metadata and script budgets, and the startup log tells you when that's off.

A primary key or field index too big for `cacheMaxBytes` is never cached and the log says so once. It still works, but
reads and writes on it go to disk, so raise `cacheMaxBytes` above the size the warning gives if you query it.

The process takes more memory than the heap: metaspace, compiled code and unused committed heap are outside it.

### JVM flags

- `-XX:+UseG1GC`: ZGC needed about 21% more heap for the same data and 2.5 times the process memory. The flag is
  explicit because the JVM picks SerialGC by itself in a container under 2 CPUs or 1792 MiB.
- `-XX:G1PeriodicGCInterval=60000`: lets an idle server give back the heap it no longer uses. Without it the process
  stays at its peak after a burst.
- `-Djdk.nio.maxCachedBufferSize=262144`: stops the JDK from caching a native buffer per thread for large file writes,
  outside the heap. Without it, restoring a dump with large documents on a 512 MiB container ran out of memory.

On a glibc host (the image uses Alpine), the same server uses about 185 MiB more native memory. With `java -jar` there,
set `MALLOC_ARENA_MAX=2`, consider `-XX:TrimNativeHeapInterval=60000`, and keep the heap nearer the JVM's default
quarter of memory than the image's 70%.

### Entrypoint traffic

Every [HTTP entrypoint](protocol.md#http-entrypoints) request runs a script, so the three script-concurrency keys are
what size entrypoint throughput: `maxConcurrentScriptsPerUser` (32, counted against the entrypoint's definer, so all
traffic to one user's entrypoints shares those slots), `maxConcurrentScriptsPerProject` (48) and `maxConcurrentScripts`
(64). A request past them answers `503` with `Retry-After: 1`. Raise them for a busy entrypoint, or set one to `0` to
lift it, and keep the script memory worst case above in mind. The body is read only once a run has its slot, so request
bodies in memory are bounded by `maxConcurrentScripts x httpMaxRequestBytes`, not by the open connections.

[Live entrypoint](protocol.md#live-entrypoints) streams hold their connection for up to `liveStreamLifetimeMs` but no
script slot once open, so they count against `httpMaxConnections`, not the script keys. Size `httpMaxConnections` above
`maxLiveStreams` plus the ordinary request traffic. Each stream's queries are re-run like a `LISTEN` on every write to
the collections they read, so many streams over a busy collection cost `listenThreads` time, as many `LISTEN`s would.
Behind a reverse proxy, turn off response buffering for live paths (the server sends `X-Accel-Buffering: no` for nginx)
and set the proxy's read timeout above `liveHeartbeatIntervalMs`.

Each open connection holds a file descriptor. `httpMaxConnections=10000` needs a limit above it (`ulimit -n`) plus room
for the client port and the data files. Docker's default is usually enough, a bare Linux login shell's 1024 is not.

### Project quotas

Every project has fifteen [quotas](protocol.md#set_project_quotas): how many collections, procedures, schedules,
entrypoints, middlewares, static mounts and resources it may define, how many scripts, live streams and services it may
run at once, how many document bytes, file bytes and file entries it may store, and how much memory and CPU its
services may take. Each one defaults to a configuration key (`maxCollectionsPerProject`, `dataMaxBytesPerProject`,
`maxServicesPerProject`, ...); a project overrides only the ones it names, given on `CREATE_PROJECT` or changed later
with `SET_PROJECT_QUOTAS`. Changing a default key changes every project that doesn't override that quota, at the next
restart; a stored override keeps its value.

An admin may set any value. A project's owner, its creator included, may lower a quota or raise it back to the
default, never above it (`403-8`), so a user with `CREATE_PROJECT` cannot grant their project more than the server
gives by default. Set the defaults for the projects you don't watch, and raise the few that need more as the admin.

- The definition counts are checked across the cluster, on the node that coordinates admin changes.
- Scripts, live streams, services, service memory and service CPU are counted per node, like `maxServicesPerNode`.
- `dataBytes` is soft: a save is refused once the project's stored bytes have reached the quota, so the last one
  accepted can cross it, and the total can lag another node's writes by a moment. Deletes are always accepted.
- Service memory is a reservation: each running instance holds `serviceTurnMaxMemoryBytes` of the project's
  `serviceMemoryBytes` for as long as it runs.
- Service CPU is counted in SimpleJS instructions over the last 10 seconds. A project past its share has its next
  service turn wait, so its calls get slower rather than failing, and every service turn yields its carrier thread.
- Lowering a quota below what a project already uses deletes nothing; new definitions, writes and starts are refused
  until it is under the quota again.

`GET_PROJECT_STATS` shows each project's limits and use, and `mpp_quota_refused_total` counts the refusals.

### Debugging

A paused run keeps everything a running one holds: its script slots (so paused runs count against the three concurrency
keys), a trigger thread for a trigger run, the collection's write lock for a before trigger, and the locks of an open
`db.transaction`. A paused schedule run makes the schedule skip its next occurrence. Each pause is bounded by
`scriptDebugMaxPauseMs` and each session by `maxPausedRunsPerDebugSession`, and a session ends with its
connection, so a forgotten debugger releases everything it paused. `script_debug_paused_runs` above zero for long is a
debugger left attached to a busy project.

### Disk

Besides the documents, each collection takes:

| What | Up to |
|---|---|
| Dead space in its pages | Updates and deletes leave the old copy as blank space until the page is compacted, about a third more than the live data |
| Its primary-key index, `pk.idx` | One short row per write since the last compaction |
| Its write-ahead log, `{collection}.wal` | `walCheckpointBytes` (8 MiB), twice that under heavy writes |
| Each field index | The `.idx` file plus a change log, folded back once the log reaches the size of the `.idx` (at least 64 KiB), and at most 4 times that |

And the server as a whole:

| What | Up to |
|---|---|
| Snapshots while a dump runs | `snapshotMaxBytes` (1 GiB) for each of up to `maxSnapshots` (4), deleted when released |
| Script run history | `scriptRunHistoryMaxRows` (100,000) rows per project, for `scriptRunHistoryRetentionMs` (7 days) |
| Dead-lettered trigger runs | `maxDeadLetteredRunsPerProject` (10,000) per project |
| Cluster tombstones | One line per deleted document, for `tombstoneRetentionMs` (1 day) |
| Logs | `(maxLogFiles + 1) x 2 x maxLogFileBytes`, 1.6 GiB with the defaults |

`mpp_document_bytes` and [`GET_PROJECT_STATS`](protocol.md#get_project_stats) give the live document bytes. Keep free
at least the size of the biggest collection's files, plus twice `walCheckpointBytes` for every collection written at
once, plus `snapshotMaxBytes` while dumps run. On a full disk the server stays up and recovers once space is back
([Disk full](#disk-full)), but every write fails until then.

## Security hardening

The server refuses to start with a weak or blank `defaultAdminPassword` ([Bootstrap](#bootstrap)), and with
`scriptFetchEnabled=true` when it doesn't run from its jar. Everything else is a warning at every start, so aim for a
clean startup log:

| Startup line | Remove it with |
|---|---|
| `SECURITY WARNING: tlsEnabled=false, so client connections are plaintext` | `tlsEnabled=true` and a CA-issued keystore ([TLS](#tls--secure-connections)) |
| `SECURITY WARNING: tlsKeystorePassword is still the shipped value` | Your own `tlsKeystorePassword` |
| `SECURITY WARNING: these limits are set to 0, which turns them off` | A positive value for each key it names, unless something in front of the server enforces it |
| `SECURITY WARNING: the data directory (dataPath) at ... is accessible by group or other users` (also the log directory, the keystore, the resource key and `mpp.cfg`) | The `chmod` the line prints ([File permissions](#file-permissions)) |
| `SECURITY WARNING: the metrics endpoint on port ... without a metricsToken` | `metricsToken`, or `metricsBindAddress=127.0.0.1` |
| `SECURITY WARNING: clusterTlsEnabled=false` | `clusterTlsEnabled=true` with one keystore shared by every node |
| `SECURITY WARNING: scriptFetchAllowlist names ... exactly` | Removing that internal host from `scriptFetchAllowlist`, unless scripts must reach it |
| `scriptFetchAllowlist is '*'` | Listing the hosts scripts call, or `scriptFetchEnabled=false` |
| `SECURITY WARNING: scriptNetAllowlist names ... exactly` | Removing that internal `host:port` from `scriptNetAllowlist`, unless scripts must reach it |
| `scriptNetAllowlist lets any script open TCP connections` | Listing the `host:port` pairs scripts connect to, or `scriptNetEnabled=false` |
| `SECURITY WARNING: faultInjectionEnabled=true` | `faultInjectionEnabled=false`, it is for tests only |
| `DURABILITY WARNING: syncWrites=false` | `syncWrites=true` ([Durability](#durability)) |
| `DURABILITY WARNING: syncWrites=true, but this platform cannot sync a directory` | Running on a platform that can |

Beyond that:

- Give each application its own user with the narrowest grant that works ([permission model](protocol.md#permission-model)),
  not the admin.
- Turn `triggersEnabled` off if nobody uses triggers, and `scriptsEnabled` off if nobody runs scripts.
- Every [HTTP entrypoint](protocol.md#http-entrypoints) is public, and its procedure runs with its definer's
  permissions. Anyone who can reach `httpPort` can do through it whatever the procedure does with those grants. Save
  entrypoints as a user that holds only the grants they need, never as an admin or an owner, check what they accept
  inside the procedure, and set `httpPort=0` or `httpBindAddress` when nothing outside should reach them.
- Give an AI assistant connected through [`--mcp`](mcp.md#choose-the-user-it-acts-as) its own user with the narrowest
  grants that work, and pass its password through `MPP_PASSWORD`. The triggers, schedules, entrypoints and mounts it
  saves run as that user afterwards.
- Grant script `RUN` only to people you would hand the project's [secrets](simplejs.md#configs-and-secrets): any script
  of the project can read every secret. Masking keeps them out of logs, errors and run history by accident, not from a
  script written to return them. Save services as a user with only the grants they need, since they run as that user.
- Anyone holding both the resource key and a copy of the data directory can unseal every secret, so don't keep the key's
  backup next to the data's.
- Remove the admin password from `mpp.cfg` once the first admin exists.

### TLS / secure connections

With `tlsEnabled=true` the same protocol runs over TLS and a plaintext client is dropped at the handshake. The same
setting makes the [HTTP entrypoint](protocol.md#http-entrypoints) listener HTTPS-only, with the same keystore and
protocols, so one TLS config covers both listeners and there is nothing more to set. The key and
certificate come from the PKCS12 keystore at `tlsKeystorePath`, unlocked with `tlsKeystorePassword`. Use a CA-issued
certificate in production.

When the keystore doesn't exist the server generates a self-signed one there and keeps it across restarts. That's for
development only, clients won't trust it. A loaded certificate that has expired or expires within 30 days shows up as a
`SECURITY WARNING`.

Without TLS, passwords and documents cross the network in plaintext, so keep such a server on localhost. Change
`change_it` too: anyone who can read the keystore file can extract the private key with it.

### File permissions

On POSIX filesystems every directory the server creates (data, logs, the keystore's and the resource key's directories)
is `0700`, and a generated keystore or resource key is `0600`. The server never changes the mode of something that
already exists. Instead it warns about the data directory, the log directory, the keystore, the resource key and
`mpp.cfg` (which holds the admin, keystore and cluster secrets) when group or other users can read them, and prints the
`chmod` that fixes it. A Docker volume is often created `0755`, so expect
that warning until you tighten it.

Log cleanup only deletes old `yyyy-MM-dd.log` files, never anything else in `logPath`, and dropping a project or
collection never follows a symbolic link.

## Monitoring

### Metrics

With `metricsPort` set the server answers `GET /metrics` in the Prometheus text format. It is plain HTTP, separate
from the client port and its TLS, and binds `127.0.0.1` by default. Keep it on loopback, or set `metricsToken` and put
a TLS proxy in front before exposing it. At most four scrapes are served at once.

```yaml
scrape_configs:
  - job_name: mpp
    static_configs:
      - targets: ["db-host:9100"]
    authorization:
      credentials: "<metricsToken>"
```

In Docker, set `metricsBindAddress=0.0.0.0` and a `metricsToken`, and publish the port (`-p 9100:9100`).

Every metric starts with `mpp_`. A scrape takes no lock, so it answers while a collection is busy. Totals cover all
user projects, never one collection; the service families carry a `project` label, one series per project running
services on this node.

| Metric | Type | Labels | Meaning |
|---|---|---|---|
| `build_info` | gauge (always 1) | `version`, `protocol_version`, `storage_format_version` | What `SERVER_INFO` reports |
| `uptime_seconds` | gauge | | Seconds since the start |
| `requests_total` | counter | `operation`, `status`, `code` | Requests answered. `code` is the error code, empty on success |
| `request_duration_seconds` | histogram | `operation` | Time to answer a request, without sending it |
| `connections` | gauge | | Open client connections |
| `connections_refused_total` | counter | `reason` (`max_connections`, `unauthenticated_per_address`) | Connections refused (`503-1`, `503-14`) |
| `in_flight_requests` | gauge | | Requests being served |
| `live_streams` | gauge | | [Live entrypoint](protocol.md#live-entrypoints) streams open on this node |
| `unsent_response_bytes`, `unsent_response_limit_bytes` | gauge | | Responses waiting to be sent, and `maxUnsentResponseBytes` |
| `cache_bytes`, `cache_limit_bytes` | gauge | | What the cache holds, and `cacheMaxBytes` (`+Inf` unlimited, `0` off) |
| `heap_used_bytes`, `heap_max_bytes` | gauge | | JVM heap |
| `gc_collections_total`, `gc_seconds_total` | counter | `gc` | Garbage collections and their time, per collector |
| `background_queued` | gauge | `queue` (`index`, `maintenance`, `history`) | Background work waiting |
| `trigger_runs_total` | counter | `outcome` (`fired`, `failed`, `dropped`, `retried`, `dead_lettered`) | Trigger runs |
| `trigger_runs_queued`, `schedule_runs_queued` | gauge | | Trigger and schedule runs waiting |
| `schedule_runs_total` | counter | `outcome` (`fired`, `failed`, `skipped`, `dropped`) | Scheduled runs |
| `scripts_running`, `scripts_refused_total` | gauge, counter | | Scripts running, and scripts refused for lack of a slot |
| `script_debug_sessions`, `script_debug_paused_runs` | gauge | | Debug sessions attached through this node, and runs a debugger keeps paused here |
| `script_debug_pauses_total` | counter | `reason` | Times a debugger paused a run here: `breakpoint`, `step`, `pause`, `debugger`, `exception` |
| `in_doubt_transactions` | gauge | | Distributed transactions prepared here and not resolved yet |
| `fsync_total`, `fsync_failures_total` | counter | | Forces to disk, and the ones that failed |
| `fsync_duration_seconds` | histogram | | Time of one force |
| `projects`, `collections`, `documents`, `document_bytes` | gauge | | Totals across all user projects |
| `service_instances`, `service_reserved_memory_bytes` | gauge | `project` | Service instances running on this node, and the memory they reserve against the project's `serviceMemoryBytes` quota |
| `service_instructions_total`, `service_throttled_turns_total` | counter | `project` | SimpleJS instructions a project's services ran on this node, and turns that waited for its `serviceInstructionsPerSecond` quota |
| `quota_refused_total` | counter | `quota` | Requests refused, and service turns throttled, by a [project quota](#project-quotas), by quota name |

The histogram buckets go from 0.5 ms to 10 s.

### Health checks

- The image runs the jar's `--health` client every 30 seconds after a 60-second start period, so `docker ps` shows
  `healthy` once the server is `READY`.
- Anywhere else, run `java -jar mpp.jar --health --host <host> --port <port>` (add `--tls`, and `--insecure` for a
  self-signed certificate). It needs no password and exits `0` only when the server is `READY`.
- A load balancer can send [`SERVER_INFO`](protocol.md#server_info) without logging in. `SYNCING` is a cluster node
  still catching up on admin metadata, which it can't finish without a majority of the cluster,
  and `SHUTTING_DOWN` answers everything with `503-13`. Only route to `READY`.

### Suggested alerts

Starting points in PromQL. Tune the windows to your traffic.

| Condition | Means | First action |
|---|---|---|
| `up{job="mpp"} == 0` | The endpoint doesn't answer | Check the process and the [startup log](#logs) |
| `increase(mpp_fsync_failures_total[5m]) > 0` | The disk refused to persist a write | [A failed fsync](#a-failed-fsync) |
| `histogram_quantile(0.99, sum by (le) (rate(mpp_fsync_duration_seconds_bucket[5m]))) > 0.05` | Forces take over 50 ms, and every write waits for them | Check the disk's latency and what else writes to it |
| `mpp_in_doubt_transactions > 0` for 10 minutes | A distributed transaction lost its coordinator | [In-doubt distributed transactions](#in-doubt-distributed-transactions) |
| `increase(mpp_trigger_runs_total{outcome="dead_lettered"}[1h]) > 0` | A trigger kept failing and was set aside | [Dead-lettered trigger runs](#dead-lettered-trigger-runs) |
| `increase(mpp_trigger_runs_total{outcome="dropped"}[1h]) > 0`, or the same for `mpp_schedule_runs_total` | A full queue dropped a run | Raise the queue size or slow down what fires it |
| `deriv(mpp_background_queued{queue="index"}[15m]) > 0` for 15 minutes | Index updates fall behind the writes | Writes will start answering `503-16`, check CPU and disk |
| `mpp_heap_used_bytes / mpp_heap_max_bytes > 0.9` for 15 minutes | The heap is nearly full | [Sizing](#sizing) |
| `mpp_unsent_response_bytes / mpp_unsent_response_limit_bytes > 0.8` | Clients read slower than they ask | Reads will start answering `503-17`, find the slow client |
| `rate(mpp_connections_refused_total[5m]) > 0` | Connections hit a cap | Raise it, or find the client that leaks connections |
| `sum by (code) (rate(mpp_requests_total{code=~"5.."}[5m])) > 0` | Server-side errors | Look the code up in the [error table](protocol.md#error-codes) |
| `rate(mpp_scripts_refused_total[5m]) > 0` | Every script slot was busy | Raise `maxConcurrentScripts` or find the slow script in `script_runs` |
| `rate(mpp_quota_refused_total[15m]) > 0` | A project hit one of its quotas | Find the project in `GET_PROJECT_STATS` `quotas`, then [raise its quota](protocol.md#set_project_quotas) or ask its owner why |
| `rate(mpp_service_throttled_turns_total[5m]) > 0` | A project's services run past their CPU share and are slowed | Raise its `serviceInstructionsPerSecond` quota or find the busy service |
| `mpp_live_streams` near `maxLiveStreams` | New live streams will answer `503` | Raise `maxLiveStreams` and `httpMaxConnections`, or [close streams](protocol.md#close_live_streams) of a runaway entrypoint |

## Logs

Every entry goes to `logPath` and to standard output, so `docker logs` shows it too. There is one file per day,
`yyyy-MM-dd.log`, rolled over to `yyyy-MM-dd.1.log` once it reaches `maxLogFileBytes`. Files older than `maxLogFiles` days
are deleted.

A line looks like `14:02:11.348519-INFO-org.ccg.mpp.ServerMain - MPP 0.1.0 starting`. An exception adds ` -> `
with its class and message, then one stack frame per line, then each cause the same way after `Caused by: `. A message
is always one line, so `grep` finds whole entries.

The lines below need someone to act. Search for the text before the first `...`.

### The server refused to start

Every refusal is one `FATAL` line and exit status `1`. Nothing on disk changes, so fix the cause and start again.

| Line starts with | Cause and action |
|---|---|
| `Configuration validation failed, the server will not start:` | Every invalid key follows, separated by a literal `\n`. Fix `mpp.cfg` ([Configuration](#configuration)). This includes `httpPort (...) must be different from port`, `metricsPort` or `clusterPort` |
| `Insecure configuration, the server will not start:` | A weak or missing `defaultAdminPassword` ([Bootstrap](#bootstrap)), or script fetch outside the jar. The line says which |
| `The server will not start: .../format.json says this directory holds storage format` | The data directory belongs to another release. The line says which one to run ([compatibility.md](compatibility.md#the-format-stamp)) |
| `The server will not start: could not bind the HTTP entrypoint listener to port` | `httpPort` is taken, or can't be bound on `httpBindAddress`. Pick a free port, or `httpPort=0` to turn the listener off |
| `The server will not start: the resource key ... does not exist. Every node of a cluster` | A cluster node never generates the key. Copy `resourceKeyPath` from a running node and start again ([clustering.md](clustering.md#project-resources)) |
| `The server will not start: the resource key ... does not exist (resourceKeyPath), and the projects hold secrets` | The key file is gone (a container recreated without `/app/certs`, a lost volume) and a new key couldn't read the stored secrets, so the server doesn't make one. Restore the file from the backup and start again. To give those secrets up, write a new key there yourself (32 random bytes in Base64 on one line), start, and save or delete each secret again |
| `The server will not start: the resource key ... cannot be read` | The file is unreadable or doesn't hold 32 bytes in Base64, and some project holds a secret. Restore the file from the backup |
| `The server will not start:` followed by anything else | The server can't prepare `dataPath` or `logPath`, for example a missing permission. The line names the path |
| `I/O error while starting server on port` | The client port is taken, or can't be bound on `bindAddress` |
| `Failed to start the cluster server` | The cluster port couldn't open. The exception that follows says why |

### Startup warnings that need action

| Line starts with | Action |
|---|---|
| `The following configs are missing and will be using defaults:` | Nothing, those keys take the defaults in the [table](#configuration) |
| `mpp.cfg has keys the server doesn't know, and ignores them:` | Correct the spelling of the keys it names, or delete them. Until then the setting you meant has its default |
| `SECURITY WARNING:` / `DURABILITY WARNING:` | See [Security hardening](#security-hardening) |
| `These collections stopped with field-index work outstanding` | `REINDEX` each collection it names ([A stale or suspect index](#a-stale-or-suspect-index)) |
| `These field indexes were left half-built or half-dropped` | `REINDEX` or `DROP_INDEX` each field it names. Until then queries on it scan |
| `The unique index ... holds duplicates` | Two documents have the same value, after a cluster changed owner or a repair. Change or delete one of the two it names. New duplicates are still refused. The line can also come from a `REINDEX` |
| `The configured memory budgets total ... but JVM -Xmx is only` | Lower the budgets or raise the heap ([Sizing](#sizing)) |
| `cacheMaxBytes=... is more than 60% of the JVM heap` | The cache was capped. Raise the heap, lower `cacheMaxBytes`, or use `auto` |
| `JVM -Xmx (...) is more than 2x the configured cacheMaxBytes` | Raise `cacheMaxBytes` towards half the heap, or use `auto` |
| `The primary-key index of ... needs at least` | That collection's keys don't fit in `cacheMaxBytes`, so keyed access reads from disk. Raise `cacheMaxBytes` |
| `These names share one on-disk path and collide on a case-insensitive filesystem` | Two names differ only in case on a filesystem that ignores case. Move the data to a case-sensitive one |
| `Project '...' is stored in the directory this node keeps its cluster state in` | Copy that project's data elsewhere before enabling clustering |
| `the resource key ... cannot be read (...). No project holds a secret yet` | The server started, but saving a secret answers `500-48` until `resourceKeyPath` holds 32 bytes in Base64. Restore or delete the file and restart |
| `Created the resource key ...` | Nothing: no project held a secret, so nothing was sealed with an earlier key. Back the file up with the data |
| `RESOURCE KEY WARNING: ... secret(s) were sealed with another resource key than the loaded` | `resourceKeyPath` holds a different key from the one those secrets were sealed with (the line names each, with its key id), so a script reading one fails. Restore the key file they were sealed with and restart, or save each of them again |

### Errors while running

| Line starts with | Action |
|---|---|
| `Failed to seed the write clock from disk` and the other `Could not seed the write clock` lines | Versions may go backwards after this restart, which matters in a cluster. Fix the file the exception names and restart |
| `Failed to recover in-doubt transactions at startup` | [In-doubt distributed transactions](#in-doubt-distributed-transactions) |
| `Failed to load the schedule definitions` | Some schedules didn't load. The exception names the file |
| `Could not checkpoint ... in the background` and `Still cannot checkpoint` | Usually a full disk. The server keeps going and retries, so free some space ([Disk full](#disk-full)) |
| `Trigger queue full; dropped` / `Schedule queue full; dropped` | A run was dropped, see the alerts above |
| `Live entrypoint '...' in project '...' could not open its stream` / `... closed a stream: the '...' result is ... bytes, over liveMaxEventBytes` | A live entrypoint's query is invalid, unreadable for its definer, or returns too much: its callers get `500` or reconnect in a loop. Fix the query (a `LIMIT`, a narrower `FILTER`) or raise `liveMaxEventBytes` |
| `The shutdown budget ran out with ... write-ahead log(s) not checkpointed` | Nothing is lost, the next start replays them. Raise `shutdownTimeoutMs` if it happens every time |
| `... request(s) still running at the end of the shutdown budget` / `Shutdown step '...' failed` | Check the next start for the index warnings above |
| `The secret '...' of project '...' cannot be unsealed` | A script read a secret sealed under another key (the line names both) or whose file was changed. Restore the key file it was sealed with, or save the secret again |
| `Rejected cluster connection: the peer seals secrets with resource key` | Two nodes hold different resource keys and won't connect. Copy one key file to every node and restart the others ([clustering.md](clustering.md#project-resources)) |
| `SERVICE name=... project=... runId=... outcome=ERROR error=` | A service instance failed. The line has its error, and the project's `script_runs` has a `SERVICE` row with it. The next call starts a new instance, so act when it repeats |
| `Service '...' did not stop within the shutdown budget and was cancelled` | A service's `stop()` or its last calls outlived `shutdownTimeoutMs`, so its loop was cancelled before the background queue drained: whatever `stop()` had not written yet is not written. Raise `shutdownTimeoutMs` if it repeats. Its sockets close with the process |

After a crash, `Repaired the field indexes of project|coll for N document(s) in X ms` is the healthy line: the start
finished the index work the crash interrupted.

## Backups

A dump is the backup. [`--dump`](../README.md#client-shell-exec-dumprestore-uploaddownload-mcp) reads each project from one snapshot
while writes go on, and writes plain requests that `--restore` replays. The README describes the flags and the format.

A dump holds projects only. Users and [shared modules](simplejs.md#shared-modules) belong to the server, so keep the
script that recreates them next to the dumps, and run it before `--restore`: a restored procedure that imports a
shared module the server doesn't have is refused with `400-18`.

The resource key (`resourceKeyPath`) is not in a dump or in the data directory either. A dump doesn't need it, since it
carries no secret values, but a copy of the data directory does: back the key up once, when the server creates it, and
keep it apart from the data's backups.

### A scheduled dump

Run it as the admin so every project is included, and keep the password in `MPP_PASSWORD`, not on the command line:

```sh
#!/bin/sh
set -eu
out=/backups/mpp-$(date +%F).jsonl.gz
java -jar /opt/mpp/mpp.jar --dump --compress --host db.internal --tls > "$out.partial"
mv "$out.partial" "$out"
find /backups -name 'mpp-*.jsonl.gz' -mtime +14 -delete
```

The client exits with `1` when the dump stops and `3` when it can't connect or log in, so `set -e` leaves only the
`.partial` file and the job fails visibly. A dump also fails, instead of mixing two points in time, when its snapshot
passes `snapshotMaxBytes` (`409-17`), when too many snapshots are open (`503-22`) or when a collection it reads is
dropped. Run it again.

### What a dump does not carry

Users, grants and project owners never leave the server: password hashes aren't exported, and
[`CREATE_USER`](protocol.md#create_user-admin-only) only takes a plaintext password. Keep a script that recreates them
with `CREATE_USER`, [`CHANGE_PERMISSIONS`](protocol.md#change_permissions-admin-only) and
[`SET_PROJECT_OWNERS`](protocol.md#set_project_owners-admin-only), and run it after a restore.
[`LIST_USERS`](protocol.md#list_users-admin-only) shows what it needs to cover. Restored procedures, triggers,
schedules and entrypoints belong to the user who ran the restore, and run with that user's permissions.

Script run history, pending trigger runs and in-doubt transactions aren't dumped either.

A project's quota overrides are dumped, on its `CREATE_PROJECT` line; the quotas that follow the server default are
not, so a restore takes the new server's defaults for them. Restoring an override above the default as a user who isn't
an admin fails with `403-8`: restore as the admin.

[Configs and services](simplejs.md#project-resources) are dumped with their project, after its procedures and
triggers and before its schedules (a service may import a procedure, and an import is checked when it is saved), but no
secret value ever leaves the server: a secret can't be read over the wire. The dump prints the name of each secret on
standard error; set each one again with [`SAVE_RESOURCE`](protocol.md#save_resource) after the restore, from wherever
you keep the originals. Until then a script reading one throws `resources: no resource`. A restored service belongs to
the user who ran the restore, like the other definitions.

Project files are dumped with their project (not with `--collections`, and not with `--no-files`), read one file at
a time after the documents, so unlike the documents they are not one point in time across the project. To back them up
as one cut instead, copy the files directory (`filesPath`, `/app/files` in Docker) while the server is stopped, or
snapshot the volume; a copy taken while files change is still loadable, because the server rebuilds each project's file
index from what it finds at startup (see [files.md](files.md#recovery)).

### A restore drill

A backup is only as good as its last restore. Restore into a scratch server on another port and directory, then compare:

```sh
mkdir -p /tmp/drill && cd /tmp/drill
printf 'port=9899\nhttpPort=0\ndefaultAdminPassword=%s\n' "$DRILL_PASSWORD" > mpp.cfg
java -XX:+UseG1GC -jar /opt/mpp/mpp.jar &
until java -jar /opt/mpp/mpp.jar --health --port 9899 > /dev/null 2>&1; do sleep 1; done
MPP_PASSWORD="$DRILL_PASSWORD" java -jar /opt/mpp/mpp.jar --restore --port 9899 < /backups/mpp-2026-11-12.jsonl.gz
MPP_PASSWORD="$DRILL_PASSWORD" java -jar /opt/mpp/mpp.jar --exec '{"type":"GET_PROJECT_STATS"}' --port 9899
```

Compare each collection's `documentCount` with production at the time of the dump, then stop the scratch server and
delete `/tmp/drill`. A restore merges into what the server already has. To replace a collection, drop it first.

### Copying the data directory

A copy of `dataPath` is only a valid backup when the server is stopped, and only as a whole: the `.wal` files,
`format.json` and everything under `admin/` belong to it. Copying a running server's directory isn't supported. Restore
such a copy only into the same release, with the resource key it was running with, or its secrets can't be read.

## Shutdown and restart

`SIGTERM` (what `docker stop` sends) or Ctrl+C starts a graceful shutdown. The log shows
`Shutting down; up to 15000ms to finish outstanding work` and, at the end, `Shutdown complete`.

In that time the server stops accepting connections, rolls back open transactions, closes the live entrypoint streams
(their browsers reconnect to another node; a live request that arrives or finishes its procedure after that answers
`503` or is closed at once), lets the HTTP entrypoint requests in flight finish (closing idle HTTP connections), finishes the queued trigger work and the schedules, stops the
[services](simplejs.md#a-services-lifecycle) (each runs its `stop()`), finishes the index work, releases snapshots and
checkpoints the write-ahead logs. Whatever is still pending when `shutdownTimeoutMs` runs out is dropped with a warning.
If that was index work, run `REINDEX` on the collections it names. Keep `shutdownTimeoutMs` below your supervisor's kill
grace period (Docker's is 10 s, so lower the budget or raise `--stop-timeout`).

A `SIGKILL` skips all of that and is still safe: the next start replays the logs ([Durability](#durability)), it just
takes longer.

## Durability

With `syncWrites=true` a write is answered only once its record in the collection's write-ahead log
(`{collection}.wal`) is forced to disk. The page files are written after that and forced later, at a checkpoint. After a
crash or a power loss the start replays the log, so an acknowledged write is redone and an unacknowledged one leaves
nothing behind. A checkpoint runs in the background when the log passes `walCheckpointBytes`, when it has been idle for
`walIdleCheckpointMs`, and at shutdown.

Concurrent `SAVE`s and `DELETE`s on the same collection share one force, a `SAVE` with `set` or `unset` by `_id`
included, so the disk's force latency is what limits the
write rate of a single collection. Different collections write in parallel. As a reference, one force took about
0.25 ms on a Docker volume on Linux and about 4 ms on an Apple SSD under macOS, and the benchmark did 4-5k synced
inserts or updates and 7-8k deletes per second with 8 clients. A dirty read can see a write before its force.

Writes of one `_id` still take one force each, in order, because each update has to read the value the previous one
left: on the Apple SSD above, 8 clients incrementing different documents did about 800 increments per second, as many as
plain saves, but 8 clients incrementing the same document did about 240. A hot counter goes faster split over several
documents that a read adds up. A `SAVE` or `DELETE` with a `condition` doesn't share its force: each request takes its
own, however many documents it changes, so change many documents with one `condition` rather than one request each.

With `syncWrites=false` writes are answered once the OS has them, which is faster, but a power loss can lose the most
recent ones. The logs and the generated keystore are never forced.

All of this relies on a disk that really persists forced data. Some network filesystems and disks with a volatile
write cache don't.

## Upgrades

The rules are in [compatibility.md](compatibility.md): compare the new release's `storageFormatVersion` with what
[`SERVER_INFO`](protocol.md#server_info) reports. If it's the same, stop the server, replace the jar or image and start
it on the same directory. If it's different, [dump](#backups), start the new release on an empty directory, recreate the
users and restore, then set the secrets again.

## Recovery runbook

### After a crash or `kill -9`

Nothing to do. The start replays the write-ahead logs, rebuilds its page bookkeeping and finishes the interrupted index
work. Expect `Repaired the field indexes of ...` lines and a slower start than usual.

### A file change answered `500-42`

The change was committed to the project's file manifest but a later step (a rename or a delete on the files volume)
failed, usually because the volume is full or read-only. Free the space or fix the volume; the next access to the
project's files finishes the change, and so does a restart. Look for `Finished writing`, `Finished moving` or
`Finished deleting` lines in the log. A project's files that answer `500-43` with `The file manifest ... is damaged`
need the manifest at `filesPath/.mpp/<project>/manifest.log` moved aside: the next start rebuilds it from the files
it finds, as new versions.

### After a power loss

With `syncWrites=true`, the same as a crash. With `syncWrites=false`, writes acknowledged shortly before may be gone,
and nothing tells you which.

### Disk full

Writes fail, reads keep working and the server stays up. Once you free space everything resumes without a restart.
While full:

- A write answered `500-34` was logged but not applied yet. It will take effect, so check with
  [`FIND_BY_ID`](protocol.md#find_by_id) before resending it.
- A `COMMIT_TRANSACTION` answered `500-33` did commit. Its connection keeps finishing it and its collections answer
  `503-18` until then.
- A read answered `503-19` hit a collection with such a write still pending. Retry once space is back.
- Any other error means the write didn't happen.

Free space under `dataPath` (and `logPath` if it's the same disk), then watch the `Could not checkpoint` lines stop.

### A failed fsync

`mpp_fsync_failures_total` goes up and the write that needed the force fails. The server never trusts a file whose
force failed and rebuilds it from the write-ahead log at the next checkpoint. Find out why the disk refused (full,
failing, a network filesystem that lost its server) before relying on the node again.

### A stale or suspect index

When the startup log names collections with index work outstanding, or a query through an index misses documents a
scan finds, rebuild the indexes from the documents:

```json
{"type":"REINDEX","project":"shop","collection":"orders"}
```

`fields` limits it to some fields. Every index on a named field is rebuilt, its text index included
([`REINDEX`](protocol.md#reindex)).

### A damaged primary-key index

When every request to one collection fails with an error about its `pk.idx`, or a document that's on disk isn't found
by id, rebuild it from the page files:

```json
{"type":"REINDEX","project":"shop","collection":"orders","primaryKey":true}
```

If it answers `409-15`, restart the server and run it again.

### Dead-lettered trigger runs

A trigger that fails `triggerMaxAttempts` times is set aside with its last error.
[`LIST_TRIGGER_RUNS`](protocol.md#list_trigger_runs-admin-only) lists them. Fix the cause, then replay or discard each
one with [`RESOLVE_TRIGGER_RUN`](protocol.md#resolve_trigger_run-admin-only). They are deleted after
`triggerDeadLetteredRunRetentionMs`, or past `maxDeadLetteredRunsPerProject` per project. A `500-64` or `500-65` means a
node could not read or delete its recorded runs: the log of the node that answered names the node and the cause.

### In-doubt distributed transactions

When a cluster transaction's coordinator dies, the other nodes resolve it if any of them knows the outcome. When none
does, `mpp_in_doubt_transactions` stays above zero and the transaction keeps its locks. Bring the coordinator back
if you can. Otherwise find it with [`LIST_TRANSACTIONS`](protocol.md#list_transactions-admin-only), decide the outcome
from its per-node status and force it with [`RESOLVE_TRANSACTION`](protocol.md#resolve_transaction-admin-only)
([clustering.md](clustering.md#transactions)). A `500-24` from `LIST_TRANSACTIONS` means a node could not read its
transactions: the log of the node that answered names the node and the cause.

A node that restarted with an undecided transaction keeps it in doubt while one of its participants is down, because that
participant may know of a forced commit. It holds no locks, and it resolves when the participant is back. If that node
is gone for good, force the outcome.

### A refused start

See [The server refused to start](#the-server-refused-to-start).

### A lost admin password

There is no reset. The server only reads `defaultAdminPassword` while no admin exists. Another admin can set a new one
with [`SET_PASSWORD`](protocol.md#set_password), which is why the [checklist](#deployment-checklist) asks for a second
admin. Without one, dump the data as any user who can read it, start a new server on an empty directory with a new
`defaultAdminPassword` and restore.

## Running a cluster

A cluster node runs like a single server, plus what [clustering.md](clustering.md#operations-runbook) describes:

- every node runs the same release, with the same `clusterSecret`, one shared keystore for cluster TLS and the same
  resource key file (`resourceKeyPath`), copied before the node's first start;
- `clusterExpectedSize` is the steady node count;
- `--dump` against a node reads what that node has applied;
- move a node's traffic away before removing it, since its peers wait `suspectTimeoutMs` before taking over its
  collections.
