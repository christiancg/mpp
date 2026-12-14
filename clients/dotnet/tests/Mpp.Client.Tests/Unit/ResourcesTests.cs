using System;
using System.Collections.Generic;
using System.Linq;
using System.Text.Json.Nodes;
using System.Threading.Tasks;
using Mpp.Client.Protocol;
using Mpp.Client.Scripting;
using Mpp.Client.Tests.Support;
using Xunit;

namespace Mpp.Client.Tests.Unit;

public sealed class ResourcesTests
{
    private readonly Recorder _recorder = new();

    private Resources Resources => _recorder.Shop.Resources();

    [Fact]
    public async Task SavingAConfigSendsOnlyTheFieldsSetAndReadsTheVersion()
    {
        ReplyWith("ok.save_resource");
        var saved = await Resources.SaveAsync(new ResourceDefinition("flags", ResourceKind.Config) { Value = Document.Of("beta", true) });
        Assert.Equal(new ResourceSaved(1), saved);
        Assert.Equal(Operation.SaveResource, _recorder.Channel.Operations[^1]);
        Assert.Equal(
            """{"type":"SAVE_RESOURCE","projectName":"shop","name":"flags","kind":"config","value":{"beta":true}}""",
            _recorder.Channel.Last.ToJsonString());
        await Resources.SaveAsync(new ResourceDefinition("limits", ResourceKind.Config) { Value = new List<object> { 1, "two" }, Enabled = false, IfVersion = 0 });
        Assert.Equal(
            """{"type":"SAVE_RESOURCE","projectName":"shop","name":"limits","kind":"config","value":[1,"two"],"enabled":false,"ifVersion":0}""",
            _recorder.Channel.Last.ToJsonString());
        _recorder.Channel.Replies = request => RecordingChannel.Ok(request);
        Assert.Equal(new ResourceSaved(0), await Resources.SaveAsync(new ResourceDefinition("n", ResourceKind.Config) { Value = 3 }));
        Assert.Equal("3", _recorder.Channel.Last["value"]!.ToJsonString());
        await Assert.ThrowsAsync<ArgumentNullException>(() => Resources.SaveAsync(null!));
    }

    [Fact]
    public async Task SavingASecretMayLeaveTheValueOutOnAnUpdate()
    {
        await Resources.SaveAsync(new ResourceDefinition("stripeKey", ResourceKind.Secret) { Value = "sk_live_1", Description = "Stripe" });
        Assert.Equal(
            """{"type":"SAVE_RESOURCE","projectName":"shop","name":"stripeKey","kind":"secret","value":"sk_live_1","description":"Stripe"}""",
            _recorder.Channel.Last.ToJsonString());
        await Resources.SaveAsync(new ResourceDefinition("stripeKey", ResourceKind.Secret) { Enabled = false });
        Assert.Equal(
            """{"type":"SAVE_RESOURCE","projectName":"shop","name":"stripeKey","kind":"secret","enabled":false}""",
            _recorder.Channel.Last.ToJsonString());
    }

    [Fact]
    public async Task SavingAServiceSendsItsSourceAndOnlyTheOptionsSet()
    {
        await Resources.SaveAsync(new ResourceDefinition("pg", ResourceKind.Service) { Source = "export function q() {}" });
        Assert.Equal(
            """{"type":"SAVE_RESOURCE","projectName":"shop","name":"pg","kind":"service","source":"export function q() {}"}""",
            _recorder.Channel.Last.ToJsonString());
        await Resources.SaveAsync(new ResourceDefinition("pg", ResourceKind.Service)
        {
            Source = "export function q() {}",
            Options = new ServiceOptions { CallTimeout = TimeSpan.FromSeconds(2) },
        });
        Assert.Equal("""{"callTimeoutMs":2000}""", _recorder.Channel.Last["options"]!.ToJsonString());
        await Resources.SaveAsync(new ResourceDefinition("pg", ResourceKind.Service) { Source = "x", Options = new ServiceOptions() });
        Assert.Equal("{}", _recorder.Channel.Last["options"]!.ToJsonString());
        await Resources.SaveAsync(new ResourceDefinition("pg", ResourceKind.Service)
        {
            Source = "x",
            Options = new ServiceOptions { IdleTimeout = TimeSpan.FromMinutes(1), MaxPendingCalls = 8 },
        });
        Assert.Equal("""{"idleTimeoutMs":60000,"maxPendingCalls":8}""", _recorder.Channel.Last["options"]!.ToJsonString());
    }

    [Fact]
    public async Task SavingRefusesFieldsTheKindDoesNotTake()
    {
        var sent = _recorder.Channel.Requests.Count;
        ResourceDefinition[] refused =
        [
            new("pg", ResourceKind.Service),
            new("pg", ResourceKind.Service) { Source = "x", Value = 1 },
            new("flags", ResourceKind.Config),
            new("flags", ResourceKind.Config) { Value = 1, Source = "x" },
            new("flags", ResourceKind.Config) { Value = 1, Options = new ServiceOptions() },
            new("key", ResourceKind.Secret) { Value = "v", Source = "x" },
            new("key", ResourceKind.Secret) { Options = new ServiceOptions() },
        ];
        foreach (var definition in refused)
        {
            var error = await Assert.ThrowsAsync<ArgumentException>(() => Resources.SaveAsync(definition));
            Assert.Equal("resource", error.ParamName);
        }
        Assert.Equal(sent, _recorder.Channel.Requests.Count);
    }

    [Fact]
    public async Task DeletingSendsTheName()
    {
        await Resources.DeleteAsync("pg");
        Assert.Equal(Operation.DeleteResource, _recorder.Channel.Operations[^1]);
        Assert.Equal("""{"type":"DELETE_RESOURCE","projectName":"shop","name":"pg"}""", _recorder.Channel.Last.ToJsonString());
    }

