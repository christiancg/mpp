using System.Collections.Generic;

namespace Mpp.Client.Debugging;

public record DebugEvent(string SessionId, string Event, string? RunId, Document Raw);

public sealed record DebugStoppedEvent(
    string SessionId,
    string? RunId,
    string? NodeId,
    string? Kind,
    string? ProcedureName,
    string Reason,
    IReadOnlyList<int> BreakpointIds,
    string? Module,
    int Line,
    int Column,
    bool HoldsLocks,
    string? ErrorName,
    string? ErrorMessage,
    string? ConditionError,
    Document Raw) : DebugEvent(SessionId, "stopped", RunId, Raw);

public sealed record DebugContinuedEvent(string SessionId, string? RunId, Document Raw)
    : DebugEvent(SessionId, "continued", RunId, Raw);

public sealed record DebugOutputEvent(string SessionId, string? RunId, string Category, string Text, Document Raw)
    : DebugEvent(SessionId, "output", RunId, Raw);

public sealed record DebugEndedEvent(string SessionId, string? RunId, string Outcome, Document Raw)
    : DebugEvent(SessionId, "ended", RunId, Raw);

public sealed record DebugReleasedEvent(string SessionId, string? RunId, string Reason, Document Raw)
    : DebugEvent(SessionId, "released", RunId, Raw);
