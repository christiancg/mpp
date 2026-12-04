using System;
using System.Text.Json.Nodes;
using System.Threading;
using System.Threading.Channels;
using System.Threading.Tasks;
using Mpp.Client.Debugging;
using Mpp.Client.Protocol;

namespace Mpp.Client.Internal;

internal sealed class DebugChannel : IRequestChannel
{
    private readonly WireConnection _connection;
    private readonly TimeSpan _requestTimeout;
    private readonly Channel<Func<DebugSession, Task>> _tasks =
        Channel.CreateUnbounded<Func<DebugSession, Task>>(new UnboundedChannelOptions { SingleReader = true });

    public DebugChannel(WireConnection connection, TimeSpan requestTimeout)
    {
        _connection = connection;
        _requestTimeout = requestTimeout;
        connection.OnPush = frame => _tasks.Writer.TryWrite(session => session.DeliverAsync(frame));
        connection.OnClose = cause =>
        {
            _tasks.Writer.TryWrite(session => session.LostAsync(cause));
            _tasks.Writer.TryComplete();
        };
    }

    public async Task<JsonObject> SendAsync(Operation operation, JsonObject request, CancellationToken ct) =>
        ResponseDecoder.Check(await _connection.RequestAsync(request, _requestTimeout, ct).ConfigureAwait(false));

    public void Start(DebugSession session) => _ = Task.Run(() => DrainAsync(session));

    public Task CloseAsync() => _connection.CloseGracefullyAsync(_requestTimeout);

    private async Task DrainAsync(DebugSession session)
    {
        await foreach (var task in _tasks.Reader.ReadAllAsync().ConfigureAwait(false))
        {
            try
            {
                await task(session).ConfigureAwait(false);
            }
            catch (Exception error) when (error is not OutOfMemoryException)
            {
            }
        }
    }
}