    [Fact]
    public async Task ListingSendsTheNamesAndValuesOnlyWhenAsked()
    {
        await Resources.ListAsync();
        Assert.Equal(Operation.ListResources, _recorder.Channel.Operations[^1]);
        Assert.Equal("""{"type":"LIST_RESOURCES","projectName":"shop"}""", _recorder.Channel.Last.ToJsonString());
        await Resources.ListAsync(["pg", "flags"]);
        Assert.Equal("""{"type":"LIST_RESOURCES","projectName":"shop","names":["pg","flags"]}""", _recorder.Channel.Last.ToJsonString());
        await Resources.ListAsync(includeValues: true);
        Assert.Equal("""{"type":"LIST_RESOURCES","projectName":"shop","includeValues":true}""", _recorder.Channel.Last.ToJsonString());
        await Resources.ListAsync([]);
        Assert.Equal("""{"type":"LIST_RESOURCES","projectName":"shop","names":[]}""", _recorder.Channel.Last.ToJsonString());
    }

    [Fact]
    public async Task ListingDecodesEveryField()
    {
        _recorder.Channel.Replies = request => RecordingChannel.Ok(request, new JsonObject
        {
            ["resources"] = new JsonArray(
                new JsonObject
                {
                    ["name"] = "flags",
                    ["kind"] = "config",
                    ["description"] = "d",
                    ["enabled"] = false,
                    ["version"] = 3,
                    ["createdAt"] = 1000,
                    ["updatedAt"] = 2000,
                    ["updatedBy"] = "bob",
                    ["disabledReason"] = "off",
                    ["value"] = new JsonObject { ["beta"] = true },
                },
                new JsonObject
                {
                    ["name"] = "pg",
                    ["kind"] = "service",
                    ["options"] = new JsonObject { ["idleTimeoutMs"] = 60000, ["callTimeoutMs"] = 5000, ["maxPendingCalls"] = 8 },
                    ["exports"] = new JsonArray("query", "close"),
                    ["definer"] = "alice",
                    ["source"] = "export function query() {}",
                    ["instance"] = new JsonObject { ["state"] = "failed", ["startedAt"] = 3000, ["pendingCalls"] = 2, ["lastError"] = "boom" },
                }),
        });
        var listed = await Resources.ListAsync(["flags", "pg"], includeValues: true);
        var config = listed[0];
        Assert.Equal(("flags", "config", "d", false, 3L), (config.Name, config.Kind, config.Description, config.Enabled, config.Version));
        Assert.Equal((DateTimeOffset.FromUnixTimeMilliseconds(1000), DateTimeOffset.FromUnixTimeMilliseconds(2000)), (config.CreatedAt, config.UpdatedAt));
        Assert.Equal(("bob", "off"), (config.UpdatedBy, config.DisabledReason));
        Assert.Equal(Document.Of("beta", true), config.Value);
        Assert.Equal((false, (string?)null, (ServiceOptions?)null, (ServiceInstance?)null), (config.HasValue, config.Source, config.Options, config.Instance));
        var service = listed[1];
        Assert.Equal(
            new ServiceOptions { IdleTimeout = TimeSpan.FromMinutes(1), CallTimeout = TimeSpan.FromSeconds(5), MaxPendingCalls = 8 },
            service.Options);
        Assert.Equal(["query", "close"], service.Exports);
        Assert.Equal(("alice", "export function query() {}"), (service.Definer, service.Source));
        Assert.Equal(new ServiceInstance("failed", DateTimeOffset.FromUnixTimeMilliseconds(3000), 2, "boom"), service.Instance);
        Assert.Equal("service", service.Raw.GetString("kind"));
    }

    [Fact]
    public async Task ListingDecodesTheFixtureAndFillsDefaults()
    {
        ReplyWith("ok.list_resources");
        var listed = await Resources.ListAsync();
        var secret = listed.Single(resource => resource.Kind == "secret");
        Assert.Equal(("stripeKey", true, (object?)null, (string?)null), (secret.Name, secret.HasValue, secret.Value, secret.Description));
        Assert.Empty(secret.Exports);
        var service = listed.Single(resource => resource.Kind == "service");
        Assert.Equal(new ServiceOptions { CallTimeout = TimeSpan.FromSeconds(5) }, service.Options);
        Assert.Equal(["query"], service.Exports);
        Assert.Equal(new ServiceInstance("stopped", null, 0, null), service.Instance);
        Assert.Equal(("alice", 2L, "Postgres pool"), (service.Definer, service.Version, service.Description));
        _recorder.Channel.Replies = request => RecordingChannel.Ok(request, new JsonObject
        {
            ["resources"] = new JsonArray(new JsonObject { ["options"] = new JsonObject(), ["instance"] = new JsonObject() }),
        });
        var empty = (await Resources.ListAsync()).Single();
        Assert.Equal((string.Empty, string.Empty, true, 0L, false), (empty.Name, empty.Kind, empty.Enabled, empty.Version, empty.HasValue));
        Assert.Equal((DateTimeOffset.UnixEpoch, DateTimeOffset.UnixEpoch), (empty.CreatedAt, empty.UpdatedAt));
        Assert.Equal(new ServiceOptions(), empty.Options);
        Assert.Equal(new ServiceInstance(string.Empty, null, 0, null), empty.Instance);
        _recorder.Channel.Replies = request => RecordingChannel.Ok(request);
        Assert.Empty(await Resources.ListAsync());
    }

    private void ReplyWith(string fixture)
    {
        var frame = ProtocolFixtures.Responses().Single(response => response.Name == fixture).Body["frame"]!.AsObject();
        _recorder.Channel.Replies = _ => (JsonObject)frame.DeepClone();
    }
}
