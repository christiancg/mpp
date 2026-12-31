# MPP .NET client

The .NET client for [MPP](https://github.com/christiancg/mpp). It keeps a pool of authenticated connections and
gives you a fluent query builder, a LINQ provider, transactions, live queries and the server's custom value types. It
needs .NET 10 or newer and has no NuGet dependencies.

## Installation

The client is not on NuGet yet. Pack it from a clone of the repository:

```bash
cd clients/dotnet
dotnet pack src/Mpp.Client -c Release -o ~/mpp-packages
```

Then add it to your project from that directory:

```bash
dotnet nuget add source ~/mpp-packages --name mpp-local
dotnet add package Mpp.Client --version 0.0.0-dev
```

## Quick start

```csharp
using Mpp.Client;
using Mpp.Client.Linq;
using Mpp.Client.Query;
using static Mpp.Client.Query.Filters;

await using var client = await MppClient.ConnectAsync(new ClientSettings
{
    Hosts = [new ServerAddress("localhost", 8989)],
    Credentials = new Credentials("admin", Environment.GetEnvironmentVariable("MPP_PASSWORD") ?? ""),
});

var shop = client.Project("shop");
await shop.CreateAsync();
var orders = shop.Collection<Purchase>("orders");
await orders.CreateAsync();

await orders.SaveAsync(new Purchase { Id = "o-1", Status = "active", Total = 120, PlacedAt = new DateTime(2024, 1, 1, 10, 0, 0) });
var one = await orders.FindByIdAsync("o-1");

var fluent = await orders.Query()
    .Filter(And(Field("status").Eq("active"), Field("total").Gt(100)))
    .Sort("total", Order.Desc)
    .Limit(10)
    .ToListAsync();

var linq = await orders.AsQueryable()
    .Where(o => o.Status == "active" && o.Total > 100)
    .OrderByDescending(o => o.Total)
    .Take(10)
    .ToListAsync();

public sealed class Purchase
{
    public string? Id { get; set; }
    public string? Status { get; set; }
    public double Total { get; set; }
    public DateTime PlacedAt { get; set; }
}
```

A collection has to exist before you write to it. Besides `SaveAsync` and `FindByIdAsync`, a collection has
`InsertAsync`, `BulkSaveAsync`, `BulkInsertAsync`, `DeleteAsync`, `UpdateAsync`, `UpdateByIdAsync`, `UpdateWhereAsync` and
`DeleteWhereAsync`. The pool size is how many requests run at once, and every async method takes a `CancellationToken`.

## Updating single fields

`UpdateAsync` and `UpdateByIdAsync` change single fields atomically, so concurrent increments all count:

```csharp
await pages.UpdateByIdAsync("home", Update.Empty.Increment("views", 1));
var sold = await products.UpdateAsync(
    p => p.Id == "p-1" && p.Stock > 0,
    Update.Empty.Set("stock", MidOps.Subtract("stock", 1)).Copy("oldPrice", "price").Set("status", "sold").Unset("reservedBy"));
```

An update that can't be applied, such as an increment of a text field, fails with `400-60` and changes nothing. Don't
resend an increment blindly after a lost connection or an unknown outcome: it may already have been applied.

## Settings

The ones you usually set are `Hosts` (tried in turn), `Credentials`, `Tls` and `PoolSize` (8 by default). Timeouts,
the retry policy and the rest are in the API reference.

## Typed collections

`Collection<T>(name)` maps documents through `System.Text.Json`, camelCase by default. A property named `Id` is stored
as `_id` and must be a `string`. To use your own options, including a source-generated context, set
`ClientSettings.Json`:

```csharp
var settings = new ClientSettings { Json = new JsonSerializerOptions { TypeInfoResolver = ShopJsonContext.Default } };
```

`Collection(name)` without a type argument works with `Document`, an immutable JSON object with typed getters.

## Custom value types

The server has four value types of its own. The client maps them both ways.

| Server value                  | .NET type                                      | Example                                                       |
| ----------------------------- | ---------------------------------------------- | ------------------------------------------------------------- |
| `#datetime(2024-01-01T10:00)` | `DateTime`                                     | `Field("placedAt").Gte(new DateTime(2024, 1, 1))`             |
| `#time(09:30)`                | `TimeOnly`                                     | `o => o.OpensAt < new TimeOnly(12, 0)`                        |
| `#geo(lat,lng)`               | `GeoPoint`                                     | `o => MppFunctions.Distance(o.Location, point) < 1000`     |
| `#vector(v0,v1,...)`          | `Vector`, or `[MppVector] double[]/float[]` | `.Nearest(o => o.Embedding, Vector.Of(0.12, 0.44, 0.91), 10)` |

The server's date-time has no zone, so a `DateTime` of `Kind.Utc` or `Kind.Local`, or a `DateTimeOffset`, is refused
unless you set `TemporalZone`. The server stores numbers as doubles, so keep integers past 53 bits in strings.
`Nearest` is approximate. Pass `exact: true` to get the true top `k`.

## Queries

`collection.Query()` starts a pipeline. Queries are immutable, so every step returns a new one.

| Step                           | Method                                                                                                                                             |
| ------------------------------ | -------------------------------------------------------------------------------------------------------------------------------------------------- |
| `FILTER`                       | `Filter(...)` with `Field(...).Eq/Ne/Gt/Gte/Lt/Lte/In/NotIn/Contains/Regex/Text`, `And/Or/Nor/Xor/Nand`, `Distance`, `Within`, `Nearest`, `Script` |
| `MAP`                          | `Map(MapOps.Set(field, MidOps...), MapOps.Remove(field))`, each optionally `.When(filter)`                                                         |
| `GROUP_BY`, `DISTINCT`, `JOIN` | `GroupBy(field)`, `Distinct()`, `Distinct(field)`, `Join(collection, localField, remoteField, resultField)`                                        |
| `SORT`, `SKIP`, `LIMIT`        | `Sort(field, Order.Asc \| Order.Desc)`, `Skip(n)`, `Limit(n)`                                                                                      |
| `REDUCE`                       | `Reduce(script)`, `Reduce(script, initialValue, resultField)`                                                                                      |
| `COUNT`                        | `CountAsync()`                                                                                                                                     |

Run it with `ToListAsync()`, `ToDocumentsAsync()`, `FirstOrDefaultAsync()`, `CountAsync()` or `AnalyzeAsync()`.

`Raw(...)` appends steps the builder does not cover, one per document, after the typed ones:

```csharp
var latest = await orders.Query()
    .Filter(Field("status").Eq("active"))
    .Raw(Document.Of("type", "SORT", "field", "createdAt", "ascending", false))
    .ToListAsync();
```

A raw step is sent exactly as written and checked only by the server; the client only requires a string `type`.

### Pattern and word search

`Regex(pattern, flags)` and `Text(query, match, prefix)` search string fields, and any string element of an array field:

```csharp
var anns = await customers.Query().Filter(Field("email").Regex("^ann\\.", "i")).ToListAsync();
var shoes = await products.Query().Filter(Field("title").Text("red sho", TextMatch.All, prefix: true)).ToListAsync();
```

- A `Regex` pattern is JavaScript (ECMA-262) syntax with Unicode mode always on, not .NET syntax. `flags` takes any of
  `i`, `m` and `s`. The pattern is unanchored unless it anchors itself.
- `Text` splits the field and the query into words of letters and digits, ignoring case and diacritics, so `cafe`
  finds `Café`. `TextMatch.All` (the server default) needs every word, `Any` one of them, `Phrase` all of them
  consecutively. `prefix: true` matches the start of each word.
- An invalid pattern or flag, or a query with no words, fails with `400-61`. A pattern that runs out of steps on one
  value fails with `400-62`.
- On a field with an index, both are answered by testing each distinct indexed value once, and a `Regex` anchored on a
  literal prefix (`^abc`) only walks that slice of the index.

## LINQ

`collection.AsQueryable()` returns an `IQueryable<T>` that is translated into the same pipeline the fluent builder
makes. `Where`, `OrderBy`, `Skip`, `Take`, `Distinct`, `GroupBy`, `GroupJoin` and `Count`/`Any`/`First` translate to
server steps. Anything the server can't run, such as `ThenBy` or `Sum`, throws a `NotSupportedException` instead of
running in memory.

```csharp
string[] statuses = ["new", "paid"];
var recent = await orders.AsQueryable()
    .Where(o => statuses.Contains(o.Status) && o.PlacedAt >= since)
    .CountAsync();
```

String equality ignores case on every field except `_id`, unlike LINQ to Objects.

`Regex.IsMatch(o.Field, "pattern")` translates to a `REGEX` filter, and so do `StartsWith` and `EndsWith` with
`StringComparison.Ordinal` (or a `char`), whose operand is escaped. Without a comparison, `StartsWith(string)` compares
by culture, so it is refused.

- The pattern must be a value known before the query runs. A `Regex` instance call, or the overload with a match
  timeout, is refused.
- Accepted `RegexOptions`: `IgnoreCase` (flag `i`), `Multiline` (`m`), `Singleline` (`s`) and `ECMAScript`, alone or
  combined. Any other option, such as `IgnorePatternWhitespace`, `ExplicitCapture`, `RightToLeft`, `NonBacktracking`
  or `CultureInvariant`, is refused.
- The pattern is sent unchanged and runs as JavaScript, so .NET-only syntax is refused before sending: inline options
  `(?i)` and `(?imnsx-imnsx:...)`, atomic groups `(?>...)`, quote-form named groups `(?'name'...)`, balancing groups
  `(?<a-b>...)`, conditionals `(?(...)...)`, inline comments `(?#...)`, the anchors `\A`, `\Z`, `\z` and `\G`, and
  escapes Unicode mode refuses, such as `\_` or `\-` outside a character class. `(?<name>...)`, lookbehind and `\p{L}`
  are fine.
- Two differences can't be detected and change the answer silently: JavaScript's `\w`, `\d` and `\b` are ASCII-only,
  while .NET's are Unicode, and JavaScript's `$` without `Multiline` matches only at the very end, while .NET's also
  matches before a final `\n`.

## Indexes

```csharp
await users.Indexes().CreateAsync("status", "createdAt");
await users.Indexes().CreateCompoundAsync("tenantId", "role");
await users.Indexes().CreateUniqueAsync("tenantId", "email");
await orders.Indexes().CreateTextAsync("title");
```

`CreateAsync` builds one index per field. A compound index covers its fields together and answers a filter that tests all of
them for equality. A unique index, on one field or several, makes the server refuse a second document with the same
value, ignoring case: the write fails with `ConflictException` and the code `409-26`. A text index holds the words of
one field and answers `Field("title").Text(...)` without reading the documents; `DropTextAsync` drops it, `ReindexAsync`
on its field rebuilds it along with any plain index there, and a project's stats list it under `textIndexes` rather than
`indexes`. See [CREATE_INDEX](../../docs/protocol.md#create_index) for the rules.

## Transactions

```csharp
var id = await client.TransactionAsync(async (tx, ct) =>
{
    var accounts = tx.Collection<Account>("bank", "accounts");
    await accounts.SaveAsync(debit, ct);
    await accounts.SaveAsync(credit, ct);
    return tx.Id;
});
```

The body commits when it completes and rolls back when it throws. A transaction holds one connection, its writes lock
their collections until the commit, and the server rolls it back after `transactionIdleTimeoutMs` idle.

## Live queries

```csharp
var subscription = await orders.ListenAsync(
    orders.AsQueryable().Where(o => o.Status == "pending"),
    new ListenHandler<Purchase>(async (update, ct) => await RenderAsync(update.Results, ct))
    {
        OnEnded = reason => MarkStaleAsync(reason),
        OnError = error => LogAsync(error),
    });

await subscription.DisposeAsync();
```

The handler gets the whole result right away, then again every time a write changes it, one update at a time. Live
queries use their own connections, not the pool.

## Debugging scripts

```csharp
var stops = Channel.CreateUnbounded<DebugStoppedEvent>();
await using var session = await shop.DebugAsync(new DebugOptions
{
    Kinds = [DebugRunKind.CallProcedure, DebugRunKind.Entrypoint],
    OnEvent = e => e is DebugStoppedEvent stop ? stops.Writer.WriteAsync(stop) : ValueTask.CompletedTask,
    OnEnded = reason => LogAsync(reason),
});
await session.SetBreakpointsAsync("getOrder", [new Breakpoint(12) { Condition = "order.total > 100" }]);

var stopped = await stops.Reader.ReadAsync();
var frame = (await session.StackTraceAsync(stopped.RunId!)).Frames[0];
var scopes = await session.ScopesAsync(stopped.RunId!, frame.Id);
var locals = await session.VariablesAsync(stopped.RunId!, scopes[0].VariablesReference);
var doubled = await session.EvaluateAsync(stopped.RunId!, frame.Id, "order.total * 2");
await session.ControlAsync(stopped.RunId!, DebugAction.StepOver);
```

`DebugAsync` attaches a remote debugger to the project's procedures, on its own connection. Runs that run as you (any
run, for a project owner or an admin) pause at its breakpoints and arrive as `DebugStoppedEvent`; `StackTraceAsync`,
`ScopesAsync`, `VariablesAsync`, `EvaluateAsync` and `SourceAsync` inspect a paused run, and `ControlAsync` continues,
steps or releases it. `PauseAsync` pauses the next run, `ConfigureAsync` changes which kinds of run stop, and disposing
the session detaches it and releases its paused runs. A breakpoint can carry a `Condition`, a `HitCondition` or a
`LogMessage`, which logs a `DebugOutputEvent` instead of stopping.
`SetScriptBreakpointsAsync(script, breakpoints)` sets breakpoints in an ad-hoc script, named by its full source: a
`RunScriptAsync` of exactly that text stops at them, and its frames report the module `main` with the returned
`SourceHash`.

## Shared modules

A shared module is a SimpleJS module an admin saves once and shares with some projects, or with every project; their
scripts import it as `shared/<name>`:

```csharp
await client.SharedModules().SaveAsync(new SharedModuleDefinition("postgres", driverSource) { Projects = ["shop", "billing"] });
foreach (var module in await client.SharedModules().ListAsync("shop"))
{
    Console.WriteLine($"{module.Name} v{module.Version}");
}
```

Saving and deleting are admin only; any user can list the modules shared with the projects they can see.

## Resources

A project's scripts reach its resources with `import resources from "resources"`. A config holds a JSON value, a secret
holds a value the server seals and never returns, and a service is a long-running module whose exported functions
other scripts call:

```csharp
var resources = client.Project("shop").Resources();
await resources.SaveAsync(new ResourceDefinition("featureFlags", ResourceKind.Config) { Value = Document.Of("beta", true) });
await resources.SaveAsync(new ResourceDefinition("stripeKey", ResourceKind.Secret) { Value = stripeKey });
await resources.SaveAsync(new ResourceDefinition("pgPool", ResourceKind.Service)
{
    Source = poolSource,
    Options = new ServiceOptions { CallTimeout = TimeSpan.FromSeconds(5) },
});
foreach (var resource in await resources.ListAsync())
{
    Console.WriteLine($"{resource.Name} ({resource.Kind}) v{resource.Version} {resource.Instance?.State}");
}
```

Saving and deleting need the script permission `Manage`, and listing needs `Read`. `ListAsync(includeValues: true)`
adds each config's value and each service's source; a secret only reports `HasValue`.

## Project quotas

A project can override the server's per-project limits: collections, scripts, stored bytes, services and the rest of
`ProjectQuota`. Set them when creating the project, or later as an admin or one of its owners; a null value puts a
quota back to the server default, and only an admin may go above that default (`403-8`):

```csharp
var shop = client.Project("shop");
await shop.CreateAsync(new Dictionary<ProjectQuota, long> { [ProjectQuota.Services] = 4, [ProjectQuota.DataBytes] = 1L << 30 });
var limits = await shop.SetQuotasAsync(new Dictionary<ProjectQuota, long?>
{
    [ProjectQuota.Services] = 8,
    [ProjectQuota.DataBytes] = null,
});
Console.WriteLine($"services: {limits[ProjectQuota.Services].Limit}");
```

`SetQuotasAsync` answers every quota as it is now in effect. `StatsAsync` reports the same per project under `quotas`,
with what each one currently uses.

## Project files

```csharp
var files = shop.Files();
await files.WriteTextAsync("/public/index.html", "<h1>hi</h1>");
await using (var video = File.OpenRead("intro.mp4"))
{
    await files.UploadAsync("/media/intro.mp4", video);
}
var site = await files.UploadDirectoryAsync("./dist", "/public", new DirectoryUploadOptions { DeleteExtra = true });
Console.WriteLine($"{site.UploadedCount} uploaded, {site.DeletedCount} deleted");
var html = await files.ReadTextAsync("/public/index.html");
await foreach (var entry in files.ListAsync("/media", new FileListOptions { Recursive = true }))
{
    Console.WriteLine($"{entry.Path} {entry.Kind} {entry.SizeBytes}");
}
```

A project also stores a tree of files and directories. `WriteAsync` and `WriteTextAsync` take `FileWriteOptions`
(`Replace`, `Create` or `Append`, and an `IfVersion` check). `UploadAsync` sends a stream of any size in 4 MiB chunks to
a hidden sibling and moves it over the file once complete, and `ReadAsync` and `DownloadAsync` read window by window,
starting over if the file changes in between. `ListAsync` pages through the directory as you enumerate it.
`UploadDirectoryAsync` uploads a local directory file by file, in path order, creating every directory (empty ones
included) and skipping symbolic links to directories and anything that is neither a file nor a directory; with
`DeleteExtra` it then deletes the remote files and directories the local directory does not have.

A static mount serves a directory over the server's HTTP port, at `/{project}{pathPrefix}`:

```csharp
await shop.StaticMounts().SaveAsync(new StaticMountDefinition("site", "/", "/public") { FallbackFile = "index.html" });
foreach (var mount in await shop.StaticMounts().ListAsync())
{
    Console.WriteLine($"{mount.Name} {mount.Url}");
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

```csharp
var client = await MppClient.ConnectAsync(new ClientSettings
{
    Hosts = [new ServerAddress("db.example.com", 8989)],
    Tls = new TlsSettings { TrustedCertificates = TlsSettings.LoadPkcs12("mpp.p12", keystorePassword) },
});
```

`new TlsSettings()` uses the operating system's trust store, and `Insecure = true` trusts any certificate, only for
development.

## API reference

The API docs are in [`apidocs/`](apidocs) and in `Mpp.Client.xml`, which ships in the package, so your IDE shows
them on hover.

## Building

```bash
dotnet build Mpp.slnx -c Release
dotnet test tests/Mpp.Client.Tests -c Release /p:CollectCoverage=true /p:Threshold=95 /p:ThresholdType=line
dotnet format Mpp.slnx --verify-no-changes
dotnet pack src/Mpp.Client -c Release -o artifacts && dotnet run --project consumers/Console
mvn package -DskipTests        # at the repository root, the server jar the integration tests use
MPP_JAR=$PWD/../../target/mpp.jar dotnet test tests/Mpp.Client.IntegrationTests -c Release
```

## Releasing

Push a `dotnet-client-vX.Y.Z` tag. The release workflow tests the client and publishes it to nuget.org.
