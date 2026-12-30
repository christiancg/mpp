using System;
using System.Linq;
using System.Text.Json.Nodes;
using System.Threading.Tasks;
using Mpp.Client.Files;
using Mpp.Client.Protocol;
using Mpp.Client.Tests.Support;
using Xunit;

namespace Mpp.Client.Tests.Unit;

public sealed class StaticMountsTests
{
    private readonly Recorder _recorder = new();

    private StaticMounts Mounts => _recorder.Shop.StaticMounts();

    [Fact]
    public async Task SavingSendsOnlyTheFieldsSetAndReadsTheVersion()
    {
        ReplyWith("ok.save_static_mount");
        var saved = await Mounts.SaveAsync(new StaticMountDefinition("docs", "/docs", "/site/docs"));
        Assert.Equal(new StaticMountSaved(1), saved);
        Assert.Equal(Operation.SaveStaticMount, _recorder.Channel.Operations[^1]);
        Assert.Equal(
            """{"type":"SAVE_STATIC_MOUNT","project":"shop","name":"docs","pathPrefix":"/docs","directory":"/site/docs"}""",
            _recorder.Channel.Last.ToJsonString());
        await Mounts.SaveAsync(new StaticMountDefinition("app", "/", "/public") { IndexFile = string.Empty, ServeHidden = true, Enabled = false });
        var request = _recorder.Channel.Last;
        Assert.Equal(string.Empty, request["indexFile"]!.GetValue<string>());
        Assert.True(request["serveHidden"]!.GetValue<bool>());
        Assert.False(request["enabled"]!.GetValue<bool>());
        Assert.Null(request["fallbackFile"]);
        _recorder.Channel.Replies = sent => RecordingChannel.Ok(sent);
        Assert.Equal(new StaticMountSaved(0), await Mounts.SaveAsync(new StaticMountDefinition("app", "/", "/public")));
        await Assert.ThrowsAsync<ArgumentNullException>(() => Mounts.SaveAsync(null!));
    }

    [Fact]
    public async Task DeletingSendsTheName()
    {
        await Mounts.DeleteAsync("site");
        Assert.Equal(Operation.DeleteStaticMount, _recorder.Channel.Operations[^1]);
        Assert.Equal("""{"type":"DELETE_STATIC_MOUNT","project":"shop","name":"site"}""", _recorder.Channel.Last.ToJsonString());
    }

    [Fact]
    public async Task ListingDecodesEveryField()
    {
        _recorder.Channel.Replies = request => RecordingChannel.Ok(request, new JsonObject
        {
            ["staticMounts"] = new JsonArray(new JsonObject
            {
                ["name"] = "docs",
                ["pathPrefix"] = "/docs",
                ["directory"] = "/site/docs",
                ["indexFile"] = null,
                ["fallbackFile"] = "404.html",
                ["cacheControl"] = "max-age=60",
                ["serveHidden"] = true,
                ["enabled"] = false,
                ["definer"] = "alice",
                ["description"] = "d",
                ["version"] = 3,
                ["createdAt"] = 1000,
                ["updatedAt"] = 2000,
                ["updatedBy"] = "bob",
                ["disabledReason"] = "definer deleted",
                ["url"] = "/shop/docs",
            }),
        });
        var mount = (await Mounts.ListAsync()).Single();
        Assert.Equal(Operation.ListStaticMounts, _recorder.Channel.Operations[^1]);
        Assert.Equal(("docs", "/docs", "/site/docs", "/shop/docs"), (mount.Name, mount.PathPrefix, mount.Directory, mount.Url));
        Assert.Equal(((string?)null, "404.html", "max-age=60"), (mount.IndexFile, mount.FallbackFile, mount.CacheControl));
        Assert.Equal((true, false, 3L), (mount.ServeHidden, mount.Enabled, mount.Version));
        Assert.Equal(("alice", "d", "bob", "definer deleted"), (mount.Definer, mount.Description, mount.UpdatedBy, mount.DisabledReason));
        Assert.Equal((DateTimeOffset.FromUnixTimeMilliseconds(1000), DateTimeOffset.FromUnixTimeMilliseconds(2000)), (mount.CreatedAt, mount.UpdatedAt));
        Assert.Equal("/site/docs", mount.Raw.GetString("directory"));
    }

    [Fact]
    public async Task ListingFillsDefaultsForMissingFields()
    {
        ReplyWith("ok.list_static_mounts");
        var site = (await Mounts.ListAsync()).Single();
        Assert.Equal(("site", "/", "/public", "index.html", "/shop"), (site.Name, site.PathPrefix, site.Directory, site.IndexFile, site.Url));
        Assert.Null(site.FallbackFile);
        _recorder.Channel.Replies = request => RecordingChannel.Ok(request, new JsonObject { ["staticMounts"] = new JsonArray(new JsonObject()) });
        var empty = (await Mounts.ListAsync()).Single();
        Assert.Equal((string.Empty, string.Empty, string.Empty, string.Empty, string.Empty), (empty.Name, empty.PathPrefix, empty.Directory, empty.CacheControl, empty.Url));
        Assert.Equal((false, true, 0L), (empty.ServeHidden, empty.Enabled, empty.Version));
        Assert.Equal(DateTimeOffset.UnixEpoch, empty.CreatedAt);
        Assert.Equal(((string?)null, (string?)null, (string?)null), (empty.Definer, empty.Description, empty.UpdatedBy));
        _recorder.Channel.Replies = request => RecordingChannel.Ok(request);
        Assert.Empty(await Mounts.ListAsync());
    }

    private void ReplyWith(string fixture)
    {
        var frame = ProtocolFixtures.Responses().Single(response => response.Name == fixture).Body["frame"]!.AsObject();
        _recorder.Channel.Replies = _ => (JsonObject)frame.DeepClone();
    }
}
