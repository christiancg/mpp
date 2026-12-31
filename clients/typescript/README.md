# MPP TypeScript client

The JavaScript and TypeScript client for [MPP](https://github.com/christiancg/mpp). It keeps a pool of
authenticated connections and gives you a fluent query builder, transactions, live queries, project files and the
server's custom value types. It needs Node.js 22.12 or newer and has no runtime dependencies.

## Installation

The client is not on npm yet. The npm package called `mpp-client` belongs to an unrelated project, so don't install that
one. Build a package file from a clone of the repository:

```bash
cd clients/typescript
npm ci
npm run build
npm pack
```

Then install that file in your own project by its path:

```bash
npm install /path/to/mpp/clients/typescript/mpp-client-0.0.0-dev.tgz
```

The package is ESM with its type declarations included. CommonJS code can load it with `require`.

## Quick start

```ts
import { and, field, MppClient, Order } from "mpp-client";

const client = await MppClient.connect({
    hosts: [{ host: "localhost", port: 8989 }],
    credentials: { username: "admin", password: process.env.MPP_PASSWORD ?? "" },
});

const shop = client.project("shop");
await shop.create();
const orders = shop.collection("orders");
await orders.create();

await orders.save({ _id: "o-1", status: "active", total: 120 });
const order = await orders.findById("o-1");

const page = await orders
    .query()
    .filter(and(field("status").eq("active"), field("total").gt(100)))
    .sort("total", Order.DESC)
    .limit(10)
    .toArray();

await client.close();
```

A collection has to exist before you write to it. Besides `save` and `findById`, a collection has `insert`, `bulkSave`,
`bulkInsert`, `delete`, `update`, `updateById`, `updateWhere` and `deleteWhere`. The pool size is how many requests run at once.

## Updating single fields

`updateById` changes single fields of one document and `update` does the same for every match of a filter. The server
reads and writes under one lock, so concurrent increments never lose a change:

```ts
await orders.updateById("o-1", Update.increment("meta.views", 1).set("status", "sold").unset("reservedBy"));

const taken = await shop
    .collection("products")
    .update(and(field("_id").eq("p-1"), field("stock").gt(0)), Update.set("stock", MidOps.subtract("stock", 1)));
```

`update` returns how many documents changed. `updateById` throws a `NotFoundError` when the document doesn't exist. An
update that can't be applied, such as an increment of a text field, is refused with `400-60` and writes nothing.
`updateWhere` merges plain top-level fields instead.

Don't resend an increment blindly after a lost connection or an unknown outcome (`503-3`, `503-8`, `500-34`): it may
already have been applied. Read the document first, or put the value you expect in the filter.

## Settings

The ones you usually set are `hosts` (tried in turn), `credentials` (`{ username, password }`), `tls` and `poolSize`
(8 by default). Timeouts, the retry policy and the rest are in the API reference.

## Typed collections

`collection<T>(name)` types what you save as `T` and what you read as `T & { _id: string }`. It is only a compile-time
type.

```ts
interface Order {
    readonly _id?: string;
    readonly status: "active" | "closed";
    readonly total: number;
    readonly placedAt: LocalDateTime;
}

const orders = shop.collection<Order>("orders");
await orders.save({ status: "active", total: 120, placedAt: LocalDateTime.of(2024, 1, 1, 10, 0) });
const active = await orders.query().filter(field("status").eq("active")).toArray();
```

To map documents to your own classes, pass a `DocumentCodec` with `encode` and `decode` as the second argument.

## Custom value types

The server has four value types of its own. The client maps them to classes both ways.

| Server value                  | Class           | Example                                                                                   |
| ----------------------------- | --------------- | ----------------------------------------------------------------------------------------- |
| `#datetime(2024-01-01T10:00)` | `LocalDateTime` | `field("placedAt").gte(LocalDateTime.of(2024, 1, 1))`                                     |
| `#time(09:30)`                | `LocalTime`     | `field("opensAt").lt(LocalTime.of(12, 0))`                                                |
| `#geo(lat,lng)`               | `GeoPoint`      | `distance("location", GeoPoint.of(40.71, -74), GeoDistanceComparator.SMALLER_THAN, 1000)` |
| `#vector(v0,v1,...)`          | `Vector`        | `nearest("embedding", Vector.of(0.12, 0.44, 0.91), 10)`                                   |

The server's date-time has no zone, so a `Date` is refused unless you set `temporalZone`. The server stores numbers as
doubles, so keep integers past the safe range in strings. `nearest` is approximate. Add `.exact()` to get the true top
`k`.

## Queries

`collection.query()` starts a pipeline. Queries are immutable, so every step returns a new one.

| Step                           | Method                                                                                                                                             |
| ------------------------------ | -------------------------------------------------------------------------------------------------------------------------------------------------- |
| `FILTER`                       | `filter(...)` with `field(...).eq/ne/gt/gte/lt/lte/in/notIn/contains/regex/text`, `and/or/nor/xor/nand`, `distance`, `within`, `nearest`, `script` |
| `MAP`                          | `map(MapOps.set(field, MidOps...), MapOps.remove(field))`, each optionally `.when(filter)`                                                         |
| `GROUP_BY`, `DISTINCT`, `JOIN` | `groupBy(field)`, `distinct()`, `distinct(field)`, `join(collection, localField, remoteField, resultField)`                                        |
| `SORT`, `SKIP`, `LIMIT`        | `sort(field, Order.ASC \| Order.DESC)`, `skip(n)`, `limit(n)`                                                                                      |
| `REDUCE`                       | `reduce(script)`, `reduce(script, initialValue, resultField)`                                                                                      |
| `COUNT`                        | `count()`                                                                                                                                          |

Run it with `toArray()`, `toDocuments()`, `first()`, `count()` or `analyze()`.

`raw(...steps)` adds steps written as the server reads them, for a pipeline that comes as JSON from a file or a user.
A raw step is sent exactly as written and only the server checks it:

```ts
const steps = JSON.parse(text);
const { results, analysis } = await orders
    .query()
    .raw(...steps)
    .analyze();
```

### Pattern and word search

```ts
const anns = await users.query().filter(field("email").regex("^ann\\.", "i")).toArray();
const same = await users
    .query()
    .filter(field("email").regex(/^ann\./i))
    .toArray();
const shoes = await products
    .query()
    .filter(field("title").text("red shoe", { match: TextMatch.ALL, prefix: true }))
    .toArray();
```

`regex` patterns are JavaScript (ECMA-262) syntax, and Unicode mode is always on. A pattern is unanchored unless it
anchors itself and is case-sensitive unless you pass the `i` flag. The flags are any of `i`, `m` and `s`. A `RegExp`
gives its source and those flags, and any other flag but `u` is refused. `text` splits the field and the query into
words of letters and digits and compares them without case or accents. `match` is `ALL` (the default), `ANY` or
`PHRASE`, and `prefix: true` lets each query word match any word that starts with it. Both match a string field or any
string element of an array field. An invalid pattern or a query with no words fails with `400-61` (`INVALID_TEXT_SEARCH`).
A pattern that runs out of steps on one value fails with `400-62` (`REGEX_STEP_BUDGET_EXCEEDED`).

## Indexes

```ts
await users.indexes().create("status", "createdAt");
await users.indexes().createCompound("tenantId", "role");
await users.indexes().createUnique("tenantId", "email");
await posts.indexes().createText("title");
```

`create` builds one index per field. A compound index covers its fields together and answers a filter that tests all of
them for equality. A unique index, on one field or several, makes the server refuse a second document with the same
value, ignoring case: the write fails with `ConflictError` and the code `409-26`. See
[CREATE_INDEX](../../docs/protocol.md#create_index) for the rules.

A text index holds the words of one field, which a `TEXT` filter (`field("title").text("red shoes")`) reads instead of
scanning. The project's stats list it under `textIndexes`, not `indexes`. `reindex("title")` rebuilds it along with any
field index on the same field, and `dropText` removes it; a `TEXT` filter still answers without one.

## Transactions

```ts
const id = await client.transaction(async (tx) => {
    const accounts = tx.collection("bank", "accounts");
    await accounts.save(debit);
    await accounts.save(credit);
    return tx.id;
});
```

The body commits when its promise resolves and rolls back when it rejects. A transaction holds one connection, its
writes lock their collections until the commit, and the server rolls it back after `transactionIdleTimeoutMs` idle.

## Live queries

```ts
const subscription = await orders.listen(orders.query().filter(field("status").eq("pending")), {
    onUpdate: (update) => render(update.results),
    onEnded: (reason) => markStale(reason),
    onError: (error) => log(error),
});

await subscription.close();
```

The handler gets the whole result right away, then again every time a write changes it, one update at a time. Live
queries use their own connections, which keep the process alive until you close the subscriptions.

## Debugging scripts

```ts
const session = await client.project("shop").debug({
    kinds: ["CALL_PROCEDURE", "ENTRYPOINT"],
    onEvent: async (event, session) => {
        if (event.event !== "stopped") {
            return;
        }
        const { frames } = await session.stackTrace(event.runId);
        const [local] = await session.scopes(event.runId, frames[0]?.id ?? 0);
        console.log(await session.variables(event.runId, local?.variablesReference ?? 0));
        console.log(await session.evaluate(event.runId, 0, "order.total * 2"));
        await session.control(event.runId, "STEP_OVER");
    },
    onEnded: (reason) => console.log("debugging ended", reason),
});
const placed = await session.setBreakpoints("getOrder", [{ line: 12 }, { line: 20, condition: "x > 1" }]);

await session.detach();
```

`project.debug` attaches a debugger to every run of the project's scripts that runs as your user (any run, for a
project owner or an admin): procedures, entrypoints, middlewares, triggers, schedules and
the procedures they import. A run stops at a breakpoint and pushes a `stopped` event; `stackTrace`, `scopes`,
`variables`, `evaluate` and `source` inspect it while it is paused, and `control` resumes or steps it (`CONTINUE`,
`STEP_OVER`, `STEP_INTO`, `STEP_OUT`, `PAUSE`, `RELEASE`). `pause()` stops the next run that reaches a statement. A
breakpoint with a `logMessage` sends an `output` event instead of stopping. `setScriptBreakpoints` sets breakpoints in an
ad-hoc script, keyed by its source: any `runScript` of exactly that text stops at them, and its frames report the
module `main` with the source's hash as `sourceHash`. The session has its own connection, which
keeps the process alive until `detach`; the server ends the session, releasing its paused runs, when that connection
closes. A paused before trigger, or a run whose `db.transaction` has written, holds collection locks, which the
`stopped` event's `holdsLocks` tells you.

## Project files

```ts
const files = client.project("shop").files();
await files.write("/public/index.html", "<h1>hi</h1>");
await files.append("/logs/app.log", new Uint8Array([1, 2, 3]));
await files.upload("/media/video.mp4", createReadStream("video.mp4"));
const page = await files.readText("/public/index.html");
for await (const entry of files.list("/", { recursive: true })) {
    console.log(entry.path, entry.kind, entry.sizeBytes);
}
```

Bytes travel base64-encoded and strings as UTF-8. `upload` streams a file of any size: it writes 4 MiB chunks to a
hidden sibling and moves it over the target at the end. `read` fetches a large file window by window and starts again
when the file changes underneath it, failing with `FileChangedError` after three restarts.

`uploadDirectory` uploads a local directory, empty subdirectories included, one file at a time through `upload`.
With `deleteExtra` it then deletes whatever the remote directory holds that the local one doesn't:

```ts
const { uploadedCount, deletedCount } = await files.uploadDirectory("./dist", "/public", { deleteExtra: true });
```

A static mount serves a directory over the server's HTTP port, at `/{project}{pathPrefix}`:

```ts
const staticMounts = client.project("shop").staticMounts();
await staticMounts.save({ name: "site", pathPrefix: "/", directory: "/public", fallbackFile: "index.html" });
const [site] = await staticMounts.list();
console.log(site?.url);
```

## Shared modules

A shared module is a SimpleJS module an admin saves once on the server and shares with some projects, or with every
one. The scripts of those projects import it as `shared/{name}`, the way they import `procedures/{name}`:

```ts
await client.sharedModules().save({
    name: "pricing",
    source: "export const vat = 0.21;",
    projects: ["shop", "billing"],
});
await client.project("shop").procedures().save({
    name: "total",
    source: 'import { vat } from "shared/pricing";\nimport args from "args";\nreturn args.net * (1 + vat);',
});
const modules = await client.sharedModules().list({ project: "shop", includeSource: true });
await client.sharedModules().delete("pricing");
```

A definition takes exactly one of `allProjects: true` and a non-empty `projects`. Saving and deleting need an admin;
any user can list the modules shared with the projects it can see, and reading their source with `includeSource` needs
script `MANAGE` on the `project` listed.

## Resources

A project's resources are named values its scripts read through the `resources` module: a `CONFIG` holds any JSON
value, a `SECRET` a value the server seals and never returns, and a `SERVICE` a long-running module, one instance per
node, whose exported functions other scripts call:

```ts
const shop = client.project("shop");
const resources = shop.resources();
await resources.save({ name: "featureFlags", kind: ResourceKind.CONFIG, value: { beta: true } });
await resources.save({ name: "stripeKey", kind: ResourceKind.SECRET, value: process.env.STRIPE_KEY ?? "" });
await resources.save({
    name: "pricing",
    kind: ResourceKind.SERVICE,
    source: "export async function quote(net) { return net * 1.21; }",
    options: { callTimeoutMs: 2000 },
});
const quoted = await shop.runScript(
    'import resources from "resources";\nconst net = resources.get("featureFlags").beta ? 90 : 100;\nreturn await resources.get("pricing").quote(net);',
);
console.log(quoted.value);
for (const resource of await resources.list({ includeValues: true })) {
    if (isConfigResource(resource)) {
        console.log(resource.name, resource.value);
    } else if (isSecretResource(resource)) {
        console.log(resource.name, resource.hasValue);
    } else if (isServiceResource(resource)) {
        console.log(resource.name, resource.exports, resource.instance?.state);
    } else {
        console.log(resource.name, resource.kind, resource.raw);
    }
}
await resources.delete("pricing");
```

A resource never changes kind: delete it before saving another kind under its name. A secret needs `value` when it is
created; saving it again without one changes only its description or `enabled`. Saving and deleting need script
`MANAGE`, and so does listing with `includeValues`; listing without values needs `READ`. Deleting a resource that does
not exist is refused with `404-16`. A listed resource is a `ConfigResourceInfo`, `SecretResourceInfo` (with
`hasValue`, never the value) or `ServiceResourceInfo` (with `exports`, `options` and its `instance` on the node that
answered); one of a kind added to the server after this client comes back as an `OtherResourceInfo`, with the common
fields and `raw`. Its `kind` is a plain string, so checking `kind` does not narrow the type;
`isConfigResource`, `isSecretResource` and `isServiceResource` do.

## Project quotas

A project can override the server's default quotas when it is created, and an admin or a project owner changes them
later; `null` resets one to the default:

```ts
const shop = client.project("shop");
await shop.create({ services: 4, dataBytes: 1024 * 1024 * 1024 });
const quotas = await shop.setQuotas({ services: 8, dataBytes: null });
console.log(quotas.services?.limit, quotas.dataBytes?.overridden);
```

`setQuotas` returns every quota as it now applies: its `limit`, whether it is `unlimited` and whether the project
`overridden` the default. A project owner who is not an admin may only stay at or below each default (`403-8`); an
unknown quota, a negative or fractional value, or a `setQuotas` that names none is refused with `400-63`. A save past
the `dataBytes` quota is refused with `413-4`, and a service start past the services quota with `503-25`, which is
not retried. `stats()` reports each quota with what the project `used`.

## Errors and retries

Every refusal from the server is an `MppError` with the server's error code. There is a subclass per range:
`AuthenticationError` (401), `ForbiddenError` (403), `NotFoundError` (404), `ConflictError` (409), `ListenEndedError`
(`410-1`), `DebugSessionEndedError` (`410-2`), `UnavailableError` (503) and `UnknownOutcomeError` (`500-33`, `500-34`).

The client retries [retryable](../../docs/protocol.md#error-codes) codes and reads that lost their connection. It
never retries a write that lost its connection (`ConnectionLostError`), an unknown outcome, or anything inside a
transaction.

## TLS

```ts
const client = await MppClient.connect({
    hosts: [{ host: "db.example.com", port: 8989 }],
    tls: { ca: readFileSync("mpp-ca.pem") },
});
```

`tls: {}` uses Node's certificate authorities, and `insecure: true` trusts any certificate, only for development.
Node can't read a PKCS12 trust store, so export the server's certificate as PEM:

```bash
keytool -exportcert -rfc -alias <alias> -keystore mpp.p12 -storetype PKCS12 -storepass <password> > mpp-ca.pem
```

## API reference

The API docs are in [`apidocs/`](apidocs) and in the published `.d.ts` files, so your editor shows them on hover.

## Building

```bash
npm ci
npm run verify
npm run consumers
mvn package -DskipTests         # at the repository root, the server jar the integration tests use
MPP_JAR=$PWD/../../target/mpp.jar npm run test:it
```

## Releasing

Push a `typescript-client-vX.Y.Z` tag. The release workflow tests the client and publishes it to npm.
