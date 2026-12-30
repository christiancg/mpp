# MPP Java client

The Java client for [MPP](../../README.md). It keeps a pool of authenticated connections and gives you a fluent
query builder, transactions, live queries and mapping to your own types. It needs Java 17 or newer, and its only
runtime dependency is Jackson 3, which can live next to an application's Jackson 2.

## Installation

The client is not on Maven Central yet. Build it from a clone of the repository into your local Maven repository:

```bash
mvn -f clients/java/pom.xml install -DskipTests
```

Then import the BOM and add the client.

Maven:

```xml
<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>io.github.christiancg</groupId>
            <artifactId>mpp-client-bom</artifactId>
            <version>0.1.0-SNAPSHOT</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>

<dependencies>
    <dependency>
        <groupId>io.github.christiancg</groupId>
        <artifactId>mpp-client</artifactId>
    </dependency>
</dependencies>
```

Gradle (Kotlin DSL):

```kotlin
repositories {
    mavenLocal()
    mavenCentral()
}

dependencies {
    implementation(platform("io.github.christiancg:mpp-client-bom:0.1.0-SNAPSHOT"))
    implementation("io.github.christiancg:mpp-client")
}
```

## Quick start

```java
ClientSettings settings = ClientSettings.builder()
        .host("localhost", 8989)
        .credentials("admin", password)
        .build();

try (MppClient client = MppClient.connect(settings)) {
    Project shop = client.project("shop");
    shop.create();
    Collection<Document> orders = shop.collection("orders");
    orders.create();

    orders.save(Document.of("_id", "o-1", "status", "active", "total", 120));
    orders.findById("o-1").ifPresent(order -> System.out.println(order.getString("status").orElse("")));

    List<Document> page = orders.query()
            .filter(and(field("status").eq("active"), field("total").gt(100)))
            .sort("total", Order.DESC)
            .limit(10)
            .toList();
}
```

A collection has to exist before you write to it. Besides `save` and `findById`, a collection has `insert`, `bulkSave`,
`bulkInsert`, `delete`, `updateWhere`, `update`, `updateById` and `deleteWhere`. `MppClient` is thread-safe, and the
pool size is how many requests run at once.

## Updating single fields

`updateWhere` merges plain fields into every match. `update` and `updateById` change single fields and can compute them
from the document, in one step on the server, so concurrent increments never lose each other:

```java
orders.updateById("o-1", Update.create().increment("views", 1));

long sold = orders.update(and(field("_id").eq("o-1"), field("stock").gt(0)), Update.create()
        .set("status", "sold")
        .set("stock", MidOps.subtract("stock", 1))
        .unset("reservedBy"));
```

`update` returns how many documents matched, and `updateById` raises `NotFoundException` when there is none. After a
lost connection or another unknown outcome, don't resend an increment blindly, since it could apply twice. Read the
document first, or put the old value in the condition.

## Settings

Everything is on `ClientSettings.builder()`. The ones you usually set are `host(host, port)` (call it again to list
more servers), `credentials(username, password)`, `tls(TlsSettings)` and `poolSize` (8 by default). Timeouts, the
retry policy and the rest are in the API reference.

## Typed collections

`Project.collection(name, Class)` maps documents to records or POJOs through Jackson. A property named `id` is stored
as `_id`.

```java
public record Order(String id, String status, double total, LocalDateTime placedAt) {
}

Collection<Order> orders = shop.collection("orders", Order.class);
orders.save(new Order("o-1", "active", 120, LocalDateTime.now()));
List<Order> active = orders.query().filter(field("status").eq("active")).toList();
```

To map without Jackson, implement `DocumentCodec<T>`.

## Custom value types

The server has four value types of its own. The client maps them to Java types both ways.

| Server value | Java type | Example |
|---|---|---|
| `#datetime(2024-01-01T10:00)` | `java.time.LocalDateTime` | `field("placedAt").gte(LocalDateTime.of(2024, 1, 1, 0, 0))` |
| `#time(09:30)` | `java.time.LocalTime` | `field("opensAt").lt(LocalTime.NOON)` |
| `#geo(lat,lng)` | `GeoPoint` | `distance("location", GeoPoint.of(40.71, -74.0), GeoDistanceComparator.SMALLER_THAN, 1_000)` |
| `#vector(v0,v1,...)` | `Vector` | `nearest("embedding", Vector.of(0.12, 0.44, 0.91), 10)` |

