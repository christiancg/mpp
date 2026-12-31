# MPP — Micro Project Platform

MPP (Micro Project Platform) hosts small projects: each project holds collections of JSON documents, with the indexes,
schemas, scripts, triggers and schedules that go with them, all on a non-relational storage engine written completely
in Java. Its main focus is to be lightweight, small, fast and easy to start.
Raw speed (measured in IOPS) is not paramount.

## History

MPP comes from [lwnrdb](https://github.com/christiancg/lwnrdb), the lightweight non-relational database where all of
this started. lwnrdb was a database first: a storage engine, its indexes and an aggregation pipeline, with scripts,
triggers and schedules added along the way. I built it because I wanted to learn how databases work internally, and
there is no better way to learn that than writing a storage engine.

After working on it for a long time, I understood that a new architecture philosophy could be built from
there. The data was only half of what a small project needs: the schemas, the scripts, the triggers and the schedules
that live beside it are the other half. The storage engine, the hand-rolled JSON, JavaScript and regex engines and the
clustering all come from lwnrdb; what changed is the idea they are built around.

## Motivation

Having learned a lot from lwnrdb, I wanted to create a new type of architecture: one that is easy to spin up, easy to
maintain, and that doesn't need a lot of different roles to configure it. Instead of a database that holds databases,
MPP is an engine that hosts projects, each one a self-contained set of collections together with everything that works
on them, so a single person can start a project, shape its data and add its logic without a separate database
administrator, backend developer and operations team.

MPP is not intended to be the fastest one out there, the most reliable or even the simplest: it could be helpful for
someone in some cases.

## Philosophy

- Simplicity is paramount: plain Java-next (always targeting the latest version and using new features) without any added libraries.
- Fast start-up times: currently less than a second
- Small size: a couple of megabytes
- If there's some feature that you might need some time in the distant future, then you actually don't need it
- There's no need to support everything already supported by other engines

## Design choices

- Saving and updating a document is the same thing if you provide the primary key. In fact there's no specific command to insert or update, just save. A save can also change single fields of the documents that match a condition, for example to increment a counter.
- Querying is always done in an aggregation pipeline. The only exemption is while getting a document by id
- IDs are always strings and must follow the next rules:
  - Between 1 and 64 characters
  - Only alphanumeric characters allowed and the following symbols are allowed: "_" and "-"
- All numbers are treated as a double (just for simplicity)
- Disk space is cheap: there's no compressing of special codification of files to save space
- Project and collection names must follow the next rules:
  - Between 3 and 64 characters
  - Only alphanumeric characters allowed and the following symbols are allowed: "_" and "-"
- Indexes are updated in the background and admin collections also. This is to make MPP a little bit more agile.
- Indexes cover one field or several (compound), and can be unique. An aggregation pipeline can use many indexes (in fact will use all of them if possible)
- Each collection is split in pages, one file per page. Inserts reuse the space freed by deletes before creating a new page.

## Status

MPP does everything it set out to do, but it is still a learning exercise and not something to put production data
in. To try it, follow the [Quickstart](QUICKSTART.md).

Documents are stored as JSON lines in paged files and queried through an
[aggregation pipeline](docs/protocol.md#aggregate) (or [`FIND_BY_ID`](docs/protocol.md#find_by_id)) over a
[line-delimited JSON protocol](docs/protocol.md) on TCP, optionally with
[TLS](docs/operations.md#tls--secure-connections). On top of that it has:

- dates, times, [geo points and vectors](docs/protocol.md#custom-operators-type-specific) as value types
- [explain and analyze](docs/protocol.md#explain-and-analyze), [live queries](docs/protocol.md#listen) and
  [dirty reads](#concurrency--locking)
- [JSON Schema per collection](docs/protocol.md#schema-validation), [transactions](docs/protocol.md#transactions)
  and [users and permissions](docs/protocol.md#users-and-permissions)
- a built-in JavaScript engine for [scripts](docs/protocol.md#run_script),
  [procedures](docs/protocol.md#save_procedure), [triggers](docs/protocol.md#save_trigger),
  [schedules](docs/protocol.md#save_schedule) and [pipeline steps](docs/protocol.md#script-operators-simplejs-in-the-pipeline),
  with [shared modules](docs/simplejs.md#shared-modules) an admin saves once for many projects
  (see [docs/simplejs.md](docs/simplejs.md))
- [project resources](docs/simplejs.md#project-resources) every script of a project reads: configs, secrets sealed
  on disk and masked in logs, and long-running services, such as a Postgres connection pool, that keep their state
  between runs
- [HTTP entrypoints](docs/protocol.md#http-entrypoints) that serve a procedure at an HTTP path, such as
  `GET /shop/orders/{id}`, on their own port, with ingress and egress [middlewares](docs/protocol.md#middlewares)
  for auth filters, logging, caching and the like
- [project files](docs/files.md): each project's own file tree, kept on a directory (and Docker volume) separate from
  the documents, read and written over the wire and replicated to every node of a cluster, and
  [served as a static site](docs/files.md#static-sites) on the HTTP port, with caching, ranges, precompressed files and
  a host name per project
- [clustering](docs/clustering.md) with fully replicated nodes and no master
- [Prometheus metrics](docs/operations.md#metrics), a health check and graceful shutdown

Things it will not do: sharding (every node holds all the data), compression, or competing on raw
IOPS.

## Performance

MPP is built for indexed reads on data that mostly fits in memory, not for write throughput or bulk loading. These
numbers come from the project's own [benchmark](test_utils/bench/README.md), run on an Apple M5 under Docker Desktop on
2026-12-31. Every engine got 2 CPUs and 4 GiB, the same 100,000 documents of about 512 bytes with `category` and `price`
indexed, 8 client processes, and synced writes.

| Operations per second | MPP | PostgreSQL 19 | MySQL 9.7 | MongoDB 9.0 |
|---|---|---|---|---|
| Insert one document | 20,881 | **33,998** | 25,590 | 15,398 |
| Read one document by id | 90,552 | **93,432** | 69,665 | 47,161 |
| Replace one document by id | 14,474 | **30,693** | 22,079 | 15,237 |
| Delete one document by id | 21,566 | **38,213** | 26,663 | 23,409 |
| Equality on an indexed field, `LIMIT 50` | 23,065 | 23,054 | 12,073 | **25,874** |
| Range on an indexed field, sorted, `LIMIT 50` | 21,274 | **26,505** | 12,941 | 23,097 |
| Count of a range on an indexed field | **11,677** | 560 | 378 | 222 |
| Count with an unindexed filter (full scan) | 106 | 98 | **117** | 64 |
| Bulk load, documents per second | 100,400 | 191,400 | 122,400 | **485,800** |

Each column is one run. MPP's count of an indexed range was unusually slow in this one: it gave about 21,000 in the
other runs of the same day.

In short:

- Indexed reads are its strong side. A count over an indexed range is answered from the index alone, and lookups by id
  are on par with PostgreSQL.
- Single-document writes run at about half to 60% of PostgreSQL's rate and behind MySQL's, with a higher p99. Without
  syncing every write, MPP's own rate nearly doubles.
- Bulk loading is the weakest part.
- It uses the least disk (88 MiB, against 548 MiB for PostgreSQL) but more memory (1.4 GiB peak, against 0.9 GiB). Data
  bigger than the cache still works, just slower, so see [sizing](docs/operations.md#sizing).

### Against Express

MPP also serves HTTP by itself, so [this benchmark](test_utils/bench/README.md#against-express) compares its [HTTP
entrypoints](docs/protocol.md#http-entrypoints) with the same three endpoints written in Express 5 on Node 22, in front
of each of the other engines. It ran on the same machine and day, with the same 100,000 documents, 16 HTTP clients and
synced writes. Each side had 8 CPUs in total: MPP alone, or Express and the engine behind it together. Express ran as a
cluster of 4 and of 8 processes, and each cell shows the faster of the two. All the numbers are medians of three
10-second rounds.

| Requests per second | MPP | Express + PostgreSQL 19 | Express + MySQL 9.7 | Express + MongoDB 9.0 |
|---|---|---|---|---|
| Read one document by id | 49,511 | **61,195** | 51,145 | 35,491 |
| List 20 documents by an indexed field | **42,427** | 38,030 | 27,189 | 20,236 |
| List 100 documents by an indexed field | 15,266 | **15,730** | 9,856 | 9,139 |
| Save one document | 19,401 | **23,874** | 12,506 | 9,436 |

- Express with PostgreSQL is ahead on reads by id and saves, MPP is slightly ahead on lists of 20, and lists of 100 are
  about even. MPP beats Express with MySQL or MongoDB on everything except reads by id, where MySQL is slightly ahead.
- MPP needs less CPU for reads by id: 4.3 cores, against 7.7 for Express with PostgreSQL and 7.4 with MySQL.
- With a single client MPP has the fastest reads by id (10,628 against 9,368 with PostgreSQL), and PostgreSQL has the
  fastest saves and lists of 100.
- MPP's slowest saves are a weak point: 1% of them take 28 ms or more. With 8 Express processes that figure was 3 ms with
  PostgreSQL, 13 ms with MySQL and 5 ms with MongoDB, though all three saved fewer documents per second than with 4.
- Express with MongoDB varied a lot between rounds when saving, from 8,895 to 16,065.

Neither comparison has been run with much bigger datasets, more clients, for long periods or on a cluster yet, so take
the tables as a guide and not as a promise.

## Documentation

- [QUICKSTART.md](QUICKSTART.md): from nothing to a running server and a first query.
- [docs/protocol.md](docs/protocol.md): the wire protocol, every operation, permission and error code.
- [docs/operations.md](docs/operations.md): running a server, configuration, sizing, security, metrics, backups and
  recovery.
- [docs/simplejs.md](docs/simplejs.md): the JavaScript engine and everything you can script.
- [docs/recipes.md](docs/recipes.md): building an app: npm packages, sign-up and sign-in, Google sign-in, CORS and
  money, with [examples/auth](examples/auth) as a project to deploy.
- [docs/clustering.md](docs/clustering.md): running several nodes.
- [docs/files.md](docs/files.md): each project's file tree, its directory, durability and replication.
- [docs/compatibility.md](docs/compatibility.md): what a new version may change.
- [docs/mcp.md](docs/mcp.md): connecting an AI assistant (Claude Code, Claude Desktop, other MCP hosts).
- [clients/](clients/README.md): the client libraries.

## Client (shell, exec, dump/restore, upload/download, MCP)

The server jar is also its own client. When the first argument starts with `--`, it connects to a server instead of
starting one:

```bash
java -jar mpp.jar --shell [connection]
java -jar mpp.jar --exec '<json>' [--exec '<json>' ...] [connection]
java -jar mpp.jar --exec [connection] < requests.jsonl
java -jar mpp.jar --dump [--projects a,b | --collections project.coll,...] [--compress] [--no-files] [connection] > backup.jsonl
java -jar mpp.jar --restore [connection] < backup.jsonl
java -jar mpp.jar --health [connection]
java -jar mpp.jar --upload <local directory> --project <name> --to <remote directory> [--delete-extra] [connection]
java -jar mpp.jar --download <remote directory> --project <name> --to <local directory> [--overwrite] [connection]
java -jar mpp.jar --push <mirror directory> --project <name> [--with-shared] [connection]
java -jar mpp.jar --test [paths...] --project <name> [--test-name-pattern <regex>]... [--junit <file>] [connection]
java -jar mpp.jar --mcp [--local-root <directory>] [connection]
```

The connection options are `--host` (default `127.0.0.1`), `--port` (default `8989`), `--user` (default `admin`),
`--password` (or the `MPP_PASSWORD` environment variable), `--tls`, `--insecure` (TLS without checking the
certificate, only for the dev self-signed one) and `--max-reply-bytes` (the largest reply it accepts).

- `--shell` reads one JSON request per line and pretty-prints the reply.
- `--exec` sends each request and prints each reply as is, stopping at the first one that is not `OK`.
- `--dump` writes a dump to standard output, gzipped with `--compress`.
- `--restore` reads a dump, plain or gzipped, from standard input.
- `--health` asks [`SERVER_INFO`](docs/protocol.md#server_info) without a password and exits `0` when the server is
  `READY`.
- `--upload` copies a local directory into a project's [files](docs/files.md), directories first and then every file one
  at a time, each written to a hidden sibling and moved into place so a reader never sees half of it. A name the path
  grammar refuses stops it before anything is sent. `--delete-extra` then deletes the remote files and directories under
  `--to` the local directory doesn't have. This is how a [static site](docs/files.md#static-sites) is deployed.
- `--download` copies a project directory into a local one, read window by window and started again if a file changes
  meanwhile. It refuses to replace a local file unless `--overwrite` is given.
- `--push` deploys a directory laid out like a [VS Code extension mirror](clients/vscode/README.md) (`procedures/`,
  `collections/`, `files/`, `data/` and the rest) into `--project`, creating the project and its collections when
  missing. It writes over what is there and never deletes; `tests/` and `.mpp/` are never sent. A procedure keeps its
  stored description and `enabled`. A collection's `indexes.json` (a JSON array of field names, or of
  `{"field", "unique"}` and `{"field", "text"}`
  objects for the unique and text ones) is sent as
  [`CREATE_INDEX`](docs/protocol.md#create_index), after its schema and before its triggers, and a field missing from
  the file is never dropped: `--push` never drops an index. Definitions are checked (a `name` or `_id` that disagrees
  with the file name, an unknown field, an `indexes.json` that isn't an array of indexes) before anything is sent,
  and the first write the server refuses stops it with the file's path.
  `--with-shared` also saves `shared/*.js` as [shared modules](docs/protocol.md#shared-modules) (admin only), adding
  `--project` to each module's list.
- `--test` runs every `*.test.js` under the given paths (default `tests`; a file is taken as is), one
  [`RUN_SCRIPT`](docs/protocol.md#run_script) each in `--project`, prints each test as `PASS`, `FAIL` (with the
  assertion diff and that test's logs), `SKIP` or `TODO`, and exits `1` when a test failed or was cancelled, a file
  could not run or no test file was found. `--test-name-pattern` (repeatable) runs only the tests whose full name
  (`suite > test`) matches, `--junit` writes a JUnit XML report, and with `GITHUB_ACTIONS=true` each failure is also
  printed as a GitHub `::error` annotation.
- `--mcp` runs a [Model Context Protocol](docs/mcp.md) server on standard input and output, so an AI assistant such as
  Claude Code or Claude Desktop can create and run projects as `--user`, with the server checking that user's grants on
  every call. `--local-root` is the only local directory its upload and download tools may touch (default: the working
  directory). See [docs/mcp.md](docs/mcp.md) for connecting each assistant:

  ```bash
  claude mcp add --transport stdio mpp --env MPP_PASSWORD="$MPP_PASSWORD" -- java -jar /path/to/mpp.jar --mcp --host db.example.com --user assistant
  ```

Exit codes are `0` for success, `1` when a request or a test failed, `2` for a usage error and `3` when the server
can't be reached or refused the login.

A dump is just a list of ordinary requests (`CREATE_PROJECT`, `CREATE_COLLECTION`, `BULK_SAVE`, `SAVE_SCHEMA`,
`CREATE_INDEX`, procedures, triggers, configs and services, schedules, static mounts, entrypoints, middlewares and the
project's files), so restoring is replaying it. Users and shared modules belong to the server and are not in a dump, so
recreate them before restoring. Secret values never leave the server: the dump names each secret on standard error, to
set again after the restore. Each project's documents are read from one snapshot while writes go on, so they are a
consistent cut; files are read one by one after them, each at a single version (a file that changes while it is read is
read again). A file is written as `MAKE_DIRECTORY` for its directories, then `WRITE_FILE` to a hidden sibling and
`MOVE_FILE` over the file, so restoring into a live server replaces each file in one step. `--no-files` leaves them
out, and a dump of only some collections never carries them. Users, permissions and runtime state are not dumped.

Restore merges into whatever the target already has: documents with the same `_id` and definitions with the same name
are overwritten, and nothing else is deleted. The target's schema and triggers apply to what is restored.
To replace instead of merge, drop the collection or project first. What a dump or restore can do depends on the
permissions of `--user`.

From Docker, override the command (add `-i` to feed a restore):

```bash
docker run --rm mpp java -jar app.jar --dump --compress --host db.internal --password … > backup.jsonl.gz
```

## Client libraries

There are official clients for Java (with Spring Data and Spring Boot), TypeScript, Python and .NET under
[`clients/`](clients/README.md). All of them are tested against the same protocol fixtures. A
[VS Code extension](clients/vscode/README.md) built on the TypeScript client browses a server and edits a project's
procedures, definitions, files and documents from a local mirror directory.

```java
try (MppClient client = MppClient.connect(ClientSettings.builder()
        .host("localhost", 8989).credentials("admin", password).build())) {
    List<Document> active = client.project("shop").collection("orders").query()
            .filter(field("status").eq("active")).sort("total", Order.DESC).limit(10).toList();
}
```

```ts
await using client = await MppClient.connect({ credentials: { username: "admin", password } });
const active = await client.project("shop").collection("orders").query()
    .filter(field("status").eq("active")).sort("total", Order.DESC).limit(10).toArray();
```

## Clustering

Several nodes can run as a cluster where every node holds all the data. Each collection is owned by one node, chosen
by hashing, so there is no master, and a client can connect to any node. Nodes find each other from a seed list and
talk over their own port, authenticated with a shared secret and optionally with mutual TLS.

```
clusterEnabled=true
clusterPort=9990
clusterAdvertisedAddress=10.0.0.11
clusterSeeds=10.0.0.10:9990
clusterSecret=change_this_to_a_shared_secret_of_32_plus_characters
```

With `clusterEnabled=false`, the default, a node is a plain standalone server. The details are in
[docs/clustering.md](docs/clustering.md).

## Query execution

Every query except `FIND_BY_ID` is a pipeline of steps. A `FILTER` uses the field indexes it can, combining several of
them when needed, and reads only the matching documents. Without a usable index it scans the collection one page at a
time instead of loading it whole. `SORT`, `GROUP_BY` and `DISTINCT` can use an index too when they are the first step,
a `JOIN` uses the index of the remote field, and a `COUNT` after indexed filters is answered without reading any
document.

Indexes hold scalar values. Objects and arrays have their own hash indexes, which only help `FILTER` equality and `IN`.

## Concurrency & locking

Every collection and every field index has a read/write lock, and reads take it too. Many readers can run at the same
time, but a writer has the collection to itself. Each file has its own lock below that, so nothing is ever read
half-written.

A read can pass `"dirtyRead": true` to skip the collection lock. It won't wait for a long write, but it may see that
write half done.

A transaction locks each collection the first time it writes to it and keeps the lock until it commits or rolls back.
Other connections can't touch those collections meanwhile, and the transaction sees its own writes. If two transactions
wait on each other, one of them gives up after `transactionLockTimeoutMs`. An idle or disconnected transaction is rolled
back.

## Guarantees

What a single node promises (the cluster's are in [docs/clustering.md](docs/clustering.md)):

- An acknowledged write survives a crash. With `syncWrites` on, the default, it survives a power loss too: every write
  goes first to the collection's write-ahead log, which is synced before the answer, and startup replays it.
- A write or a transaction is either whole or absent after a crash.
- An index and a scan always give the same answer. Indexes are updated in the background, but a read takes the
  pending writes into account, and an index that can't answer makes the query scan instead.
- After triggers are recorded before they run, so a crash doesn't lose them.

What it doesn't promise:

- With `syncWrites=false` a power loss can lose recent writes.
- Vector `nearest` is approximate unless you pass `"exact": true`.
- A schedule missed while the node was down is skipped, not run later.
- A dirty read can see a write half done.

## Q&A

- I want X feature. Can you add it for me?
  - If it is feasible and it makes sense, sure! But it might take some time. Please submit an issue
- Can I use it in production?
  - I wouldn't recommend doing that at least for now, as it is very experimental
- I discovered a bug. What should I do?
  - Please submit an issue with the steps to reproduce it and the expected result.

## Contributing

Pull requests are welcome! For major changes, please open an issue first to discuss what you would like to change.
How to build it and what the build checks are in [CONTRIBUTING.md](CONTRIBUTING.md). Security problems go through
[SECURITY.md](SECURITY.md) instead of a public issue.

## License

MIT. Use it, change it, do whatever you want with it, just keep my name on it. See [LICENSE](LICENSE).
