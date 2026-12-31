using System;
using System.Collections.Generic;
using System.Text.Json.Nodes;
using System.Threading;
using System.Threading.Tasks;
using Mpp.Client.Errors;
using Mpp.Client.Internal;
using Mpp.Client.Protocol;

namespace Mpp.Client.Debugging;

public sealed class DebugSession : IAsyncDisposable
{
    private readonly IRequestChannel _channel;
    private readonly DebugOptions _options;
    private readonly Func<Task> _close;
    private IReadOnlyList<string> _nodeIds;
    private int _ended;

    internal DebugSession(IRequestChannel channel, string id, IReadOnlyList<string> nodeIds, DebugOptions options, Func<Task> close)
    {
        _channel = channel;
        _options = options;
        _close = close;
        _nodeIds = nodeIds;
        Id = id;
    }

    public string Id { get; }

    public IReadOnlyList<string> NodeIds => Volatile.Read(ref _nodeIds);

    public bool IsActive => Volatile.Read(ref _ended) == 0;

    public async Task<IReadOnlyList<string>> ConfigureAsync(
        IReadOnlyList<DebugRunKind>? kinds = null,
        bool? pauseOnThrow = null,
        CancellationToken ct = default)
    {
        var reply = await SendAsync(Operation.DebugConfigure, DebugRequestEncoder.Configure(Id, kinds, pauseOnThrow), ct)
            .ConfigureAwait(false);
        return Track(DebugDecoder.NodeIds(reply));
    }

    public async Task<BreakpointsSet> SetBreakpointsAsync(
        string procedureName,
        IEnumerable<Breakpoint> breakpoints,
        CancellationToken ct = default)
    {
        ArgumentNullException.ThrowIfNull(breakpoints);
        var reply = await SendAsync(
                Operation.DebugSetBreakpoints,
                DebugRequestEncoder.SetBreakpoints(Id, procedureName, breakpoints),
                ct)
            .ConfigureAwait(false);
        var placed = DebugDecoder.Breakpoints(reply);
        Track(placed.NodeIds);
        return placed;
    }

    public async Task<ScriptBreakpointsSet> SetScriptBreakpointsAsync(
        string script,
        IEnumerable<Breakpoint> breakpoints,
        CancellationToken ct = default)
    {
        ArgumentNullException.ThrowIfNull(script);
        ArgumentNullException.ThrowIfNull(breakpoints);
        var reply = await SendAsync(
                Operation.DebugSetBreakpoints,
                DebugRequestEncoder.SetScriptBreakpoints(Id, script, breakpoints),
                ct)
            .ConfigureAwait(false);
        var placed = DebugDecoder.ScriptBreakpoints(reply);
        Track(placed.NodeIds);
        return placed;
    }

    public async Task ControlAsync(string runId, DebugAction action, CancellationToken ct = default)
    {
        ArgumentNullException.ThrowIfNull(runId);
        await SendAsync(Operation.DebugControl, DebugRequestEncoder.Control(Id, runId, action), ct).ConfigureAwait(false);
    }

    public async Task PauseAsync(CancellationToken ct = default) =>
        await SendAsync(Operation.DebugControl, DebugRequestEncoder.Control(Id, null, DebugAction.Pause), ct)
            .ConfigureAwait(false);

    public async Task<StackTrace> StackTraceAsync(
        string runId,
        int startFrame = 0,
        int levels = 0,
        CancellationToken ct = default) =>
        DebugDecoder.StackTrace(await SendAsync(
                Operation.DebugStackTrace,
                DebugRequestEncoder.StackTrace(Id, runId, startFrame, levels),
                ct)
            .ConfigureAwait(false));

    public async Task<IReadOnlyList<DebugScope>> ScopesAsync(string runId, int frameId, CancellationToken ct = default) =>
        DebugDecoder.Scopes(await SendAsync(Operation.DebugScopes, DebugRequestEncoder.Scopes(Id, runId, frameId), ct)
            .ConfigureAwait(false));

    public async Task<IReadOnlyList<DebugVariable>> VariablesAsync(
        string runId,
        int variablesReference,
        VariablesOptions? options = null,
        CancellationToken ct = default) =>
        DebugDecoder.Variables(await SendAsync(
                Operation.DebugVariables,
                DebugRequestEncoder.Variables(Id, runId, variablesReference, options),
                ct)
            .ConfigureAwait(false));

    public async Task<DebugEvaluation> EvaluateAsync(
        string runId,
        int frameId,
        string expression,
        CancellationToken ct = default) =>
        DebugDecoder.Evaluation(await SendAsync(
                Operation.DebugEvaluate,
                DebugRequestEncoder.Evaluate(Id, runId, frameId, expression),
                ct)
            .ConfigureAwait(false));

    public async Task<DebugSource> SourceAsync(string runId, string module, CancellationToken ct = default) =>
        DebugDecoder.Source(await SendAsync(Operation.DebugSource, DebugRequestEncoder.Source(Id, runId, module), ct)
            .ConfigureAwait(false));

    public async Task DetachAsync(CancellationToken ct = default)
    {
        if (Interlocked.Exchange(ref _ended, 1) == 1)
        {
            return;
        }
        try
        {
            await SendAsync(Operation.DebugDetach, DebugRequestEncoder.Detach(Id), ct).ConfigureAwait(false);
        }
        finally
        {
            await _close().ConfigureAwait(false);
        }
    }

    public async ValueTask DisposeAsync()
    {
        try
        {
            await DetachAsync().ConfigureAwait(false);
        }
        catch (MppException)
        {
        }
    }

    internal async Task DeliverAsync(JsonObject frame)
    {
        if (FrameRouter.IsDebugSessionEnd(frame))
        {
            await EndAsync(ResponseDecoder.Raise(frame)).ConfigureAwait(false);
            await _close().ConfigureAwait(false);
            return;
        }
        if (IsActive && _options.OnEvent is { } onEvent)
        {
            await GuardAsync(() => onEvent(DebugDecoder.Event(frame))).ConfigureAwait(false);
        }
    }

    internal Task LostAsync(MppException cause) => EndAsync(cause);

    private async Task EndAsync(MppException reason)
    {
        if (Interlocked.Exchange(ref _ended, 1) == 1)
        {
            return;
        }
        if (_options.OnEnded is { } onEnded)
        {
            await GuardAsync(() => onEnded(reason)).ConfigureAwait(false);
        }
    }

    private async Task GuardAsync(Func<ValueTask> callback)
    {
        try
        {
            await callback().ConfigureAwait(false);
        }
        catch (Exception error) when (error is not OutOfMemoryException)
        {
            if (_options.OnError is { } onError)
            {
                await onError(error).ConfigureAwait(false);
            }
        }
    }

    private IReadOnlyList<string> Track(IReadOnlyList<string> nodeIds)
    {
        Volatile.Write(ref _nodeIds, nodeIds);
        return nodeIds;
    }

    private Task<JsonObject> SendAsync(Operation operation, JsonObject request, CancellationToken ct) =>
        _channel.SendAsync(operation, request, ct);
}
