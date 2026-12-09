using System.Collections.Generic;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using Mpp.Client.Internal;
using Mpp.Client.Protocol;

namespace Mpp.Client.Scripting;

public sealed class SharedModules
{
    private readonly ClientContext _context;

    internal SharedModules(ClientContext context)
    {
        _context = context;
    }

    public async Task<SharedModuleSaved> SaveAsync(SharedModuleDefinition definition, CancellationToken ct = default)
    {
        var reply = await _context.Channel
            .SendAsync(Operation.SaveSharedModule, ScriptRequestEncoder.SaveSharedModule(definition), ct)
            .ConfigureAwait(false);
        return new SharedModuleSaved(ResponseDecoder.WholeOf(reply["version"]) ?? 0);
    }

    public async Task DeleteAsync(string name, CancellationToken ct = default) =>
        await _context.Channel.SendAsync(Operation.DeleteSharedModule, ScriptRequestEncoder.DeleteSharedModule(name), ct)
            .ConfigureAwait(false);

    public async Task<IReadOnlyList<SharedModuleInfo>> ListAsync(
        string? project = null,
        bool includeSource = false,
        CancellationToken ct = default)
    {
        var reply = await _context.Channel
            .SendAsync(Operation.ListSharedModules, ScriptRequestEncoder.ListSharedModules(project, includeSource), ct)
            .ConfigureAwait(false);
        return [.. ResponseDecoder.Documents(reply, "sharedModules").Select(Descriptors.SharedModule)];
    }
}
