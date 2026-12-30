using System;
using System.Linq;
using System.Text.Json.Nodes;
using System.Threading.Tasks;
using Mpp.Client.Internal;
using Mpp.Client.Scripting;
using Mpp.Client.Tests.Support;
using Xunit;

namespace Mpp.Client.Tests.Unit;

public sealed class TriggerTimeoutAndTargetsTests
{
    private readonly Recorder _recorder = new();

    [Fact]
    public async Task TriggerTimeoutIsSentInMillisecondsOnlyWhenSet()
    {
        ReplyWith("ok.save_trigger");
        var notify = new TriggerDefinition("notify", "sendReceipt", [TriggerEvent.Created]);
        await _recorder.Orders.Triggers().SaveAsync(notify with { Timeout = TimeSpan.FromSeconds(15) });
        Assert.Equal(15000L, _recorder.Channel.Last["timeoutMs"]!.GetValue<long>());
        await _recorder.Orders.Triggers().SaveAsync(notify);
        Assert.Null(_recorder.Channel.Last["timeoutMs"]);
    }

    [Fact]
    public async Task ListedTriggerDecodesItsTimeout()
    {
        ReplyWith("ok.list_triggers_timeout");
        Assert.Equal(15000L, (await _recorder.Orders.Triggers().ListAsync()).Single().TimeoutMs);
        ReplyWith("ok.list_triggers");
        Assert.Equal(0L, (await _recorder.Orders.Triggers().ListAsync()).Single().TimeoutMs);
    }

    [Fact]
    public async Task TargetsAreSentInTheMatchAndInAnExcludeRule()
    {
        ReplyWith("ok.save_middleware");
        await _recorder.Shop.Middlewares().SaveAsync(new MiddlewareDefinition("cors", MiddlewarePhase.Ingress)
        {
            ProcedureName = "corsPreflight",
            Match = new MiddlewareMatch
            {
                Targets = [MiddlewareTarget.Entrypoint, MiddlewareTarget.Unrouted],
                Exclude = [new MiddlewareCriteria { Targets = [MiddlewareTarget.File] }],
            },
        });
        Assert.Equal(
            """{"targets":["ENTRYPOINT","UNROUTED"],"exclude":[{"targets":["FILE"]}]}""",
            _recorder.Channel.Last["match"]!.ToJsonString());
    }

    [Fact]
    public async Task UnsetTargetsAreLeftOut()
    {
        ReplyWith("ok.save_middleware");
        await _recorder.Shop.Middlewares().SaveAsync(new MiddlewareDefinition("auth", MiddlewarePhase.Ingress)
        {
            ProcedureName = "checkToken",
            Match = new MiddlewareMatch { PathPrefix = "/admin", Exclude = [new MiddlewareCriteria { Entrypoints = ["login"] }] },
        });
        Assert.Equal(
            """{"pathPrefix":"/admin","exclude":[{"entrypoints":["login"]}]}""",
            _recorder.Channel.Last["match"]!.ToJsonString());
    }

    [Fact]
    public async Task ListedMiddlewareKeepsItsTargets()
    {
        ReplyWith("ok.list_middlewares_targets");
        var match = (await _recorder.Shop.Middlewares().ListAsync()).Single().Match!;
        Assert.Equal([MiddlewareTarget.File], match.Targets!);
        Assert.Equal([MiddlewareTarget.File, MiddlewareTarget.Unrouted], match.Exclude!.Single().Targets!);
    }

    [Fact]
    public void ListedMatchDecodesEveryCriterionAndSkipsUnknownNames()
    {
        var row = Document.Parse("""
            {"match":{"methods":["DELETE","TRACE"],"pathPrefix":"/orders","entrypoints":["getOrder"],
            "exclude":[{"methods":["GET"],"entrypoints":["listOrders"]},7,{"pathPrefix":"/open"}]}}
            """);
        var match = Descriptors.Middleware(row).Match!;
        Assert.Equal([EntrypointMethod.Delete], match.Methods!);
        Assert.Equal("/orders", match.PathPrefix);
        Assert.Equal(["getOrder"], match.Entrypoints!);
        Assert.Null(match.Targets);
        Assert.Equal(2, match.Exclude!.Count);
        Assert.Equal([EntrypointMethod.Get], match.Exclude[0].Methods!);
        Assert.Equal(["listOrders"], match.Exclude[0].Entrypoints!);
        Assert.Equal(new MiddlewareCriteria { PathPrefix = "/open" }, match.Exclude[1]);
        Assert.Null(Descriptors.Middleware(Document.Parse("{}")).Match);
    }

    private void ReplyWith(string fixture)
    {
        var frame = ProtocolFixtures.Responses().Single(response => response.Name == fixture).Body["frame"]!.AsObject();
        _recorder.Channel.Replies = _ => (JsonObject)frame.DeepClone();
    }
}