The server's date-time has no zone, so an `Instant` or a zoned date-time is refused unless you set `temporalZone`.
`nearest` is approximate. Add `.exact()` to get the true top `k`.

## Queries

`Collection.query()` starts a pipeline. Queries are immutable, so every step returns a new one.

| Step | Method |
|---|---|
| `FILTER` | `filter(Filter)` with `field(...).eq/ne/gt/gte/lt/lte/in/notIn/contains/regex/text`, `and/or/nor/xor/nand`, `distance`, `within`, `nearest`, `script` |
| `MAP` | `map(MapOps.set(field, MidOps...), MapOps.remove(field))`, each optionally `.when(filter)` |
| `GROUP_BY`, `DISTINCT`, `JOIN` | `groupBy(field)`, `distinct()`, `distinct(field)`, `join(collection, localField, remoteField, resultField)` |
| `SORT`, `SKIP`, `LIMIT` | `sort(field, Order)`, `skip(n)`, `limit(n)` |
| `REDUCE` | `reduce(script)`, `reduce(script, initialValue, resultField)` |
| `COUNT` | `count()` |

Run it with `toList()`, `toDocuments()`, `first()`, `count()` or `analyze()`.

```java
orders.query().filter(field("status").eq("active"))
        .raw(Document.of("type", "SORT", "field", "createdAt", "ascending", false)).toList();
```

`raw(Document...)` appends one step per document, in order. A raw step is sent exactly as written and checked only by
the server.

### Pattern and word search

```java
orders.query().filter(field("email").regex("^ann\\.", "i")).toList();
orders.query().filter(field("title").text("red shoe")).toList();
orders.query().filter(field("title").text("red sho", TextMatch.ALL, true)).toList();
```

- `regex(pattern)` and `regex(pattern, flags)` send a `REGEX` filter. The pattern is JavaScript (ECMA-262) syntax and
  the server always runs it in Unicode mode, whatever the client language: it is not `java.util.regex`. The flags are
  any of `i`, `m` and `s`, each once. The pattern is unanchored unless it anchors itself, and it is case-sensitive
  unless `i` is given, on `_id` too.
- `text(query)` sends a `TEXT` filter that matches whole words, ignoring case and diacritics. `text(query, match,
  prefix)` picks `TextMatch.ALL` (every word, the default), `ANY` or `PHRASE`, and with `prefix` each query word
  matches any word that starts with it.
- Both match a string field, or an array with a matching string element; any other value never matches. An invalid
  pattern, flag or a query with no words fails with `ErrorCode.INVALID_TEXT_SEARCH` (`400-61`), and a pattern that
  runs out of steps on one value with `ErrorCode.REGEX_STEP_BUDGET_EXCEEDED` (`400-62`).

## Indexes

```java
users.indexes().create("status", "createdAt");
users.indexes().createCompound("tenantId", "role");
users.indexes().createUnique("tenantId", "email");
orders.indexes().createText("title");
```

`create` builds one index per field. A compound index covers its fields together and answers a filter that tests all of
them for equality. A unique index, on one field or several, makes the server refuse a second document with the same
value, ignoring case: the write fails with `ConflictException` and the code `409-26`. A text index holds the words of
one field and answers `field("title").text(...)` without reading the documents; `dropText` drops it, `reindex("title")`
rebuilds it along with any plain index on the field, and a project's stats list it under `textIndexes` rather than `indexes`. See [CREATE_INDEX](../../docs/protocol.md#create_index) for the rules.

## Transactions

```java
String id = client.transaction(tx -> {
    TransactionCollection<Document> accounts = tx.collection("bank", "accounts");
    accounts.save(debit);
    accounts.save(credit);
    return tx.id();
});
```

The body commits when it returns and rolls back when it throws. A transaction holds one connection, its writes lock
their collections until the commit, and the server rolls it back after `transactionIdleTimeoutMs` idle.

## Live queries

```java
Subscription subscription = orders.listen(
        orders.query().filter(field("status").eq("pending")),
        update -> render(update.results()));
...
subscription.close();
```

