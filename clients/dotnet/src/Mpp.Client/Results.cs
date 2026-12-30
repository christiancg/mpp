using System.Collections.Generic;

namespace Mpp.Client;

public sealed record SaveResult(string? Id, bool Inserted);

public sealed record BulkSaveResult(IReadOnlyList<string> InsertedIds, IReadOnlyList<string> UpdatedIds);

public sealed record ReindexResult(IReadOnlyList<string> RebuiltFields, long? PrimaryKeyEntryCount, long? UnversionedEntryCount);

public sealed record ScriptResult(object? Value, IReadOnlyList<string> Logs, bool LogsTruncated, string? RunId);

public sealed record AnalyzeResult(IReadOnlyList<Document> Results, Document Analysis);
