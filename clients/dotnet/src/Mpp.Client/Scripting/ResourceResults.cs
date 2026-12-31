using System;
using System.Collections.Generic;

namespace Mpp.Client.Scripting;

public sealed record ResourceInfo(
    string Name,
    string Kind,
    string? Description,
    bool Enabled,
    long Version,
    DateTimeOffset CreatedAt,
    DateTimeOffset UpdatedAt,
    string? UpdatedBy,
    string? DisabledReason,
    object? Value,
    bool HasValue,
    string? Source,
    ServiceOptions? Options,
    IReadOnlyList<string> Exports,
    string? Definer,
    ServiceInstanceInfo? Instance,
    Document Raw);

public sealed record ServiceInstanceInfo(string State, DateTimeOffset? StartedAt, int PendingCallCount, string? LastError);

public sealed record ResourceSaved(long Version);
