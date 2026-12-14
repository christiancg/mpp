using System;

namespace Mpp.Client.Scripting;

public sealed record ResourceDefinition(string Name, ResourceKind Kind)
{
    public object? Value { get; init; }

    public string? Source { get; init; }

    public ServiceOptions? Options { get; init; }

    public string? Description { get; init; }

    public bool? Enabled { get; init; }

    public long? IfVersion { get; init; }
}

public sealed record ServiceOptions
{
    public TimeSpan? IdleTimeout { get; init; }

    public TimeSpan? CallTimeout { get; init; }

    public int? MaxPendingCalls { get; init; }
}
