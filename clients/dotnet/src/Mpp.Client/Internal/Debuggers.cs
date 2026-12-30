using System;
using System.Collections.Generic;
using System.Linq;
using System.Text.Json.Nodes;
using System.Threading;
using System.Threading.Tasks;
using Mpp.Client.Debugging;
using Mpp.Client.Errors;
using Mpp.Client.Protocol;

namespace Mpp.Client.Internal;

internal sealed class Debuggers(ConnectionFactory factory, Backoff backoff) : IAsyncDisposable
{
    private readonly List<DebugChannel> _channels = [];
    private readonly Lock _sync = new();

    public async Task<DebugSession> AttachAsync(string project, DebugOptions options, CancellationToken ct)
    {
        var request = DebugRequestEncoder.Attach(project, options.Kinds, options.PauseOnThrow);
        var policy = factory.Settings.RetryPolicy;
        for (var attempt = 1; ; attempt++)
        {
            try
            {
                return await OnceAsync(request, options, ct).ConfigureAwait(false);
            }
            catch (MppException error) when (attempt < policy.MaxAttempts && Backoffs.IsRetryable(Operation.DebugAttach, error))
            {
                await backoff(policy.BackoffBefore(attempt), ct).ConfigureAwait(false);
            }
        }
    }

    public async ValueTask DisposeAsync()
    {
        DebugChannel[] channels;
        lock (_sync)
        {
            channels = [.. _channels];
            _channels.Clear();
        }
        await Task.WhenAll(channels.Select(channel => channel.CloseAsync())).ConfigureAwait(false);
    }

    private async Task<DebugSession> OnceAsync(JsonObject request, DebugOptions options, CancellationToken ct)
    {
        var channel = new DebugChannel(await factory.OpenAsync(ct).ConfigureAwait(false), factory.Settings.RequestTimeout);
        lock (_sync)
        {
            _channels.Add(channel);
        }
        try
        {
            var reply = await channel.SendAsync(Operation.DebugAttach, request, ct).ConfigureAwait(false);
            var session = new DebugSession(
                channel,
                DebugDecoder.SessionId(reply),
                DebugDecoder.NodeIds(reply),
                options,
                () => CloseAsync(channel));
            channel.Start(session);
            return session;
        }
        catch
        {
            await CloseAsync(channel).ConfigureAwait(false);
            throw;
        }
    }

    private async Task CloseAsync(DebugChannel channel)
    {
        lock (_sync)
        {
            _channels.Remove(channel);
        }
        await channel.CloseAsync().ConfigureAwait(false);
    }
}
