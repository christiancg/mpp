using System;
using System.Collections.Generic;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Threading.Tasks;
using Mpp.Client.Errors;
using Mpp.Client.Query;
using Mpp.Client.Tests.Support;
using Mpp.Client.Values;
using Xunit;
using static Mpp.Client.Query.Filters;

namespace Mpp.Client.Tests.Unit.Query;

public sealed class UpdateTests
{
    private readonly Recorder _recorder = new();

    private async Task<string> SetOf(Update changes)
    {
        await _recorder.Orders.UpdateByIdAsync("o-1", changes);
        return _recorder.Channel.Last["set"]!.ToJsonString();
    }

    [Fact]
    public async Task EveryCallReturnsANewUpdate()
    {
        var first = Update.Empty.Set("a", 1);
        var second = first.Copy("b", "c").Unset("d");
        Assert.True(Update.Empty.IsEmpty);
        Assert.Equal("""[{"fieldName":"a","value":1}]""", await SetOf(first));
        Assert.False(_recorder.Channel.Last.ContainsKey("unset"));
        Assert.Equal("""[{"fieldName":"a","value":1},{"fieldName":"b","fromField":"c"}]""", await SetOf(second));
        Assert.Equal("""["d"]""", _recorder.Channel.Last["unset"]!.ToJsonString());
        await _recorder.Orders.UpdateByIdAsync("o-1", Update.Empty.Unset("a").Unset("b", "c.d"));
        Assert.Equal("""["a","b","c.d"]""", _recorder.Channel.Last["unset"]!.ToJsonString());
        Assert.False(_recorder.Channel.Last.ContainsKey("set"));
    }

    [Fact]
    public async Task SetSendsNullALiteralOrAnOperation()
    {
        Assert.Equal("""[{"fieldName":"a","value":null}]""", await SetOf(Update.Empty.Set("a", null)));
        Assert.Equal("""[{"fieldName":"a","value":"b"}]""", await SetOf(Update.Empty.Set("a", "b")));
        Assert.Equal(
            """[{"fieldName":"a","operator":{"type":"SIZE","operand":"b"}}]""",
            await SetOf(Update.Empty.Set("a", MidOps.Size("b"))));
        Assert.Equal(
            """[{"fieldName":"a.b","operator":{"type":"SUM","operands":["a.b",-2.5]}}]""",
            await SetOf(Update.Empty.Increment("a.b", -2.5)));
    }

    [Fact]
    public async Task ValuesAreMappedLikeASavedDocument()
    {
        Assert.Equal("""[{"fieldName":"a","value":{"city":"Lima"}}]""", await SetOf(Update.Empty.Set("a", new Address { City = "Lima" })));
        Assert.Equal("""[{"fieldName":"a","value":1}]""", await SetOf(Update.Empty.Set("a", OrderStatus.Closed)));
        Assert.Equal("""[{"fieldName":"a","value":"#geo(1,2)"}]""", await SetOf(Update.Empty.Set("a", new GeoPoint(1, 2))));
        Assert.Equal(
            """[{"fieldName":"a","value":[{"b":1},{"b":null}]}]""",
            await SetOf(Update.Empty.Set("a", new List<Document> { Document.Of("b", 1), Document.Of("b", null) })));
        var snakeCase = new Project(
            RecordingChannel.Context(
                _recorder.Channel,
                TimeZoneInfo.Utc,
                new JsonSerializerOptions { PropertyNamingPolicy = JsonNamingPolicy.SnakeCaseLower }),
            "shop").Collection("orders");
        await snakeCase.UpdateByIdAsync(
            "o-1", Update.Empty.Set("a", new { PaidAt = new DateTime(2024, 1, 1, 10, 0, 0, DateTimeKind.Utc) }));
        Assert.Equal(
            """[{"fieldName":"a","value":{"paid_at":"#datetime(2024-01-01T10:00)"}}]""",
            _recorder.Channel.Last["set"]!.ToJsonString());
    }

    [Fact]
    public async Task ValuesThatCannotBeStoredAreRefused()
    {
        object[] refused = [9007199254740993L, double.NaN, "#geo(1,2)", typeof(string)];
        foreach (var value in refused)
        {
            await Assert.ThrowsAsync<MappingException>(() => SetOf(Update.Empty.Set("a", value)));
        }
        await Assert.ThrowsAsync<MappingException>(() => SetOf(Update.Empty.Increment("a", double.PositiveInfinity)));
        Assert.Empty(_recorder.Channel.Requests);
    }

