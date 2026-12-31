# MPP Python client

The Python client for [MPP](https://github.com/christiancg/mpp). It keeps a pool of authenticated connections
and gives you a fluent query builder, transactions, live queries, project files and the server's custom value types,
both synchronous and with asyncio. It needs Python 3.11 or newer and has no runtime dependencies.

## Installation

The client is not on PyPI yet. Install it from a clone of the repository, in your application's virtual environment:

```bash
pip install /path/to/mpp/clients/python
```

The package ships its type information, so mypy and pyright can check your code against it.

## Quick start

```python
import os

from mpp import ClientSettings, Credentials, MppClient, Order, ServerAddress, field

settings = ClientSettings(
    hosts=(ServerAddress("localhost", 8989),),
    credentials=Credentials("admin", os.environ["MPP_PASSWORD"]),
)

with MppClient.connect(settings) as client:
    shop = client.project("shop")
    shop.create()
    orders = shop.collection("orders")
    orders.create()

    orders.save({"_id": "o-1", "status": "active", "total": 120})
    order = orders.find_by_id("o-1")

    page = (
        orders.query()
        .filter(field("status").eq("active") & (field("total") > 100))
        .sort("total", Order.DESC)
        .limit(10)
        .to_list()
    )
```

A collection has to exist before you write to it. Besides `save` and `find_by_id`, a collection has `insert`,
`bulk_save`, `bulk_insert`, `delete`, `update_where`, `update`, `update_by_id` and `delete_where`. Share one client across
your application. The pool size is how many requests run at once.

## Updating single fields

`update_where` merges plain fields into every match. `update` and `update_by_id` take an `Update`, whose values the
server can compute from the document itself, so a counter never loses a concurrent change:

```python
from mpp import MidOps, Update

orders.update_by_id("o-1", Update().increment("meta.views", 1))
sold = orders.update(
    field("_id").eq("o-1") & (field("stock") > 0),
    Update()
    .set("stock", MidOps.subtract("stock", 1))
    .copy("oldTotal", "total")
    .set("status", "sold")
    .unset("reservedBy"),
)
```

`update` returns how many documents it changed. `update_by_id` raises `NotFoundError` when the document does not exist.
A change that does not fit a document, such as adding to a text field, is refused with `400-60` and changes nothing.

Do not blindly resend an increment whose outcome is unknown, for example after a `ConnectionLostError`: it can apply
twice. Put the expected old value in the filter of `update` to make it safe to repeat.

## Sync or asyncio

Every class has an async twin with the same methods: `AsyncMppClient`, `AsyncCollection`, `AsyncQuery` and so on.

```python
from mpp import AsyncMppClient

async with await AsyncMppClient.connect(settings) as client:
    orders = client.project("shop").collection("orders")
    await orders.save({"_id": "o-2", "status": "new", "total": 30})
    count = await orders.query().filter(field("status").eq("new")).count()
```

The sync client runs the async one on a background thread and is safe to use from many threads. Inside a coroutine,
use the async client.

## Settings

The ones you usually set are `hosts` (tried in turn), `credentials`, `tls` and `pool_size` (8 by default). Durations
are in seconds. Timeouts, the retry policy and the rest are in the API reference.

## Typed collections

Pass a dataclass to `collection` and documents map to it both ways. A field named `id` maps to `_id`.

```python
from dataclasses import dataclass
from datetime import datetime

from mpp import GeoPoint


@dataclass
class Store:
    name: str
    location: GeoPoint
    opened_at: datetime
    id: str | None = None


stores = shop.collection("stores", Store)
stores.save(Store("Centro", GeoPoint(-34.6, -58.38), datetime(2024, 1, 1, 9, 0)))
open_ones: list[Store] = stores.query().filter(field("opened_at") < datetime(2025, 1, 1)).to_list()
```

For any other type, such as a pydantic model, pass `codec=` an object with `encode(value) -> dict` and
`decode(document) -> value`.

## Custom value types

The server has four value types of its own. The client maps them to Python values both ways.

| Server value                  | Python value                        | Example                                                                                |
| ----------------------------- | ----------------------------------- | -------------------------------------------------------------------------------------- |
| `#datetime(2024-01-01T10:00)` | naive `datetime` or `LocalDateTime` | `field("placedAt") >= datetime(2024, 1, 1)`                                            |
| `#time(09:30)`                | `time` or `LocalTime`               | `field("opensAt") < time(12, 0)`                                                       |
| `#geo(lat,lng)`               | `GeoPoint`                          | `distance("location", GeoPoint(40.71, -74), GeoDistanceComparator.SMALLER_THAN, 1000)` |
| `#vector(v0,v1,...)`          | `Vector`                            | `nearest("embedding", Vector.of(0.12, 0.44, 0.91), 10)`                                |

The server's date-time has no zone, so an aware `datetime` is refused unless you set `temporal_zone`. The server
stores numbers as doubles, so keep integers past 2^53 in strings. `nearest` is approximate. Add `.exact()` to get the
true top `k`.

## Queries

`collection.query()` starts a pipeline. Queries are immutable, so every step returns a new one.

| Step                           | Method                                                                                                                                                 |
| ------------------------------ | ------------------------------------------------------------------------------------------------------------------------------------------------------ |
| `FILTER`                       | `filter(...)` with `field(...).eq/ne/gt/gte/lt/lte/in_/not_in/contains/regex/text`, `and_/or_/nor/xor/nand`, `distance`, `within`, `nearest`, `script` |
| `MAP`                          | `map(MapOps.set(field, MidOps...), MapOps.remove(field))`, each optionally `.when(filter)`                                                             |
| `GROUP_BY`, `DISTINCT`, `JOIN` | `group_by(field)`, `distinct()`, `distinct(field)`, `join(collection, local_field, remote_field, result_field)`                                        |
| `SORT`, `SKIP`, `LIMIT`        | `sort(field, Order.ASC \| Order.DESC)`, `skip(n)`, `limit(n)`                                                                                          |
| `REDUCE`                       | `reduce(script)`, `reduce(script, initial_value, result_field)`                                                                                        |
| `COUNT`                        | `count()`                                                                                                                                              |

Run it with `to_list()`, `to_documents()`, `first()`, `count()` or `analyze()`.

`raw(*steps)` appends steps written as wire documents, for a step the builder does not cover yet:

```python
orders.query().filter(field("status").eq("active")).raw({"type": "SORT", "field": "createdAt", "ascending": False})
```

A raw step is sent exactly as written and checked only by the server.

`<`, `<=`, `>` and `>=` on a `field(...)` are shortcuts for `lt`, `lte`, `gt` and `gte`, and filters combine with `&`,
`|`, `^` and `~`. Equality is only `eq` and `ne`, since `==` is a plain Python comparison.

### Pattern and word search

`regex(pattern, flags=None)` and `text(query, match=None, prefix=False)` search text fields, and an array field matches
when one of its text elements does:

```python
users.query().filter(field("email").regex(r"^ann\.", "i"))
products.query().filter(field("title").text("red sho", TextMatch.ALL, prefix=True))
```

A `regex` pattern is JavaScript (ECMA-262) syntax with Unicode mode always on, not Python `re` syntax: the server runs
it, whatever the client's language. It is unanchored unless it anchors itself, `flags` is any of `i`, `m` and `s`, and
without `i` the match is case-sensitive. A `text` query matches by words, ignoring case and diacritics, so `cafe` finds
`Café`. `match` is `TextMatch.ALL` (the default), `TextMatch.ANY` or `TextMatch.PHRASE`, and `prefix=True` lets each
query word match any word that starts with it. Both use an index on the field when there is one. A bad pattern, flag or
an empty `text` query fails with the code `400-61`, and a pattern that runs too long on one value with `400-62`. See
[Pattern and word search](../../docs/protocol.md#pattern-and-word-search) for the details.

## Indexes

```python
users.indexes().create("status", "createdAt")
users.indexes().create_compound("tenantId", "role")
users.indexes().create_unique("tenantId", "email")
posts.indexes().create_text("title")
```

`create` builds one index per field. A compound index covers its fields together and answers a filter that tests all of
them for equality. A unique index, on one field or several, makes the server refuse a second document with the same
value, ignoring case: the write fails with `ConflictError` and the code `409-26`. See
[CREATE_INDEX](../../docs/protocol.md#create_index) for the rules.

A text index holds the words of one field, which a `TEXT` filter (`field("title").text("red shoes")`) reads instead of
scanning. The project's stats list it under `textIndexes`, not `indexes`. `reindex` naming its field rebuilds it with any
field index there, and `drop_text` removes it; a `TEXT` filter still answers without one.

## Transactions

```python
with client.transaction() as tx:
    accounts = tx.collection("bank", "accounts")
    accounts.save(debit)
    accounts.save(credit)
```

The block commits when it ends normally and rolls back when it raises. A transaction holds one connection, its writes
lock their collections until the commit, and the server rolls it back after `transactionIdleTimeoutMs` idle.

## Project files

```python
files = client.project("shop").files()
files.write("/public/index.html", "<h1>hi</h1>")
html = files.read_text("/public/index.html")
with open("backup.tar", "rb") as source:
    files.upload("/backups/backup.tar", source)
for entry in files.list("/public", recursive=True):
    print(entry.path, entry.kind, entry.size_bytes)
result = files.upload_directory("./dist", "/public", delete_extra=True)
print(result.uploaded_count, result.deleted_count)
```

Each project has a directory tree of files beside its collections. `write` sends `bytes` as base64 and a `str` as UTF-8;
`upload` writes 4 MiB chunks to a hidden sibling and moves it onto the target, so readers never see a half-written file.
`read` and `download` read 4 MiB windows and start over when the file changes between two of them, raising
`FileChangedError` after three restarts. `list` pages through the directory as you iterate. `upload_directory` makes
every local directory remotely and uploads each file the way `upload` does, one at a time in path order; with
`delete_extra` it then deletes whatever is below the remote directory that the local tree does not have.

A static mount serves a directory over the server's HTTP port, at `/{project}{path_prefix}`:

```python
static_mounts = client.project("shop").static_mounts()
static_mounts.save(StaticMountDefinition("site", "/", "/public", fallback_file="index.html"))
for mount in static_mounts.list():
    print(mount.name, mount.url)
```

## Resources

A project's resources are named values its scripts read with `import resources from "resources"`: a `CONFIG` holds any
JSON value, a `SECRET` a value the server seals and never returns, and a `SERVICE` a long-running module whose exported
functions other scripts call.

```python
resources = client.project("shop").resources()
resources.save(ResourceDefinition("flags", ResourceKind.CONFIG, value={"beta": True}))
resources.save(ResourceDefinition("stripeKey", ResourceKind.SECRET, value=os.environ["STRIPE_KEY"]))
resources.save(
    ResourceDefinition("pg", ResourceKind.SERVICE, source=source, options=ServiceOptions(call_timeout_ms=5000))
)
for resource in resources.list(include_values=True):
    print(resource.name, resource.kind, resource.version)
```

A resource never changes kind. Saving a secret without `value` keeps the sealed one, and a listed secret only says
`has_value`. `include_values` adds each config's value and each service's source and needs script `MANAGE`; a listed
service also shows its `instance` on the node that answered.

## Project quotas

Every project has quotas, such as how many collections it holds, the bytes its documents take or the services it runs
on a node. They follow the server defaults until a project overrides some, at creation or later. An admin or a project
owner can lower a quota; only an admin can raise one above the server default.

```python
from mpp import ProjectQuota

shop = client.project("shop")
shop.create(quotas={ProjectQuota.SERVICES: 4, ProjectQuota.DATA_BYTES: 1 << 30})
limits = shop.set_quotas({ProjectQuota.SERVICES: 8, ProjectQuota.DATA_BYTES: None})
print(limits[ProjectQuota.SERVICES].limit)
```

`None` puts a quota back to the server default. `set_quotas` returns every quota as it now applies, and the project's
`stats()` entry shows each one with its `used` amount.

## Shared modules

An admin saves a SimpleJS module once and shares it with some projects, or with all of them; their scripts import it
as `shared/<name>`:

```python
modules = client.shared_modules()
modules.save(SharedModuleDefinition("postgres", source, projects=["shop", "billing"]))
for module in modules.list("shop"):
    print(module.name, module.version)
```

A definition takes exactly one of `all_projects=True` and a non-empty `projects`. Saving and deleting are admin only;
any user can list the modules shared with the projects they see, and `include_source=True` needs script `MANAGE` on
the listed project.

## Live queries

```python
class Board:
    def __init__(self):
        self.orders = []
        self.stopped_by = None

    def on_update(self, update):
        self.orders = update.results

    def on_ended(self, reason):
        self.stopped_by = reason

    def on_error(self, error):
        self.stopped_by = error


with orders.listen(Board(), orders.query().filter(field("status").eq("pending"))) as subscription:
    ...
```

A handler is a callable or an object with `on_update` and, optionally, `on_ended` and `on_error`. It gets the whole
result right away, then again every time a write changes it, one update at a time. Live queries use their own
connections, not the pool.

## Debugging scripts

```python
stops = queue.Queue()

with client.project("shop").debug(kinds=[DebugRunKind.CALL_PROCEDURE], on_event=stops.put) as session:
    session.set_breakpoints("quote", [Breakpoint(4), Breakpoint(9, condition="order.qty > 10")])
    stopped = stops.get()
    if isinstance(stopped, DebugStoppedEvent):
        top = session.stack_trace(stopped.run_id).frames[0]
        for scope in session.scopes(stopped.run_id, top.id):
            print(scope.name, session.variables(stopped.run_id, scope.variables_reference))
        print(session.evaluate(stopped.run_id, top.id, "order.qty * order.price").value)
        session.control(stopped.run_id, DebugAction.STEP_INTO)
```

`debug` attaches a debug session to a project's procedures on a connection of its own. Every run of the project's
procedures that runs as the client's user (or any run, for a project owner or an admin) pauses at the session's
breakpoints, including the procedures and shared modules it imports. `on_event` receives `DebugStoppedEvent`,
`DebugContinuedEvent`, `DebugOutputEvent`, `DebugEndedEvent` and `DebugReleasedEvent` in order, on the listen thread
for the sync client; `on_ended` receives a `DebugSessionEndedError` when the server ends the session, or a
`ConnectionLostError`. While a run is paused, `stack_trace`, `scopes`, `variables`, `evaluate` and `source` inspect it and `control` resumes or steps
it. `pause()` pauses the next run that reaches a statement. Detaching, or leaving the `with` block, releases the
paused runs and closes the connection.

`set_script_breakpoints(script, breakpoints)` sets breakpoints in an ad-hoc script, named by its full source: a
`run_script` of exactly that text pauses at them, and its frames report the module `main` with the returned
`source_hash`.

## Errors and retries

Every refusal from the server is an `MppError` with the server's error code. There is a subclass per range:
`AuthenticationError` (401), `ForbiddenError` (403), `NotFoundError` (404), `ConflictError` (409), `ListenEndedError`
(`410-1`), `DebugSessionEndedError` (`410-2`), `UnavailableError` (503) and `UnknownOutcomeError` (`500-33`,
`500-34`).

The client retries [retryable](../../docs/protocol.md#error-codes) codes and reads that lost their connection. It
never retries a write that lost its connection (`ConnectionLostError`), an unknown outcome, or anything inside a
transaction.

## TLS

```python
from mpp import TlsSettings

settings = ClientSettings(
    hosts=(ServerAddress("db.example.com", 8989),),
    tls=TlsSettings(ca_file="mpp-ca.pem"),
)
```

`TlsSettings()` uses the system's certificate authorities, and `insecure=True` trusts any certificate, only for
development. To export the server's certificate as PEM:

```bash
keytool -exportcert -rfc -alias <alias> -keystore mpp.p12 -storetype PKCS12 -storepass <password> > mpp-ca.pem
```

## API reference

The API docs are in [`apidocs/`](apidocs) and in the published wheel's docstrings, so `help()` and your editor show
them.

## Building

```bash
python -m venv .venv && . .venv/bin/activate
pip install --group dev -e .
python build_tools/verify.py
mvn package -DskipTests         # at the repository root, the server jar the integration tests use
MPP_JAR=$PWD/../../target/mpp.jar python -m pytest tests/it -m it
```

## Releasing

Push a `python-client-vX.Y.Z` tag. The release workflow tests the client and publishes it to PyPI.
