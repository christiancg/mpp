using System.Collections.Generic;

namespace Mpp.Client.Admin;

public sealed record UserInfo(
    string Username,
    bool Admin,
    IReadOnlyList<string> GlobalPermissions,
    Document ProjectPermissions,
    Document CollectionPermissions,
    Document ScriptPermissions,
    IReadOnlyList<string> OwnedProjects,
    Document Raw);

public sealed record TransactionInfo(
    string TransactionId,
    string? Coordinator,
    bool CoordinatorReachable,
    IReadOnlyList<string> Participants,
    long AgeMs,
    Document Raw);

public sealed record ScriptRun(
    string RunId,
    string? NodeId,
    string Kind,
    string? Project,
    string? Name,
    string? Username,
    long AgeMs,
    Document Raw);

public sealed record TriggerRun(
    string TriggerRunId,
    string Status,
    string? Project,
    string? Collection,
    string? TriggerName,
    string? ProcedureName,
    string? Event,
    long Attempts,
    string? LastError,
    Document Raw);

public sealed record ServerInfo(string? State, string? Version, Document Raw);
