using System.Collections.Generic;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using Mpp.Client.Internal;
using Mpp.Client.Protocol;

namespace Mpp.Client.Admin;

public sealed class ScriptRuns
{
    private readonly ClientContext _context;

    internal ScriptRuns(ClientContext context)
    {
        _context = context;
    }

    public async Task<IReadOnlyList<ScriptRun>> ListAsync(CancellationToken ct = default)
    {
        var reply = await _context.Channel.SendAsync(Operation.ListScriptRuns, RequestEncoder.Request("LIST_SCRIPT_RUNS"), ct)
            .ConfigureAwait(false);
        return [.. ResponseDecoder.Documents(reply, "runs").Select(Descriptors.ScriptRun)];
    }

    public async Task<bool> CancelAsync(string runId, CancellationToken ct = default)
    {
        var reply = await _context.Channel.SendAsync(Operation.CancelScriptRun, ScriptRequestEncoder.CancelScriptRun(runId), ct)
            .ConfigureAwait(false);
        return ResponseDecoder.BooleanOf(reply["cancelled"], false);
    }

    public async Task<long> CloseLiveStreamsAsync(CancellationToken ct = default)
    {
        var reply = await _context.Channel
            .SendAsync(Operation.CloseLiveStreams, ScriptRequestEncoder.CloseLiveStreams(null, null), ct)
            .ConfigureAwait(false);
        return ResponseDecoder.WholeOf(reply["closedCount"]) ?? 0;
    }
}
