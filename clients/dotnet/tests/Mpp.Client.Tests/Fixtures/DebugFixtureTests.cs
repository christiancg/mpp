using System.Linq;
using System.Text.Json.Nodes;
using Mpp.Client.Debugging;
using Mpp.Client.Internal;
using Mpp.Client.Tests.Support;
using Xunit;

namespace Mpp.Client.Tests.Fixtures;

public sealed class DebugFixtureTests
{
    private static JsonObject Frame(string name) =>
        ProtocolFixtures.Responses().Single(fixture => fixture.Name == name).Body["frame"]!.AsObject();

    [Fact]
    public void TheAttachAndConfigureRepliesCarryTheNodes()
    {
        Assert.Equal(["10.0.0.1:9989", "10.0.0.2:9989"], DebugDecoder.Nodes(Frame("ok.debug_attach")));
        Assert.Equal(["local"], DebugDecoder.Nodes(Frame("ok.debug_configure")));
    }

    [Fact]
    public void TheBreakpointsReplyDecodesEveryPlacement()
    {
        var placed = DebugDecoder.Breakpoints(Frame("ok.debug_set_breakpoints"));
        Assert.Equal(("getOrder", 3L), (placed.ProcedureName, placed.Version));
        Assert.Equal(["local"], placed.Nodes);
        Assert.StartsWith("5a1bbe35", placed.SourceHash, System.StringComparison.Ordinal);
        Assert.Equal(new PlacedBreakpoint(1, 12, true, null), placed.Breakpoints[0]);
        Assert.Equal(new PlacedBreakpoint(2, 99, false, "No statement at or after line 99"), placed.Breakpoints[1]);
    }

    [Fact]
    public void TheScriptBreakpointsReplyDecodesItsHashAndPlacements()
    {
        var placed = DebugDecoder.ScriptBreakpoints(Frame("ok.debug_set_script_breakpoints"));
        Assert.StartsWith("c41d0f2b", placed.SourceHash, System.StringComparison.Ordinal);
        Assert.Equal(["local"], placed.Nodes);
        Assert.Equal(
            [new PlacedBreakpoint(3, 2, true, null), new PlacedBreakpoint(4, 3, true, null)],
            placed.Breakpoints);
    }

    [Fact]
    public void TheInspectionRepliesDecode()
    {
        var trace = DebugDecoder.StackTrace(Frame("ok.debug_stack_trace"));
        Assert.Equal(2, trace.TotalFrames);
        Assert.Equal(new StackFrame(1, "main", "procedures/getOrder", 12, 1, null), trace.Frames[1]);
        Assert.Equal("procedures/pricing", trace.Frames[0].Module);
        Assert.Equal(
            [new DebugScope("Local", 1, false), new DebugScope("Module", 2, false)],
            DebugDecoder.Scopes(Frame("ok.debug_scopes")));
        var lines = DebugDecoder.Variables(Frame("ok.debug_variables"))[1];
        Assert.Equal(new DebugVariable("lines", "Array(2)", "Array", 4, 0, 2), lines);
        Assert.Equal(("lines", "Array(2)", "Array"), (lines.Name, lines.Value, lines.Type));
        Assert.Equal((4, 0, 2), (lines.VariablesReference, lines.NamedVariables, lines.IndexedVariables));
        Assert.Equal(new DebugEvaluation("42", "number", 0, 0), DebugDecoder.Evaluation(Frame("ok.debug_evaluate")));
        var source = DebugDecoder.Source(Frame("ok.debug_source"));
        Assert.Equal("procedures/pricing", source.Module);
        Assert.Contains("o.qty * o.price", source.Source, System.StringComparison.Ordinal);
    }

    [Fact]
    public void EveryPushedEventDecodesToItsType()
    {
        var stopped = Assert.IsType<DebugStoppedEvent>(DebugDecoder.Event(Frame("frames.debug_stopped")));
        Assert.Equal(WireFixtureDebugCases.SessionId, stopped.SessionId);
        Assert.Equal(WireFixtureDebugCases.RunId, stopped.RunId);
        Assert.Equal(("local", "ENTRYPOINT", "getOrder", "breakpoint"), (stopped.Node, stopped.Kind, stopped.ProcedureName, stopped.Reason));
        Assert.Equal([1], stopped.BreakpointIds);
        Assert.Equal(("procedures/getOrder", 12, 5, false), (stopped.Module, stopped.Line, stopped.Column, stopped.HoldsLocks));
        Assert.Null(stopped.ExceptionName);
        Assert.Null(stopped.ConditionError);
        var thrown = Assert.IsType<DebugStoppedEvent>(DebugDecoder.Event(Frame("frames.debug_stopped_exception")));
        Assert.Equal(("exception", "TypeError", true), (thrown.Reason, thrown.ExceptionName, thrown.HoldsLocks));
        Assert.Contains("total", thrown.ExceptionMessage, System.StringComparison.Ordinal);
        Assert.Empty(thrown.BreakpointIds);
        Assert.IsType<DebugContinuedEvent>(DebugDecoder.Event(Frame("frames.debug_continued")));
        var output = Assert.IsType<DebugOutputEvent>(DebugDecoder.Event(Frame("frames.debug_output")));
        Assert.Equal(("logpoint", "total is 42"), (output.Category, output.Text));
        Assert.Equal("OK", Assert.IsType<DebugEndedEvent>(DebugDecoder.Event(Frame("frames.debug_ended"))).Outcome);
        Assert.Equal("pauseLimit", Assert.IsType<DebugReleasedEvent>(DebugDecoder.Event(Frame("frames.debug_released"))).Reason);
    }

    [Fact]
    public void AnUnknownEventIsAPlainDebugEvent()
    {
        var unknown = DebugDecoder.Event(new JsonObject { ["type"] = "DEBUG_ATTACH", ["isEvent"] = true, ["sessionId"] = "s", ["event"] = "coverage" });
        Assert.Equal(typeof(DebugEvent), unknown.GetType());
        Assert.Equal(("s", "coverage", null), (unknown.SessionId, unknown.Name, unknown.RunId));
        Assert.Equal("coverage", unknown.Raw.GetString("event"));
        Assert.Equal(string.Empty, DebugDecoder.Event(new JsonObject { ["isEvent"] = true }).Name);
    }

    [Fact]
    public void AMissingProcedureDecodesToVersionMinusOne()
    {
        var placed = DebugDecoder.Breakpoints(new JsonObject { ["procedureName"] = "nope" });
        Assert.Equal((-1L, null), (placed.Version, placed.SourceHash));
        Assert.Empty(placed.Breakpoints);
        Assert.Empty(placed.Nodes);
    }
}
