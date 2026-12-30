using Mpp.Client.Internal;

namespace Mpp.Client.Admin;

public sealed class Admin
{
    private readonly ClientContext _context;

    internal Admin(ClientContext context)
    {
        _context = context;
    }

    public Users Users() => new(_context);

    public DistributedTransactions Transactions() => new(_context);

    public ScriptRuns ScriptRuns() => new(_context);

    public TriggerRuns TriggerRuns() => new(_context);
}
