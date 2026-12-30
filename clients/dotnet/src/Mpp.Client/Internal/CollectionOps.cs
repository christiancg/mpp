using System;
using System.Collections.Generic;
using System.Collections.Immutable;
using System.Linq;
using System.Linq.Expressions;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Threading;
using System.Threading.Tasks;
using Mpp.Client.Errors;
using Mpp.Client.Internal.Linq;
using Mpp.Client.Protocol;
using Mpp.Client.Query;

namespace Mpp.Client.Internal;

internal sealed class CollectionOps<T> : IQueryTarget<T>
{
    public CollectionOps(ClientContext context, string project, string collection, IDocumentCodec<T> codec)
    {
        Context = context;
        Project = Names.Project(project);
        Collection = Names.Collection(collection);
        Codec = codec;
    }

    public ClientContext Context { get; }

    public string Project { get; }

    public string Collection { get; }

    public IDocumentCodec<T> Codec { get; }

    public T DecodeRow(Document row) => Codec.Decode(row);

    public async Task<SaveResult> SaveAsync(T value, CancellationToken ct)
    {
        var reply = await SendAsync(Operation.Save, RequestEncoder.Save(Project, Collection, Encode(value)), ct)
            .ConfigureAwait(false);
        return new SaveResult(ResponseDecoder.TextOf(reply["_id"]), ResponseDecoder.BooleanOf(reply["inserted"], false));
    }

    public async Task<SaveResult> InsertAsync(T value, CancellationToken ct)
    {
        var reply = await SendAsync(Operation.Save, RequestEncoder.Insert(Project, Collection, Encode(value)), ct)
            .ConfigureAwait(false);
        return new SaveResult(ResponseDecoder.TextOf(reply["_id"]), ResponseDecoder.BooleanOf(reply["inserted"], false));
    }

    public Task<BulkSaveResult> BulkSaveAsync(IEnumerable<T> values, CancellationToken ct) =>
        SendBulkAsync(RequestEncoder.BulkSave(Project, Collection, values.Select(Encode)), ct);

    public Task<BulkSaveResult> BulkInsertAsync(IEnumerable<T> values, CancellationToken ct) =>
        SendBulkAsync(RequestEncoder.BulkInsert(Project, Collection, values.Select(Encode)), ct);

    private async Task<BulkSaveResult> SendBulkAsync(JsonObject request, CancellationToken ct)
    {
        var reply = await SendAsync(Operation.BulkSave, request, ct).ConfigureAwait(false);
        return new BulkSaveResult(ResponseDecoder.Strings(reply["insertedIds"]), ResponseDecoder.Strings(reply["updatedIds"]));
    }

    public async Task<T?> FindByIdAsync(string id, bool dirtyRead, CancellationToken ct)
    {
        var request = RequestEncoder.FindById(Project, Collection, Names.DocumentId(id), dirtyRead);
        try
        {
            var found = ResponseDecoder.DocumentOf(await SendAsync(Operation.FindById, request, ct).ConfigureAwait(false), "document");
            return found is null ? default : Codec.Decode(found);
        }
        catch (NotFoundException error) when (error.HasCode(ErrorCode.DocumentNotFound))
        {
            return default;
        }
    }

    public async Task DeleteAsync(string id, CancellationToken ct) =>
        await SendAsync(Operation.Delete, RequestEncoder.Delete(Project, Collection, Names.DocumentId(id)), ct)
            .ConfigureAwait(false);

    public async Task<long> DeleteWhereAsync(Filter condition, CancellationToken ct)
    {
        ArgumentNullException.ThrowIfNull(condition);
        var reply = await SendAsync(Operation.Delete, Context.Encoder.DeleteWhere(Project, Collection, condition), ct)
            .ConfigureAwait(false);
        return ResponseDecoder.WholeOf(reply["deletedCount"]) ?? 0;
    }

    public Task<long> DeleteWhereAsync(Expression<Func<T, bool>> predicate, CancellationToken ct)
    {
        ArgumentNullException.ThrowIfNull(predicate);
        return DeleteWhereAsync(EntityPredicate.Translate(predicate, Context.Json), ct);
    }

