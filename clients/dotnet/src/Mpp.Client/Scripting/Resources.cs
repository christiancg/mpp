using System.Collections.Generic;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using Mpp.Client.Internal;
using Mpp.Client.Protocol;

namespace Mpp.Client.Scripting;

public sealed class Resources
{
    private readonly ClientContext _context;
    private readonly string _project;

    internal Resources(ClientContext context, string project)
    {
        _context = context;
        _project = project;
    }

    public async Task<ResourceSaved> SaveAsync(ResourceDefinition definition, CancellationToken ct = default)
    {
        var reply = await _context.Channel
            .SendAsync(Operation.SaveResource, ScriptRequestEncoder.SaveResource(_project, definition, _context.TemporalZone), ct)
            .ConfigureAwait(false);
        return new ResourceSaved(ResponseDecoder.WholeOf(reply["version"]) ?? 0);
    }

    public async Task DeleteAsync(string name, CancellationToken ct = default) =>
        await _context.Channel.SendAsync(Operation.DeleteResource, ScriptRequestEncoder.DeleteResource(_project, name), ct)
            .ConfigureAwait(false);

    public async Task<IReadOnlyList<ResourceInfo>> ListAsync(
        IEnumerable<string>? names = null,
        bool includeValues = false,
        CancellationToken ct = default)
    {
        var reply = await _context.Channel
            .SendAsync(Operation.ListResources, ScriptRequestEncoder.ListResources(_project, names, includeValues), ct)
            .ConfigureAwait(false);
        return [.. ResponseDecoder.Documents(reply, "resources").Select(Descriptors.Resource)];
    }
}
