using System.Linq;
using System.Text.Json.Nodes;
using System.Threading.Tasks;
using Mpp.Client.Scripting;
using Mpp.Client.Tests.Support;
using Xunit;

namespace Mpp.Client.Tests.Unit;

public sealed class LiveEntrypointsTests
{
    private readonly Recorder _recorder = new();

    [Fact]
    public async Task LiveIsSentOnlyWhenSet()
    {
        var entrypoints = _recorder.Shop.Entrypoints();
        await entrypoints.SaveAsync(new EntrypointDefinition("feed", EntrypointMethod.Get, "/feed") { ProcedureName = "feed", Live = true });
        Assert.True(_recorder.Channel.Last["live"]!.GetValue<bool>());
        await entrypoints.SaveAsync(new EntrypointDefinition("feed", EntrypointMethod.Get, "/feed") { ProcedureName = "feed", Live = false });
        Assert.False(_recorder.Channel.Last["live"]!.GetValue<bool>());
        await entrypoints.SaveAsync(new EntrypointDefinition("feed", EntrypointMethod.Get, "/feed") { ProcedureName = "feed" });
        Assert.False(_recorder.Channel.Last.ContainsKey("live"));
    }

    [Fact]
    public async Task ListedEntrypointsCarryLiveAndDefaultToNotLive()
    {
        _recorder.Channel.Replies = request => RecordingChannel.Ok(request, new JsonObject
        {
            ["entrypoints"] = new JsonArray(new JsonObject { ["name"] = "feed", ["live"] = true }, new JsonObject { ["name"] = "ping" }),
        });
        var listed = await _recorder.Shop.Entrypoints().ListAsync();
        Assert.Equal([("feed", true), ("ping", false)], listed.Select(entrypoint => (entrypoint.Name, entrypoint.Live)));
    }

    [Fact]
    public async Task ClosingLiveStreamsReturnsTheCount()
    {
        _recorder.Channel.Replies = request => RecordingChannel.Ok(request, new JsonObject { ["closed"] = 12 });
        Assert.Equal(12, await _recorder.Shop.Entrypoints().CloseLiveStreamsAsync("feed"));
        Assert.Equal("""{"type":"CLOSE_LIVE_STREAMS","projectName":"shop","entrypointName":"feed"}""", _recorder.Channel.Last.ToJsonString());
        Assert.Equal(12, await _recorder.Shop.Entrypoints().CloseLiveStreamsAsync());
        Assert.Equal("""{"type":"CLOSE_LIVE_STREAMS","projectName":"shop"}""", _recorder.Channel.Last.ToJsonString());
        Assert.Equal(12, await _recorder.Admin.Scripts().CloseLiveStreamsAsync());
        Assert.Equal("""{"type":"CLOSE_LIVE_STREAMS"}""", _recorder.Channel.Last.ToJsonString());
        _recorder.Channel.Replies = request => RecordingChannel.Ok(request);
        Assert.Equal(0, await _recorder.Shop.Entrypoints().CloseLiveStreamsAsync());
    }
}
