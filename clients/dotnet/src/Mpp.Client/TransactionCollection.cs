using System;
using System.Collections.Generic;
using System.Diagnostics.CodeAnalysis;
using System.Linq;
using System.Linq.Expressions;
using System.Threading;
using System.Threading.Tasks;
using Mpp.Client.Internal;
using Mpp.Client.Linq;
using Mpp.Client.Query;

namespace Mpp.Client;

[SuppressMessage("Naming", "CA1711")]
public sealed class TransactionCollection<T>
{
    internal TransactionCollection(CollectionOps<T> ops)
    {
        Ops = ops;
    }

    public string ProjectName => Ops.Project;

    public string Name => Ops.Collection;

    internal CollectionOps<T> Ops { get; }

    public Task<SaveResult> SaveAsync(T value, CancellationToken ct = default) => Ops.SaveAsync(value, ct);

    public Task<SaveResult> InsertAsync(T value, CancellationToken ct = default) => Ops.InsertAsync(value, ct);

    public Task<BulkSaveResult> BulkSaveAsync(IEnumerable<T> values, CancellationToken ct = default)
    {
        ArgumentNullException.ThrowIfNull(values);
        return Ops.BulkSaveAsync(values, ct);
    }

    public Task<BulkSaveResult> BulkInsertAsync(IEnumerable<T> values, CancellationToken ct = default)
    {
        ArgumentNullException.ThrowIfNull(values);
        return Ops.BulkInsertAsync(values, ct);
    }

    public Task<T?> FindByIdAsync(string id, CancellationToken ct = default) => Ops.FindByIdAsync(id, false, ct);

    public Task DeleteAsync(string id, CancellationToken ct = default) => Ops.DeleteAsync(id, ct);

    public Task<long> DeleteWhereAsync(Filter condition, CancellationToken ct = default) => Ops.DeleteWhereAsync(condition, ct);

    public Task<long> DeleteWhereAsync(Expression<Func<T, bool>> predicate, CancellationToken ct = default) =>
        Ops.DeleteWhereAsync(predicate, ct);

    public Task<long> UpdateWhereAsync(Filter condition, object fields, CancellationToken ct = default) =>
        Ops.UpdateWhereAsync(condition, fields, ct);

    public Task<long> UpdateWhereAsync(Expression<Func<T, bool>> predicate, object fields, CancellationToken ct = default) =>
        Ops.UpdateWhereAsync(predicate, fields, ct);

    public Task<long> UpdateAsync(Filter condition, Update changes, CancellationToken ct = default) =>
        Ops.UpdateAsync(condition, changes, ct);

    public Task<long> UpdateAsync(Expression<Func<T, bool>> predicate, Update changes, CancellationToken ct = default) =>
        Ops.UpdateAsync(predicate, changes, ct);

    public Task UpdateByIdAsync(string id, Update changes, CancellationToken ct = default) => Ops.UpdateByIdAsync(id, changes, ct);

    public Query<T> Query() => new(Ops, [], false);

    public IQueryable<T> AsQueryable() => MppQueryable<T>.Over(Ops);
}
