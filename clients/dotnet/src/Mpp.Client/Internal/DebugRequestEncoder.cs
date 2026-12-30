using System;
using System.Collections.Generic;
using System.Linq;
using System.Text.Json.Nodes;
using Mpp.Client.Debugging;
using static Mpp.Client.Internal.RequestEncoder;

namespace Mpp.Client.Internal;

internal static class DebugRequestEncoder
{
    private const string SessionIdField = "sessionId";
    private const string RunIdField = "runId";

    public static JsonObject Attach(string project, IReadOnlyList<DebugRunKind>? kinds, bool? pauseOnThrow) =>
        Settings(Request("DEBUG_ATTACH", project), kinds, pauseOnThrow);

    public static JsonObject Configure(string sessionId, IReadOnlyList<DebugRunKind>? kinds, bool? pauseOnThrow) =>
        Settings(Session("DEBUG_CONFIGURE", sessionId), kinds, pauseOnThrow);

    public static JsonObject SetBreakpoints(string sessionId, string procedureName, IEnumerable<Breakpoint> breakpoints)
    {
        var frame = With(Session("DEBUG_SET_BREAKPOINTS", sessionId), "procedureName", procedureName);
        return With(frame, "breakpoints", new JsonArray([.. breakpoints.Select(BreakpointOf)]));
    }

    public static JsonObject SetScriptBreakpoints(string sessionId, string script, IEnumerable<Breakpoint> breakpoints)
    {
        var frame = With(Session("DEBUG_SET_BREAKPOINTS", sessionId), "script", script);
        return With(frame, "breakpoints", new JsonArray([.. breakpoints.Select(BreakpointOf)]));
    }

    public static JsonObject Control(string sessionId, string? runId, DebugAction action)
    {
        var frame = Session("DEBUG_CONTROL", sessionId);
        Optional(frame, RunIdField, runId);
        return With(frame, "action", WireNames.Upper(action.ToString()));
    }

    public static JsonObject StackTrace(string sessionId, string runId, int startFrame, int levels) =>
        With(With(Run("DEBUG_STACK_TRACE", sessionId, runId), "startFrame", startFrame), "levels", levels);

    public static JsonObject Scopes(string sessionId, string runId, int frameId) =>
        With(Run("DEBUG_SCOPES", sessionId, runId), "frameId", frameId);

    public static JsonObject Variables(string sessionId, string runId, int variablesReference, VariablesOptions? options)
    {
        var frame = With(Run("DEBUG_VARIABLES", sessionId, runId), "variablesReference", variablesReference);
        Optional(frame, "filter", options?.Filter?.ToString().ToLowerInvariant());
        Optional(frame, "start", options?.Start);
        Optional(frame, "count", options?.Count);
        return frame;
    }

    public static JsonObject Evaluate(string sessionId, string runId, int frameId, string expression) =>
        With(With(Run("DEBUG_EVALUATE", sessionId, runId), "frameId", frameId), "expression", expression);

    public static JsonObject Source(string sessionId, string runId, string module) =>
        With(Run("DEBUG_SOURCE", sessionId, runId), "module", module);

    public static JsonObject Detach(string sessionId) => Session("DEBUG_DETACH", sessionId);

    private static JsonObject Session(string type, string sessionId) => With(Request(type), SessionIdField, sessionId);

    private static JsonObject Run(string type, string sessionId, string runId) =>
        With(Session(type, sessionId), RunIdField, runId);

    private static JsonObject Settings(JsonObject frame, IReadOnlyList<DebugRunKind>? kinds, bool? pauseOnThrow)
    {
        Optional(frame, "kinds", kinds is null ? null : Strings(kinds.Select(kind => WireNames.Upper(kind.ToString()))));
        Optional(frame, "pauseOnThrow", pauseOnThrow);
        return frame;
    }

    private static JsonObject BreakpointOf(Breakpoint breakpoint)
    {
        ArgumentNullException.ThrowIfNull(breakpoint);
        var entry = new JsonObject { ["line"] = breakpoint.Line };
        Optional(entry, "condition", breakpoint.Condition);
        Optional(entry, "hitCondition", breakpoint.HitCondition);
        Optional(entry, "logMessage", breakpoint.LogMessage);
        return entry;
    }

    private static void Optional(JsonObject frame, string field, JsonNode? value)
    {
        if (value is not null)
        {
            frame[field] = value;
        }
    }
}
