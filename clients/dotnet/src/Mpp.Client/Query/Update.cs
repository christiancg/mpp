using System;
using System.Collections.Immutable;

namespace Mpp.Client.Query;

public sealed class Update
{
    private Update(ImmutableArray<FieldChange> changes, ImmutableArray<string> removals)
    {
        Changes = changes;
        Removals = removals;
    }

    public static Update Empty { get; } = new([], []);

    internal ImmutableArray<FieldChange> Changes { get; }

    internal ImmutableArray<string> Removals { get; }

    internal bool IsEmpty => Changes.IsEmpty && Removals.IsEmpty;

    public Update Set(string field, object? value)
    {
        var name = Checks.Text(field, nameof(field));
        return value is MidOperation operation ? Then(new ComputeChange(name, operation)) : Then(new ValueChange(name, value));
    }

    public Update Copy(string field, string fromField) =>
        Then(new CopyChange(Checks.Text(field, nameof(field)), Checks.Text(fromField, nameof(fromField))));

    public Update Increment(string field, double by)
    {
        var name = Checks.Text(field, nameof(field));
        return Then(new ComputeChange(name, MidOps.Sum(name, by)));
    }

    public Update Unset(params string[] fields)
    {
        ArgumentNullException.ThrowIfNull(fields);
        if (fields.Length == 0)
        {
            throw new ArgumentException("Unset needs at least one field", nameof(fields));
        }
        foreach (var field in fields)
        {
            Checks.Text(field, nameof(fields));
        }
        return new Update(Changes, Removals.AddRange(fields));
    }

    private Update Then(FieldChange change) => new(Changes.Add(change), Removals);
}
