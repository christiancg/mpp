using System;
using System.Collections.Generic;
using System.Linq;
using System.Threading.Channels;
using System.Threading.Tasks;
using Mpp.Client.Debugging;
using Mpp.Client.Errors;
using Mpp.Client.IntegrationTests.Support;
using Mpp.Client.Scripting;
using Xunit;

namespace Mpp.Client.IntegrationTests;

public sealed class DebuggingIT(DebuggingIT.Server fixture) : IClassFixture<DebuggingIT.Server>
{
    private const string Pricing = "export function total(order) {\n    const sum = order.qty * order.price;\n    return sum;\n}\n";
    private const string Checkout =
        "import args from \"args\";\nimport { total } from \"procedures/pricing\";\nconst order = { qty: args.qty, price: 2.5 };\nconst result = total(order);\nreturn result;\n";

    private Project Shop => fixture.Client.Project("debug_it");

    [Fact]
    public async Task ABreakpointPausesACallThatIsInspectedSteppedIntoTheLibraryAndContinued()
    {
        await Shop.Procedures().SaveAsync(new ProcedureDefinition("pricing", Pricing));
        await Shop.Procedures().SaveAsync(new ProcedureDefinition("checkout", Checkout));
        var events = Channel.CreateUnbounded<DebugEvent>();
        await using var session = await Shop.DebugAsync(new DebugOptions
        {
            Kinds = [DebugRunKind.CallProcedure],
            OnEvent = debugEvent => events.Writer.WriteAsync(debugEvent),
        });
        var placed = await session.SetBreakpointsAsync("checkout", [new Breakpoint(4)]);
        Assert.True(placed.Breakpoints.Single().Verified);
        await using var caller = await MppClient.ConnectAsync(fixture.Settings());
        var call = caller.Project("debug_it").Procedures().CallAsync("checkout", Document.Of("qty", 3));

        var stopped = await NextAsync<DebugStoppedEvent>(events.Reader);
        Assert.Equal(("breakpoint", "procedures/checkout", 4), (stopped.Reason, stopped.Module, stopped.Line));
        Assert.Contains(placed.Breakpoints[0].Id, stopped.BreakpointIds);
        var runId = stopped.RunId!;
        var trace = await session.StackTraceAsync(runId);
        var top = trace.Frames[0];
        Assert.Equal(("procedures/checkout", 4), (top.Module, top.Line));
        var scopes = await session.ScopesAsync(runId, top.Id);
        Assert.NotEmpty(scopes);
        var variables = new List<DebugVariable>();
        foreach (var scope in scopes)
        {
            variables.AddRange(await session.VariablesAsync(runId, scope.VariablesReference));
        }
        var order = variables.Single(variable => variable.Name == "order");
        Assert.NotEqual(0, order.VariablesReference);
        var fields = await session.VariablesAsync(runId, order.VariablesReference);
        Assert.Equal("3", fields.Single(field => field.Name == "qty").Value);
        var doubled = await session.EvaluateAsync(runId, top.Id, "order.qty * 2");
        Assert.Equal(("6", "number"), (doubled.Value, doubled.ValueType));
        var refused = await Assert.ThrowsAnyAsync<MppException>(() => session.EvaluateAsync(runId, top.Id, "order.missing.boom"));
        Assert.True(refused.HasCode(ErrorCode.DebugEvaluationFailed));

        await session.ControlAsync(runId, DebugAction.StepInto);
        var stepped = await NextAsync<DebugStoppedEvent>(events.Reader);
        Assert.Equal(("step", "procedures/pricing", runId), (stepped.Reason, stepped.Module, stepped.RunId));
        Assert.Equal("total", (await session.StackTraceAsync(runId, 0, 1)).Frames.Single().Name);
        Assert.Contains("export function total", (await session.SourceAsync(runId, "procedures/pricing")).Source, StringComparison.Ordinal);

        await session.ControlAsync(runId, DebugAction.Continue);
        Assert.Equal(7.5, (await call.WaitAsync(TimeSpan.FromSeconds(30))).Value);
        Assert.Equal("OK", (await NextAsync<DebugEndedEvent>(events.Reader)).Outcome);
        var stale = await Assert.ThrowsAsync<ConflictException>(() => session.StackTraceAsync(runId));
        Assert.True(stale.HasCode(ErrorCode.DebugRunNotPaused));

        await session.DetachAsync();
        Assert.False(session.IsActive);
        Assert.Equal(7.5, (await caller.Project("debug_it").Procedures().CallAsync("checkout", Document.Of("qty", 3))).Value);
    }

    private static async Task<TEvent> NextAsync<TEvent>(ChannelReader<DebugEvent> events)
        where TEvent : DebugEvent
    {
        while (true)
        {
            var next = await events.ReadAsync().AsTask().WaitAsync(TimeSpan.FromSeconds(30));
            if (next is TEvent wanted)
            {
                return wanted;
            }
        }
    }

    public sealed class Server : ServerFixture
    {
        protected override Task SeedAsync() => Client.Project("debug_it").CreateAsync();
    }
}
