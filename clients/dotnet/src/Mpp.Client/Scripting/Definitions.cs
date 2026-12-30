using System;
using System.Collections.Generic;

namespace Mpp.Client.Scripting;

public sealed record ProcedureDefinition(string Name, string Source)
{
    public string? Description { get; init; }

    public bool? Enabled { get; init; }

    public long? IfVersion { get; init; }
}

public sealed record TriggerDefinition(string Name, string ProcedureName, IReadOnlyList<TriggerEvent> Events)
{
    public TriggerTiming? Timing { get; init; }

    public TriggerMode? Mode { get; init; }

    public bool? AllowCascade { get; init; }

    public TimeSpan? Timeout { get; init; }

    public bool? Enabled { get; init; }

    public long? IfVersion { get; init; }
}

public sealed record ScheduleDefinition(string Name, string ProcedureName)
{
    public string? Cron { get; init; }

    public TimeSpan? Interval { get; init; }

    public Document? Args { get; init; }

    public TimeSpan? Timeout { get; init; }

    public string? Description { get; init; }

    public bool? Enabled { get; init; }

    public long? IfVersion { get; init; }
}

public sealed record EntrypointDefinition(string Name, EntrypointMethod Method, string Path)
{
    public string? ProcedureName { get; init; }

    public ProcedureDefinition? Procedure { get; init; }

    public TimeSpan? Timeout { get; init; }

    public bool? Live { get; init; }

    public string? Description { get; init; }

    public bool? Enabled { get; init; }

    public long? IfVersion { get; init; }
}

public sealed record MiddlewareDefinition(string Name, MiddlewarePhase Phase)
{
    public int? Order { get; init; }

    public MiddlewareMatch? Match { get; init; }

    public string? ProcedureName { get; init; }

    public ProcedureDefinition? Procedure { get; init; }

    public TimeSpan? Timeout { get; init; }

    public string? Description { get; init; }

    public bool? Enabled { get; init; }

    public long? IfVersion { get; init; }
}

public sealed record ProcedureInfo(string Name, long Version, bool Enabled, string? Description, string? Source, Document Raw);

public sealed record TriggerInfo(
    string Name,
    string? Collection,
    IReadOnlyList<string> Events,
    string ProcedureName,
    string Timing,
    string Mode,
    long TimeoutMs,
    bool Enabled,
    long Version,
    string? Definer,
    Document Raw);

public sealed record ScheduleInfo(
    string Name,
    string ProcedureName,
    string? Cron,
    long? IntervalMs,
    bool Enabled,
    long Version,
    string? Definer,
    DateTimeOffset? NextRunAt,
    Document Raw);

public sealed record EntrypointInfo(
    string Name,
    string Method,
    string Path,
    string Url,
    string ProcedureName,
    long TimeoutMs,
    bool Enabled,
    bool Live,
    long Version,
    string? Definer,
    string? Description,
    string? DisabledReason,
    Document Raw);

public sealed record MiddlewareInfo(
    string Name,
    string Phase,
    int Order,
    MiddlewareMatch? Match,
    string ProcedureName,
    long TimeoutMs,
    bool Enabled,
    long Version,
    string? Definer,
    string? Description,
    string? DisabledReason,
    Document Raw);

public sealed record TriggerSaved(long Version, string Definer);

public sealed record EntrypointSaved(long Version, long ProcedureVersion);

public sealed record MiddlewareSaved(long Version, long ProcedureVersion);

public sealed record TriggerTestResult(
    string Decision,
    Document? Document,
    IReadOnlyList<string> Logs,
    bool LogsTruncated,
    string? Reason,
    IReadOnlyList<string> Stack);
