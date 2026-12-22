using System;
using System.Collections.Generic;
using System.Collections.Immutable;
using System.Linq;
using System.Text.Json;
using System.Text.Json.Nodes;
using Mpp.Client.Query;

namespace Mpp.Client.Internal;

internal sealed class RequestEncoder(TimeZoneInfo? temporalZone)
{
    public PipelineEncoder Pipeline { get; } = new(temporalZone);

    public TimeZoneInfo? TemporalZone { get; } = temporalZone;

    public static JsonObject Request(string type, string? project = null, string? collection = null)
    {
        var frame = new JsonObject { ["type"] = type };
        if (project is not null)
        {
            frame["projectName"] = project;
        }
        if (collection is not null)
        {
            frame["collectionName"] = collection;
        }
        return frame;
    }

    public static JsonArray Strings(IEnumerable<string> values) => [.. values.Select(value => (JsonNode)value)];

    public static JsonObject Document(Document document) => (JsonObject)document.Node.DeepClone();

    public static JsonObject Authenticate(string username, string password)
    {
        var frame = Request("AUTHENTICATE");
        frame["username"] = username;
        frame["password"] = password;
        return frame;
    }

    public static JsonObject Save(string project, string collection, JsonObject document) =>
        With(Request("SAVE", project, collection), "object", document);

    public static JsonObject Insert(string project, string collection, JsonObject document) =>
        With(With(Request("SAVE", project, collection), "failOnUpdate", true), "object", document);

    public JsonObject SaveWhere(string project, string collection, Filter condition, JsonObject patch) =>
        With(With(Request("SAVE", project, collection), "condition", Pipeline.Filter(condition)), "object", patch);

    public JsonObject UpdateWhere(string project, string collection, Filter condition, Update changes, JsonSerializerOptions json) =>
        WithChanges(With(Request("SAVE", project, collection), "condition", Pipeline.Filter(condition)), changes, json);

    public JsonObject UpdateById(string project, string collection, string id, Update changes, JsonSerializerOptions json) =>
        WithChanges(With(Request("SAVE", project, collection), "_id", id), changes, json);

    public static JsonObject BulkSave(string project, string collection, IEnumerable<JsonObject> documents) =>
        With(Request("BULK_SAVE", project, collection), "objects", new JsonArray([.. documents]));

    public static JsonObject BulkInsert(string project, string collection, IEnumerable<JsonObject> documents) =>
        With(BulkSave(project, collection, documents), "failOnUpdate", true);

    public static JsonObject FindById(string project, string collection, string id, bool dirtyRead) =>
        Dirty(With(Request("FIND_BY_ID", project, collection), "_id", id), dirtyRead);

    public static JsonObject Delete(string project, string collection, string id) =>
        With(Request("DELETE", project, collection), "_id", id);

    public JsonObject DeleteWhere(string project, string collection, Filter condition) =>
        With(Request("DELETE", project, collection), "condition", Pipeline.Filter(condition));

    public JsonObject Aggregate(string project, string collection, ImmutableArray<PipelineStep> steps, bool dirtyRead, bool analyze)
    {
        var frame = With(Request("AGGREGATE", project, collection), "aggregationSteps", Pipeline.Steps(steps));
        if (analyze)
        {
            frame["analyze"] = true;
        }
        return Dirty(frame, dirtyRead);
    }

    public JsonObject Listen(string project, string collection, ImmutableArray<PipelineStep> steps) =>
        With(Request("LISTEN", project, collection), "aggregationSteps", Pipeline.Steps(steps));

    public static JsonObject StopListen(string listenId) => With(Request("STOP_LISTEN"), "listenId", listenId);

    public static JsonObject CreateIndex(string project, string collection, IReadOnlyList<string> fields)
    {
        var frame = Request("CREATE_INDEX", project, collection);
        return fields.Count == 1 ? With(frame, "fieldName", fields[0]) : With(frame, "fieldNames", Strings(fields));
    }

    public static JsonObject CreateUniqueIndex(string project, string collection, string indexName) =>
        With(CreateIndex(project, collection, [indexName]), "unique", true);

    public static JsonObject CreateTextIndex(string project, string collection, string field) =>
        With(CreateIndex(project, collection, [field]), "text", true);

    public static JsonObject DropIndex(string project, string collection, string field) =>
        With(Request("DROP_INDEX", project, collection), "fieldName", field);

    public static JsonObject Reindex(string project, string collection, IReadOnlyList<string> fields)
    {
        var frame = Request("REINDEX", project, collection);
        return fields.Count == 0 ? frame : With(frame, "fieldNames", Strings(fields));
    }

    public static JsonObject DropTextIndex(string project, string collection, string field) =>
        With(DropIndex(project, collection, field), "text", true);

    public static JsonObject ReindexPrimaryKey(string project, string collection) =>
        With(Request("REINDEX", project, collection), "primaryKey", true);

    public static JsonObject SaveSchema(string project, string collection, JsonObject schema) =>
        With(Request("SAVE_SCHEMA", project, collection), "schema", schema);

    public static JsonObject SetProjectOwners(string project, IEnumerable<string> owners) =>
        With(Request("SET_PROJECT_OWNERS", project), "owners", Strings(owners));

    public static JsonObject CreateProject(string project, IReadOnlyDictionary<ProjectQuota, long> quotas)
    {
        var frame = Request("CREATE_PROJECT", project);
        return quotas.Count == 0 ? frame : With(frame, "quotas", Quotas(quotas.Select(entry => (entry.Key, (long?)entry.Value))));
    }

    public static JsonObject SetProjectQuotas(string project, IReadOnlyDictionary<ProjectQuota, long?> quotas)
    {
        if (quotas.Count == 0)
        {
            throw new ArgumentException("name at least one quota", nameof(quotas));
        }
        return With(Request("SET_PROJECT_QUOTAS", project), "quotas", Quotas(quotas.Select(entry => (entry.Key, entry.Value))));
    }

    public static JsonObject With(JsonObject frame, string field, JsonNode? value)
    {
        frame[field] = value;
        return frame;
    }

    private static JsonObject Quotas(IEnumerable<(ProjectQuota Quota, long? Value)> quotas)
    {
        var encoded = new JsonObject();
        foreach (var (quota, value) in quotas)
        {
            if (value < 0)
            {
                throw new ArgumentOutOfRangeException(nameof(quotas), value, $"the {quota} quota must not be negative");
            }
            encoded[WireNames.Of(quota)] = value;
        }
        return encoded;
    }

    private JsonObject WithChanges(JsonObject frame, Update changes, JsonSerializerOptions json)
    {
        if (!changes.Changes.IsEmpty)
        {
            frame["set"] = new JsonArray([.. changes.Changes.Select(change => Change(change, json))]);
        }
        return changes.Removals.IsEmpty ? frame : With(frame, "unset", Strings(changes.Removals));
    }

    private JsonObject Change(FieldChange change, JsonSerializerOptions json)
    {
        var encoded = new JsonObject { ["fieldName"] = change.Field };
        return change switch
        {
            ValueChange set => With(encoded, "value", DocumentValues.EncodeMapped(set.Value, set.Field, json)),
            CopyChange copy => With(encoded, "fromField", copy.FromField),
            ComputeChange compute => With(encoded, "operator", Pipeline.MidOperation(compute.Operation)),
            _ => throw new ArgumentException($"unknown change {change.GetType().Name}", nameof(change)),
        };
    }

    private static JsonObject Dirty(JsonObject frame, bool dirtyRead) => dirtyRead ? With(frame, "dirtyRead", true) : frame;
}
