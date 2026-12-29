using System.Collections.Generic;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using Mpp.Client.Internal;
using Mpp.Client.Protocol;

namespace Mpp.Client.Files;

public sealed class StaticMounts
{
    private readonly ClientContext _context;
    private readonly string _project;

    internal StaticMounts(ClientContext context, string project)
    {
        _context = context;
        _project = project;
    }

    public async Task<StaticMountSaved> SaveAsync(StaticMountDefinition definition, CancellationToken ct = default)
    {
        var reply = await _context.Channel
            .SendAsync(Operation.SaveStaticMount, FileRequestEncoder.SaveMount(_project, definition), ct)
            .ConfigureAwait(false);
        return new StaticMountSaved(ResponseDecoder.WholeOf(reply["version"]) ?? 0);
    }

    public async Task DeleteAsync(string name, CancellationToken ct = default) =>
        await _context.Channel.SendAsync(Operation.DeleteStaticMount, FileRequestEncoder.DeleteMount(_project, name), ct)
            .ConfigureAwait(false);

    public async Task<IReadOnlyList<StaticMountInfo>> ListAsync(CancellationToken ct = default)
    {
        var reply = await _context.Channel
            .SendAsync(Operation.ListStaticMounts, FileRequestEncoder.ListMounts(_project), ct)
            .ConfigureAwait(false);
        return [.. ResponseDecoder.Documents(reply, "staticMounts").Select(Descriptors.StaticMount)];
    }
}
