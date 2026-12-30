using System;
using System.Collections.Generic;
using System.Threading.Tasks;
using Mpp.Client.Errors;

namespace Mpp.Client.Debugging;

public sealed record DebugOptions
{
    public IReadOnlyList<DebugRunKind>? Kinds { get; init; }

    public bool? PauseOnThrow { get; init; }

    public Func<DebugEvent, ValueTask>? OnEvent { get; init; }

    public Func<MppException, ValueTask>? OnEnded { get; init; }

    public Func<Exception, ValueTask>? OnError { get; init; }
}

public sealed record Breakpoint(int Line)
{
    public string? Condition { get; init; }

    public string? HitCondition { get; init; }

    public string? LogMessage { get; init; }
}

public sealed record VariablesOptions
{
    public VariablesFilter? Filter { get; init; }

    public int? Start { get; init; }

    public int? Count { get; init; }
}
