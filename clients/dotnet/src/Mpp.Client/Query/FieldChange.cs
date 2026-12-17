namespace Mpp.Client.Query;

internal abstract record FieldChange(string Field);

internal sealed record ValueChange(string Field, object? Value) : FieldChange(Field);

internal sealed record CopyChange(string Field, string FromField) : FieldChange(Field);

internal sealed record ComputeChange(string Field, MidOperation Operation) : FieldChange(Field);