    public async Task<long> UpdateWhereAsync(Filter condition, object fields, CancellationToken ct)
    {
        ArgumentNullException.ThrowIfNull(condition);
        ArgumentNullException.ThrowIfNull(fields);
        var request = Context.Encoder.SaveWhere(Project, Collection, condition, EncodeFields(fields));
        var reply = await SendAsync(Operation.Save, request, ct).ConfigureAwait(false);
        return ResponseDecoder.WholeOf(reply["updatedCount"]) ?? 0;
    }

    public Task<long> UpdateWhereAsync(Expression<Func<T, bool>> predicate, object fields, CancellationToken ct)
    {
        ArgumentNullException.ThrowIfNull(predicate);
        return UpdateWhereAsync(EntityPredicate.Translate(predicate, Context.Json), fields, ct);
    }

    public async Task<long> UpdateAsync(Filter condition, Update changes, CancellationToken ct)
    {
        ArgumentNullException.ThrowIfNull(condition);
        var request = Context.Encoder.UpdateWhere(Project, Collection, condition, Changing(changes), Context.Json);
        var reply = await SendAsync(Operation.Save, request, ct).ConfigureAwait(false);
        return ResponseDecoder.WholeOf(reply["updatedCount"]) ?? 0;
    }

    public Task<long> UpdateAsync(Expression<Func<T, bool>> predicate, Update changes, CancellationToken ct)
    {
        ArgumentNullException.ThrowIfNull(predicate);
        return UpdateAsync(EntityPredicate.Translate(predicate, Context.Json), changes, ct);
    }

    public async Task UpdateByIdAsync(string id, Update changes, CancellationToken ct)
    {
        var request = Context.Encoder.UpdateById(Project, Collection, Names.DocumentId(id), Changing(changes), Context.Json);
        await SendAsync(Operation.Save, request, ct).ConfigureAwait(false);
    }

    public async Task<IReadOnlyList<Document>> AggregateAsync(ImmutableArray<PipelineStep> steps, bool dirtyRead, CancellationToken ct)
    {
        var request = Context.Encoder.Aggregate(Project, Collection, steps, dirtyRead, false);
        try
        {
            return ResponseDecoder.Documents(await SendAsync(Operation.Aggregate, request, ct).ConfigureAwait(false), "results");
        }
        catch (NotFoundException error) when (error.HasCode(ErrorCode.NoResults))
        {
            return [];
        }
    }

    public async Task<AnalyzeResult> AnalyzeAsync(ImmutableArray<PipelineStep> steps, bool dirtyRead, CancellationToken ct)
    {
        var reply = await SendAsync(Operation.Aggregate, Context.Encoder.Aggregate(Project, Collection, steps, dirtyRead, true), ct)
            .ConfigureAwait(false);
        return new AnalyzeResult(
            ResponseDecoder.Documents(reply, "results"),
            ResponseDecoder.DocumentOf(reply, "analyzeResult") ?? Document.Empty);
    }

    public Task<JsonObject> SendAsync(Operation operation, JsonObject request, CancellationToken ct) =>
        Context.Channel.SendAsync(operation, request, ct);

    private static Update Changing(Update changes)
    {
        ArgumentNullException.ThrowIfNull(changes);
        return changes.IsEmpty ? throw new ArgumentException("an update needs at least one change", nameof(changes)) : changes;
    }

    private JsonObject Encode(T value)
    {
        var encoded = RequestEncoder.Document(Codec.Encode(value));
        if (encoded[Document.IdField] is { } id)
        {
            Names.DocumentId(ResponseDecoder.TextOf(id));
        }
        return encoded;
    }

    private JsonObject EncodeFields(object fields)
    {
        if (fields is Document document)
        {
            return RequestEncoder.Document(document);
        }
        JsonNode? node;
        try
        {
            node = JsonSerializer.SerializeToNode(fields, fields.GetType(), Context.Json);
        }
        catch (JsonException error)
        {
            throw new MappingException($"the fields do not map to a document: {error.Message}", error);
        }
        if (node is not JsonObject encoded)
        {
            throw new MappingException($"the fields, a {fields.GetType().Name}, do not map to a JSON object");
        }
        NumberGuard.CheckTree(encoded, string.Empty);
        return encoded;
    }
}
