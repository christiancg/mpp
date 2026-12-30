using System.Collections.Generic;

namespace Mpp.Client.Debugging;

public record DebugEvent(string SessionId, string Name, string? RunId, Document Raw);

public sealed record DebugStopped(
    string SessionId,
    string? RunId,
    string? Node,
    string? Kind,
    string? ProcedureName,
    string Reason,
    IReadOnlyList<int> BreakpointIds,
    string? Module,
    int Line,
    int Column,
    bool HoldsLocks,
    string? ExceptionName,
    string? ExceptionMessage,
    string? ConditionError,
    Document Raw) : DebugEvent(SessionId, "stopped", RunId, Raw);

public sealed record DebugContinued(string SessionId, string? RunId, Document Raw)
    : DebugEvent(SessionId, "continued", RunId, Raw);

public sealed record DebugOutput(string SessionId, string? RunId, string Category, string Text, Document Raw)
    : DebugEvent(SessionId, "output", RunId, Raw);

public sealed record DebugRunEnded(string SessionId, string? RunId, string Outcome, Document Raw)
    : DebugEvent(SessionId, "ended", RunId, Raw);

public sealed record DebugRunReleased(string SessionId, string? RunId, string Reason, Document Raw)
    : DebugEvent(SessionId, "released", RunId, Raw);
