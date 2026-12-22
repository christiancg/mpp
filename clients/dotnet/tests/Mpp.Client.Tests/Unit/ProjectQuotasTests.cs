using System;
using System.Collections.Generic;
using System.Linq;
using System.Text.Json.Nodes;
using System.Threading.Tasks;
using Mpp.Client.Errors;
using Mpp.Client.Protocol;
using Mpp.Client.Tests.Support;
using Xunit;

namespace Mpp.Client.Tests.Unit;

public sealed class ProjectQuotasTests
{
    private static readonly string[] WireNames =
    [
        "collections", "procedures", "schedules", "entrypoints", "middlewares", "staticMounts", "resources",
        "concurrentScripts", "liveStreams", "dataBytes", "fileBytes", "fileEntries", "services", "serviceMemoryBytes",
        "serviceInstructionsPerSecond",
    ];

    private readonly Recorder _recorder = new();

    [Fact]
    public async Task EveryQuotaIsSentUnderItsWireName()
    {
        var quotas = Enum.GetValues<ProjectQuota>().Select((quota, index) => (quota, index)).ToDictionary(pair => pair.quota, pair => (long)pair.index);
        await _recorder.Shop.CreateAsync(quotas);
        var sent = _recorder.Channel.Last["quotas"]!.AsObject();
        Assert.Equal(WireNames, sent.Select(entry => entry.Key));
        Assert.Equal(Enumerable.Range(0, WireNames.Length).Select(index => (long)index), sent.Select(entry => entry.Value!.GetValue<long>()));
    }

    [Fact]
    public async Task CreatingWithNoQuotasSendsAPlainCreate()
    {
        await _recorder.Shop.CreateAsync(new Dictionary<ProjectQuota, long>());
        Assert.Equal("""{"type":"CREATE_PROJECT","projectName":"shop"}""", _recorder.Channel.Last.ToJsonString());
        Assert.Equal(Operation.CreateProject, _recorder.Channel.Operations[^1]);
    }

    [Fact]
    public async Task SettingQuotasSendsNullToResetAndDecodesTheEffectiveLimits()
    {
        _recorder.Channel.Replies = request => ProtocolFixtures.Responses()
            .Single(fixture => fixture.Name == "ok.set_project_quotas").Body["frame"]!.DeepClone().AsObject();
        var limits = await _recorder.Shop.SetQuotasAsync(new Dictionary<ProjectQuota, long?>
        {
            [ProjectQuota.Services] = 8,
            [ProjectQuota.DataBytes] = null,
        });
        Assert.Equal(
            """{"type":"SET_PROJECT_QUOTAS","projectName":"shop","quotas":{"services":8,"dataBytes":null}}""",
            _recorder.Channel.Last.ToJsonString());
        Assert.Equal(Operation.SetProjectQuotas, _recorder.Channel.Operations[^1]);
        Assert.Equal(new QuotaLimit(8, false, true), limits[ProjectQuota.Services]);
        Assert.Equal(new QuotaLimit(0, true, false), limits[ProjectQuota.DataBytes]);
        Assert.Equal(2, limits.Count);
    }

    [Fact]
    public async Task UnknownOrMalformedQuotasInTheReplyAreSkipped()
    {
        _recorder.Channel.Replies = request => RecordingChannel.Ok(request, new JsonObject
        {
            ["quotas"] = new JsonObject
            {
                ["futureQuota"] = new JsonObject { ["limit"] = 1, ["unlimited"] = false, ["overridden"] = true },
                ["collections"] = 3,
                ["procedures"] = new JsonObject(),
            },
        });
        var limits = await _recorder.Shop.SetQuotasAsync(new Dictionary<ProjectQuota, long?> { [ProjectQuota.Collections] = 3 });
        Assert.Equal(new Dictionary<ProjectQuota, QuotaLimit> { [ProjectQuota.Procedures] = new QuotaLimit(0, false, false) }, limits);
        _recorder.Channel.Replies = request => RecordingChannel.Ok(request);
        Assert.Empty(await _recorder.Shop.SetQuotasAsync(new Dictionary<ProjectQuota, long?> { [ProjectQuota.Collections] = 3 }));
    }

    [Fact]
    public async Task AnEmptyChangeOrANegativeLimitIsRefusedBeforeSending()
    {
        await Assert.ThrowsAsync<ArgumentException>(() => _recorder.Shop.SetQuotasAsync(new Dictionary<ProjectQuota, long?>()));
        await Assert.ThrowsAsync<ArgumentOutOfRangeException>(
            () => _recorder.Shop.SetQuotasAsync(new Dictionary<ProjectQuota, long?> { [ProjectQuota.Services] = -1 }));
        await Assert.ThrowsAsync<ArgumentOutOfRangeException>(
            () => _recorder.Shop.CreateAsync(new Dictionary<ProjectQuota, long> { [ProjectQuota.DataBytes] = -1 }));
        Assert.Empty(_recorder.Channel.Requests);
    }

    [Fact]
    public async Task QuotaRefusalsCarryTheirCodes()
    {
        _recorder.Channel.Replies = request => RecordingChannel.Error(request, "FORBIDDEN", "403-8");
        var forbidden = await Assert.ThrowsAsync<ForbiddenException>(
            () => _recorder.Shop.SetQuotasAsync(new Dictionary<ProjectQuota, long?> { [ProjectQuota.Services] = 99 }));
        Assert.Same(ErrorCode.QuotaAboveDefault, forbidden.Code);
        _recorder.Channel.Replies = request => RecordingChannel.Error(request, "ERROR", "503-25");
        var refused = await Assert.ThrowsAsync<UnavailableException>(
            () => _recorder.Shop.SetQuotasAsync(new Dictionary<ProjectQuota, long?> { [ProjectQuota.Services] = 1 }));
        Assert.False(refused.Code!.IsRetryable);
    }
}
