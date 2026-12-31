using System.Collections.Generic;
using System.Linq;
using System.Text.Json.Nodes;
using Mpp.Client.Debugging;

namespace Mpp.Client.Internal;

internal static class DebugDecoder
{
    public static string SessionId(JsonObject frame) => Text(frame, "sessionId");

    public static IReadOnlyList<string> NodeIds(JsonObject reply) => ResponseDecoder.Strings(reply["nodeIds"]);

    public static BreakpointsSet Breakpoints(JsonObject reply) => new(
        Text(reply, "procedureName"),
        ResponseDecoder.WholeOf(reply["version"]) ?? -1,
        Optional(reply, "sourceHash"),
        Placements(reply),
        NodeIds(reply));

    public static ScriptBreakpointsSet ScriptBreakpoints(JsonObject reply) =>
        new(Text(reply, "sourceHash"), Placements(reply), NodeIds(reply));

    private static IReadOnlyList<PlacedBreakpoint> Placements(JsonObject reply) =>
        [.. Objects(reply, "breakpoints").Select(row => new PlacedBreakpoint(
            Whole(row, "id"),
            Whole(row, "line"),
            ResponseDecoder.BooleanOf(row["verified"], false),
            Optional(row, "message")))];

    public static StackTrace StackTrace(JsonObject reply) => new(
        [.. Objects(reply, "frames").Select(row => new StackFrame(
            Whole(row, "id"),
            Text(row, "name"),
            Text(row, "module"),
            Whole(row, "line"),
            Whole(row, "column"),
            Optional(row, "sourceHash")))],
        Whole(reply, "totalFrames"));

    public static IReadOnlyList<DebugScope> Scopes(JsonObject reply) =>
        [.. Objects(reply, "scopes").Select(row => new DebugScope(
            Text(row, "name"),
            Whole(row, "variablesReference"),
            ResponseDecoder.BooleanOf(row["expensive"], false)))];

    public static IReadOnlyList<DebugVariable> Variables(JsonObject reply) =>
        [.. Objects(reply, "variables").Select(row => new DebugVariable(
            Text(row, "name"),
            Text(row, "value"),
            Text(row, "type"),
            Whole(row, "variablesReference"),
            Whole(row, "namedVariables"),
            Whole(row, "indexedVariables")))];

    public static DebugEvaluation Evaluation(JsonObject reply) => new(
        Text(reply, "value"),
        Text(reply, "valueType"),
        Whole(reply, "variablesReference"),
        Whole(reply, "indexedVariables"));

    public static DebugSource Source(JsonObject reply) =>
        new(Text(reply, "module"), Text(reply, "source"), Optional(reply, "sourceHash"));

    public static DebugEvent Event(JsonObject frame)
    {
        var session = SessionId(frame);
        var run = Optional(frame, "runId");
        var raw = Document.Wrap(frame);
        return Optional(frame, "event") switch
        {
            "stopped" => Stopped(frame, session, run, raw),
            "continued" => new DebugContinuedEvent(session, run, raw),
            "output" => new DebugOutputEvent(session, run, Text(frame, "category"), Text(frame, "text"), raw),
            "ended" => new DebugEndedEvent(session, run, Text(frame, "outcome"), raw),
            "released" => new DebugReleasedEvent(session, run, Text(frame, "reason"), raw),
            var other => new DebugEvent(session, other ?? string.Empty, run, raw),
        };
    }

    private static DebugStoppedEvent Stopped(JsonObject frame, string session, string? run, Document raw) => new(
        session,
        run,
        Optional(frame, "nodeId"),
        Optional(frame, "kind"),
        Optional(frame, "procedureName"),
        Text(frame, "reason"),
        [.. (frame["breakpointIds"] as JsonArray ?? []).Select(id => (int)(ResponseDecoder.WholeOf(id) ?? 0))],
        Optional(frame, "module"),
        Whole(frame, "line"),
        Whole(frame, "column"),
        ResponseDecoder.BooleanOf(frame["holdsLocks"], false),
        Optional(frame, "errorName"),
        Optional(frame, "errorMessage"),
        Optional(frame, "conditionError"),
        raw);

    private static IEnumerable<JsonObject> Objects(JsonObject frame, string field) =>
        frame[field] is JsonArray array ? array.OfType<JsonObject>() : [];

    private static string Text(JsonObject frame, string field) => Optional(frame, field) ?? string.Empty;

    private static string? Optional(JsonObject frame, string field) => ResponseDecoder.TextOf(frame[field]);

    private static int Whole(JsonObject frame, string field) => (int)(ResponseDecoder.WholeOf(frame[field]) ?? 0);
}