    [Fact]
    public void InvalidFieldsAreRefused()
    {
        Assert.Throws<ArgumentException>(() => Update.Empty.Set("", 1));
        Assert.Throws<ArgumentException>(() => Update.Empty.Copy("", "a"));
        Assert.Throws<ArgumentNullException>(() => Update.Empty.Copy("a", null!));
        Assert.Throws<ArgumentException>(() => Update.Empty.Increment("", 1));
        Assert.Throws<ArgumentException>(() => Update.Empty.Unset());
        Assert.Throws<ArgumentNullException>(() => Update.Empty.Unset(null!));
        Assert.Throws<ArgumentException>(() => Update.Empty.Unset("a", ""));
    }

    [Fact]
    public async Task UpdateSendsTheConditionAndReadsTheCount()
    {
        var changes = Update.Empty.Increment("total", 1);
        _recorder.Channel.Replies = request => RecordingChannel.Ok(request, new JsonObject { ["updatedCount"] = 2 });
        Assert.Equal(2, await _recorder.Orders.UpdateAsync(Field("status").Eq("pending"), changes));
        Assert.Equal("EQUALS", _recorder.Channel.Last["condition"]!["fieldOperatorType"]!.GetValue<string>());
        Assert.False(_recorder.Channel.Last.ContainsKey("object"));
        Assert.Equal(2, await _recorder.TypedOrders.UpdateAsync(order => order.Total < 100, changes));
        Assert.Equal("SMALLER_THAN", _recorder.Channel.Last["condition"]!["fieldOperatorType"]!.GetValue<string>());
        _recorder.Channel.Replies = request => RecordingChannel.Ok(request);
        Assert.Equal(0, await _recorder.Orders.UpdateAsync(Field("status").Eq("pending"), changes));
    }

    [Fact]
    public async Task UpdatesThatCannotBeSentAreRefused()
    {
        var pending = Field("status").Eq("pending");
        var changes = Update.Empty.Unset("a");
        await Assert.ThrowsAsync<ArgumentException>(() => _recorder.Orders.UpdateAsync(pending, Update.Empty));
        await Assert.ThrowsAsync<ArgumentException>(() => _recorder.Orders.UpdateByIdAsync("o-1", Update.Empty));
        await Assert.ThrowsAsync<ArgumentNullException>(() => _recorder.Orders.UpdateAsync(pending, null!));
        await Assert.ThrowsAsync<ArgumentNullException>(() => _recorder.Orders.UpdateAsync((Filter)null!, changes));
        await Assert.ThrowsAsync<ArgumentNullException>(() => _recorder.Orders.UpdateByIdAsync("o-1", null!));
        await Assert.ThrowsAsync<ArgumentException>(() => _recorder.Orders.UpdateByIdAsync("no spaces", changes));
        await Assert.ThrowsAsync<NotSupportedException>(
            () => _recorder.TypedOrders.UpdateAsync(order => order.Total < order.Discount, changes));
        Assert.Empty(_recorder.Channel.Requests);
    }

    [Fact]
    public async Task ServerRefusalsPropagate()
    {
        _recorder.Channel.Replies = request => RecordingChannel.Error(request, "NOT_FOUND", "404-2");
        var missing = await Assert.ThrowsAsync<NotFoundException>(() => SetOf(Update.Empty.Increment("a", 1)));
        Assert.True(missing.HasCode(ErrorCode.DocumentNotFound));
        _recorder.Channel.Replies = request => RecordingChannel.Error(request, "ERROR", "400-60");
        var refused = await Assert.ThrowsAsync<MppException>(() => SetOf(Update.Empty.Increment("a", 1)));
        Assert.True(refused.HasCode(ErrorCode.UpdateNotApplicable));
        Assert.False(ErrorCode.UpdateNotApplicable.IsRetryable);
    }

    [Fact]
    public async Task ADocumentMapsInsideATypedValueBothWays()
    {
        _recorder.Channel.Replies = request => RecordingChannel.Ok(
            request, new JsonObject { ["object"] = new JsonObject { ["_id"] = "h-1", ["extra"] = new JsonObject { ["a"] = 1 } } });
        var holders = _recorder.Shop.Collection<Holder>("holders");
        await holders.SaveAsync(new Holder { Id = "h-1", Extra = Document.Of("a", 1) });
        Assert.Equal("""{"_id":"h-1","extra":{"a":1}}""", _recorder.Channel.Last["object"]!.ToJsonString());
        var found = (await holders.FindByIdAsync("h-1"))!;
        Assert.Equal("h-1", found.Id);
        Assert.Equal(Document.Of("a", 1), found.Extra);
        _recorder.Channel.Replies = request => RecordingChannel.Ok(
            request, new JsonObject { ["object"] = new JsonObject { ["extra"] = new JsonArray() } });
        await Assert.ThrowsAsync<MappingException>(() => holders.FindByIdAsync("h-1"));
    }

    private sealed class Holder
    {
        public string? Id { get; init; }

        public Document? Extra { get; init; }
    }
}
