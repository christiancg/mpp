using System;
using System.Collections.Generic;
using System.Linq;
using System.Text.Json.Nodes;
using Mpp.Client.Admin;
using Mpp.Client.Files;
using Mpp.Client.Scripting;

namespace Mpp.Client.Internal;

internal static class Descriptors
{
    public static ProcedureInfo Procedure(Document row) => new(
        Text(row, "name"),
        Whole(row, "version"),
        row.GetBoolean("enabled") ?? true,
        row.GetString("description"),
        row.GetString("source"),
        row);

    public static TriggerInfo Trigger(Document row) => new(
        Text(row, "name"),
        row.GetString("collection"),
        List(row, "events"),
        Text(row, "procedureName"),
        row.GetString("timing") ?? "AFTER",
        row.GetString("mode") ?? "DOCUMENT",
        Whole(row, "timeoutMs"),
        row.GetBoolean("enabled") ?? true,
        Whole(row, "version"),
        row.GetString("definer"),
        row);

    public static ScheduleInfo Schedule(Document row) => new(
        Text(row, "name"),
        Text(row, "procedureName"),
        row.GetString("cron"),
        row.GetDouble("intervalMs") is { } interval ? (long)interval : null,
        row.GetBoolean("enabled") ?? true,
        Whole(row, "version"),
        row.GetString("definer"),
        row.GetDouble("nextRunAt") is { } next ? DateTimeOffset.FromUnixTimeMilliseconds((long)next) : null,
        row);

    public static EntrypointInfo Entrypoint(Document row) => new(
        Text(row, "name"),
        Text(row, "method"),
        Text(row, "path"),
        Text(row, "url"),
        Text(row, "procedureName"),
        Whole(row, "timeoutMs"),
        row.GetBoolean("enabled") ?? true,
        row.GetBoolean("live") ?? false,
        Whole(row, "version"),
        row.GetString("definer"),
        row.GetString("description"),
        row.GetString("disabledReason"),
        row);

    public static MiddlewareInfo Middleware(Document row) => new(
        Text(row, "name"),
        Text(row, "phase"),
        (int)Whole(row, "order"),
        row.GetDocument("match") is { } match ? Match(match) : null,
        Text(row, "procedureName"),
        Whole(row, "timeoutMs"),
        row.GetBoolean("enabled") ?? true,
        Whole(row, "version"),
        row.GetString("definer"),
        row.GetString("description"),
        row.GetString("disabledReason"),
        row);

    public static StaticMountInfo StaticMount(Document row) => new(
        Text(row, "name"),
        Text(row, "pathPrefix"),
        Text(row, "directory"),
        row.GetString("indexFile"),
        row.GetString("fallbackFile"),
        Text(row, "cacheControl"),
        row.GetBoolean("serveHidden") ?? false,
        row.GetBoolean("enabled") ?? true,
        Whole(row, "version"),
        Text(row, "url"),
        row.GetString("definer"),
        row.GetString("description"),
        DateTimeOffset.FromUnixTimeMilliseconds(Whole(row, "createdAt")),
        DateTimeOffset.FromUnixTimeMilliseconds(Whole(row, "updatedAt")),
        row.GetString("updatedBy"),
        row.GetString("disabledReason"),
        row);

    public static SharedModuleInfo SharedModule(Document row) => new(
        Text(row, "name"),
        row.GetString("description"),
        row.GetBoolean("allProjects") ?? false,
        List(row, "projects"),
        Whole(row, "version"),
        row.GetBoolean("enabled") ?? true,
        row.GetString("sourceHash"),
        row.GetString("source"),
        DateTimeOffset.FromUnixTimeMilliseconds(Whole(row, "createdAt")),
        DateTimeOffset.FromUnixTimeMilliseconds(Whole(row, "updatedAt")),
        row.GetString("updatedBy"),
        row);

    public static ResourceInfo Resource(Document row) => new(
        Text(row, "name"),
        Text(row, "kind"),
        row.GetString("description"),
        row.GetBoolean("enabled") ?? true,
        Whole(row, "version"),
        DateTimeOffset.FromUnixTimeMilliseconds(Whole(row, "createdAt")),
        DateTimeOffset.FromUnixTimeMilliseconds(Whole(row, "updatedAt")),
        row.GetString("updatedBy"),
        row.GetString("disabledReason"),
        row.Get("value"),
        row.GetBoolean("hasValue") ?? false,
        row.GetString("source"),
        row.GetDocument("options") is { } options ? Options(options) : null,
        List(row, "exports"),
        row.GetString("definer"),
        row.GetDocument("instance") is { } instance ? Instance(instance) : null,
        row);