The handler gets the whole result right away, then again every time a write changes it. Live queries use their own
connections, not the pool.

## Debugging scripts

`Project.debug` attaches a remote debugger to the project's procedures. Runs of this client's user (every
user's, for a project owner or admin) pause at the session's breakpoints, whatever started them: `CALL_PROCEDURE`, an
HTTP entrypoint or middleware, a trigger or a schedule.

```java
try (DebugSession session = shop.debug(
        DebugOptions.builder().kinds(DebugRunKind.CALL_PROCEDURE, DebugRunKind.ENTRYPOINT).build(),
        event -> {
            if (event instanceof DebugStoppedEvent stopped) {
                paused.add(stopped.runId());
            }
        })) {
    session.setBreakpoints("getOrder", List.of(Breakpoint.at(12), Breakpoint.at(20).withCondition("total > 100")));
    String runId = paused.take();
    StackTrace trace = session.stackTrace(runId);
    int frame = trace.frames().get(0).id();
    for (DebugScope scope : session.scopes(runId, frame)) {
        List<DebugVariable> variables = session.variables(runId, scope.variablesReference());
    }
    DebugEvaluation total = session.evaluate(runId, frame, "order.total * 2");
    session.control(runId, DebugAction.STEP_INTO);
    session.control(runId, DebugAction.CONTINUE);
}
```

The handler gets a `DebugStoppedEvent`, `DebugContinuedEvent`, `DebugOutputEvent` (console output and logpoints),
`DebugEndedEvent` or `DebugReleasedEvent` on the session's dispatcher thread, and `onEnded` when the server ends the
session (`410-2`). A session uses its own connection, not the pool; `detach` or `close` ends it and releases its paused
runs. The wire operations are described in [Debugging procedures](../../docs/protocol.md#debugging-procedures).

`session.setScriptBreakpoints(script, breakpoints)` sets breakpoints in an ad-hoc script, named by its full source:
a `runScript` of exactly that text pauses at them, and its frames report the module `main` with the returned
`sourceHash`.

## Shared modules

A shared module is a SimpleJS module an admin saves once for the whole server and shares with a list of projects, or
with all of them. Their procedures, triggers and other scripts import it as `shared/{name}`:

```java
client.sharedModules().save(SharedModuleDefinition.builder("money", "export const cents = n => Math.round(n * 100);")
        .projects("shop", "billing").build());
shop.procedures().save(ProcedureDefinition.builder("total",
        "import args from \"args\";\nimport { cents } from \"shared/money\";\nreturn cents(args.total);").build());
for (SharedModuleInfo module : client.sharedModules().list("shop")) {
    System.out.println(module.name() + " " + module.version());
}
```

Saving and deleting one is reserved to admins; any user lists the ones shared with the projects they can see, and
asking for the source needs script MANAGE on the project. See
[Shared modules](../../docs/protocol.md#shared-modules) for the wire operations.

## Resources

A project's resources are what its scripts reach through the `resources` module: a `CONFIG` holds any JSON value, a
`SECRET` a value the server seals and never sends back, and a `SERVICE` a long-running module whose exported functions
other scripts call. `Project.resources()` saves, lists and deletes them:

```java
shop.resources().save(ResourceDefinition.config("featureFlags", Map.of("beta", true)).build());
shop.resources().save(ResourceDefinition.secret("stripeKey", "sk_live_123").build());
shop.resources().save(ResourceDefinition.service("pgPool", "export async function query(sql) { return [sql]; }")
        .options(ServiceOptions.builder().callTimeoutMs(5_000).maxPendingCalls(64).build()).build());
shop.resources().save(ResourceDefinition.secret("stripeKey").description("rotated").build());
for (ResourceInfo resource : shop.resources().list()) {
    System.out.println(resource.name() + " " + resource.kind() + " " + resource.version());
}
```

A resource never changes kind, so delete it before saving another kind under its name. `secret(name)` without a value
updates a secret and keeps its sealed value. `list(true)` adds each config's value and each service's source, which
needs script MANAGE; a service's row also says how its instance on the answering node is doing. A node that already
runs `maxServicesPerNode` services answers `503-24`, which the client never retries, since the run may have written
before its service call. See
[Project resources](../../docs/protocol.md#project-resources) for the wire operations.

## Project quotas

Every project has fifteen quotas (`ProjectQuota`), each defaulting to a server setting. `create(ProjectQuotaChanges)`
overrides some at creation and `setQuotas(ProjectQuotaChanges)` changes them later: `set` overrides one, `reset` returns
it to the server default, and the reply holds every quota's effective limit. `quotas()` reads them back from the project
stats with what the project uses.

```java
shop.create(ProjectQuotaChanges.create().set(ProjectQuota.SERVICES, 4).set(ProjectQuota.DATA_BYTES, 1L << 30));
Map<ProjectQuota, QuotaLimit> limits = shop.setQuotas(
        ProjectQuotaChanges.create().set(ProjectQuota.SERVICES, 8).reset(ProjectQuota.DATA_BYTES));
long used = shop.quotas().get(ProjectQuota.COLLECTIONS).used().orElse(0);
```

An admin or a project owner changes them; only an admin may raise one above the server default (`403-8`). A save into
a project at its `dataBytes` quota answers `413-4`, and a service run past the project's `services` or
`serviceMemoryBytes` quota answers `503-25`, which the client never retries. See
[`SET_PROJECT_QUOTAS`](../../docs/protocol.md#set_project_quotas).

## Project files

Each project has a tree of directories and files beside its collections. `Project.files()` reads and writes it.

```java
ProjectFiles files = shop.files();
files.writeText("/public/index.html", "<h1>hi</h1>");
files.write("/config.json", bytes, FileWriteOptions.builder().ifAbsent().build());
files.append("/logs/app.log", line);
String page = files.readText("/public/index.html");

try (InputStream in = Files.newInputStream(build)) {
    files.upload("/public/app.js", in);
}
DirectoryUploadResult site = files.uploadDirectory(Path.of("dist"), "/public",
        DirectoryUploadOptions.builder().deleteExtra(true).build());
for (FileInfo entry : files.list("/public", FileListOptions.builder().recursive(true).build())) {
    System.out.println(entry.path() + " " + entry.sizeBytes());
}
files.move("/public", "/www");
files.delete("/www", true);
```

`write` and `writeText` send the content in one request. `upload` streams any size in 4 MiB chunks to a hidden sibling
and then moves it over the target, so readers see the old file or the whole new one. `uploadDirectory` creates every
directory of a local tree, empty ones included, and uploads its files one at a time in path order the same way; with
`deleteExtra` it then deletes the remote files and directories the local tree doesn't have. `read` pages through the
file and starts over when it changes in between, and `download` writes it to an `OutputStream`. `list` fetches its pages
as you iterate. A write can be made conditional with `FileWriteOptions.ifVersion`, using the version a write, `stat` or
`list` answered.

A static mount serves a directory over the server's HTTP port, at `/{project}{pathPrefix}`:

```java
shop.staticMounts().save(StaticMountDefinition.builder("site", "/", "/public").fallbackFile("index.html").build());
for (StaticMountInfo mount : shop.staticMounts().list()) {
    System.out.println(mount.name() + " " + mount.url());
}
```

## Errors and retries

Every refusal from the server is an `MppException` with the server's error code. There is a subclass per range:
`AuthenticationException` (401), `ForbiddenException` (403), `NotFoundException` (404), `ConflictException` (409),
`ListenEndedException` (`410-1`), `DebugSessionEndedException` (`410-2`), `UnavailableException` (503) and
`UnknownOutcomeException` (`500-33`, `500-34`).

The client retries [retryable](../../docs/protocol.md#error-codes) codes and reads that lost their connection. It
never retries a write that lost its connection (`ConnectionLostException`), an unknown outcome, or anything inside a
transaction.

## TLS

```java
ClientSettings.builder()
        .host("db.example.com", 8989)
        .tls(TlsSettings.trustStore(Path.of("mpp-ca.p12"), storePassword))
        ...
```

`TlsSettings.systemTrust()` uses the JVM's certificate authorities. `TlsSettings.insecure()` trusts any certificate and
is only for development.

## Spring Data and Spring Boot

`mpp-spring-data` adds Spring Data repositories, a template and a transaction manager on top of the client, and
`mpp-spring-boot-starter` configures all of it from `mpp.*` properties. Both need Spring Boot 4. Import the BOM as
above and add the starter:

```xml
<dependency>
    <groupId>io.github.christiancg</groupId>
    <artifactId>mpp-spring-boot-starter</artifactId>
</dependency>
```

```properties
mpp.hosts=db1.example.com:8989,db2.example.com:8989
mpp.username=app
mpp.password=${MPP_PASSWORD}
mpp.project=shop
```

An entity that names no project uses the one in `mpp.project`. The client's other settings have properties of the same
name in kebab case (`mpp.pool-size`, `mpp.tls.*`, `mpp.retry-policy.*`). With the actuator on the classpath, `/actuator/health`
includes `mpp`.

### Entities

```java
@MppEntity(collection = "orders")
public record Order(String id, String status, double total, LocalDateTime placedAt) {
}
```

`@MppEntity` is optional. The id is the property annotated with `@Id` or named `id`, a `String` stored as `_id`,
and a `null` id gets a random UUID on save.

### Repositories

```java
public interface OrderRepository extends MppRepository<Order, String> {
    List<Order> findByStatusAndTotalGreaterThanOrderByTotalDesc(String status, double total);

    Page<Order> findByStatus(String status, Pageable pageable);

    long countByStatus(String status);
}
```

The starter enables the repositories in the application's packages. Anywhere else, use `@EnableMppRepositories`.

| Keyword | Filter |
|---|---|
| (none), `Is`, `Equals`, `Not` | `EQUALS`, `NOT_EQUALS` |
| `IsNull`, `IsNotNull` | `EQUALS null`, `NOT_EQUALS null` |
| `True`, `False` | `EQUALS true`, `EQUALS false` |
| `GreaterThan`, `GreaterThanEqual`, `LessThan`, `LessThanEqual`, `After`, `Before`, `Between` | the range operators (`Between` is inclusive) |
| `In`, `NotIn` | `IN`, `NOT_IN` |
| `Containing` | `CONTAINS` |
| `StartingWith`, `EndingWith` | `REGEX` `^value` or `value$`, with the value escaped |
| `Like`, `NotLike` | `REGEX` translated from the SQL pattern (`%` any run, `_` one character, `\` escapes the next one), anchored at both ends; `NotLike` wraps it in `NOR` |
| `Regex`, `Matches`, `MatchesRegex` | `REGEX` with the parameter as a JavaScript pattern |
| `Within` (a list of `GeoPoint`) | geo `within` |
| `And`, `Or` | `AND`, `OR` |

`IgnoreCase` on `StartingWith`, `EndingWith`, `Like`, `NotLike` and `Regex` adds the `i` flag; the other comparisons
already ignore case on every field but the id. `IgnoreCase` on the id is refused, since the id always compares exactly.
A keyword the server can't run, such as `NotContaining`, `Exists`, `IsEmpty` or `Near`, is refused when the repository
is created.

### Transactions

The starter registers an `MppTransactionManager`, so `@Transactional` works:

```java
@Transactional
public void replace(Order cancelled, Order placed) {
    orders.deleteById(cancelled.id());
    orders.save(placed);
}
```

A Spring transaction is one server transaction on one connection. `NESTED` is refused, since the server has no
savepoints. Server errors become Spring `DataAccessException`s.

### The template

`MppTemplate` has what the repositories use, plus `updateWhere`, `update` and `updateById`, and `query(Order.class)`,
which gives you the client's `Query<Order>` for what derived queries can't express, and `execute(client -> ...)` for
anything else.

## API reference

The API docs are in [`apidocs/`](apidocs) and in the published Javadoc jar.

## Building

```bash
mvn -f clients/java/pom.xml verify
mvn package -DskipTests                                # at the repository root, the server jar the integration tests use
mvn -f clients/java/pom.xml verify -Pintegration -Dmpp.jar=$PWD/target/mpp.jar
mvn -f clients/java/pom.xml -P javadoc package
```

## Releasing

Push a `java-client-vX.Y.Z` tag. The release workflow tests the client and deploys it to Maven Central.