    public static UserInfo User(Document row) => new(
        Text(row, "_id"),
        row.GetBoolean("admin") ?? false,
        List(row, "globalPermissions"),
        row.GetDocument("projectPermissions") ?? Document.Empty,
        row.GetDocument("collectionPermissions") ?? Document.Empty,
        row.GetDocument("scriptPermissions") ?? Document.Empty,
        List(row, "ownedProjects"),
        row);

    public static TransactionInfo Transaction(Document row) => new(
        Text(row, "transactionId"),
        row.GetString("coordinator"),
        row.GetBoolean("coordinatorReachable") ?? false,
        List(row, "participants"),
        Whole(row, "ageMs"),
        row);

    public static ScriptRun ScriptRun(Document row) => new(
        Text(row, "runId"),
        row.GetString("nodeId"),
        Text(row, "kind"),
        row.GetString("project"),
        row.GetString("name"),
        row.GetString("username"),
        Whole(row, "ageMs"),
        row);

    public static TriggerRun TriggerRun(Document row) => new(
        Text(row, "triggerRunId"),
        Text(row, "status"),
        row.GetString("project"),
        row.GetString("collection"),
        row.GetString("triggerName"),
        row.GetString("procedureName"),
        row.GetString("event"),
        Whole(row, "attempts"),
        row.GetString("lastError"),
        row);

    public static ServerInfo Server(Document row) => new(row.GetString("state"), row.GetString("version"), row);

    public static ScriptResult ScriptResult(JsonObject reply) => new(
        reply.TryGetPropertyValue("result", out var result) ? DocumentValues.Decode(result) : null,
        ResponseDecoder.Strings(reply["logs"]),
        ResponseDecoder.BooleanOf(reply["logsTruncated"], false),
        ResponseDecoder.TextOf(reply["runId"]));

    private static MiddlewareMatch Match(Document match) => new()
    {
        Methods = Known<EntrypointMethod>(match, "methods"),
        PathPrefix = match.GetString("pathPrefix"),
        Entrypoints = OptionalList(match, "entrypoints"),
        Targets = Known<MiddlewareTarget>(match, "targets"),
        Exclude = match.Node["exclude"] is JsonArray rules ? [.. rules.OfType<JsonObject>().Select(rule => Criteria(Document.Wrap(rule)))] : null,
    };

    private static MiddlewareCriteria Criteria(Document criteria) => new()
    {
        Methods = Known<EntrypointMethod>(criteria, "methods"),
        PathPrefix = criteria.GetString("pathPrefix"),
        Entrypoints = OptionalList(criteria, "entrypoints"),
        Targets = Known<MiddlewareTarget>(criteria, "targets"),
    };

    private static IReadOnlyList<TEnum>? Known<TEnum>(Document row, string field)
        where TEnum : struct, Enum =>
        OptionalList(row, field) is { } names
            ? [.. Enum.GetValues<TEnum>().Where(value => names.Contains(WireNames.Upper(value.ToString())))]
            : null;

    private static IReadOnlyList<string>? OptionalList(Document row, string field) => row.Node[field] is JsonArray ? List(row, field) : null;

    private static ServiceOptions Options(Document options) => new()
    {
        IdleTimeout = Millis(options, "idleTimeoutMs"),
        CallTimeout = Millis(options, "callTimeoutMs"),
        MaxPendingCalls = options.GetDouble("maxPendingCalls") is { } pending ? (int)pending : null,
    };

    private static ServiceInstanceInfo Instance(Document instance) => new(
        Text(instance, "state"),
        instance.GetDouble("startedAt") is { } started ? DateTimeOffset.FromUnixTimeMilliseconds((long)started) : null,
        (int)Whole(instance, "pendingCallCount"),
        instance.GetString("lastError"));

    private static TimeSpan? Millis(Document row, string field) => row.GetDouble(field) is { } millis ? TimeSpan.FromMilliseconds(millis) : null;

    private static string Text(Document row, string field) => row.GetString(field) ?? string.Empty;

    private static long Whole(Document row, string field) => row.GetDouble(field) is { } number ? (long)number : 0;

    private static IReadOnlyList<string> List(Document row, string field) =>
        row.Node[field] is JsonArray array ? [.. array.Select(item => ResponseDecoder.TextOf(item) ?? "null")] : [];
}
