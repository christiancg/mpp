using System;

namespace Mpp.Client.Files;

public sealed record StaticMountInfo(
    string Name,
    string PathPrefix,
    string Directory,
    string? IndexFile,
    string? FallbackFile,
    string CacheControl,
    bool ServeHidden,
    bool Enabled,
    long Version,
    string Url,
    string? Definer,
    string? Description,
    DateTimeOffset CreatedAt,
    DateTimeOffset UpdatedAt,
    string? UpdatedBy,
    string? DisabledReason,
    Document Raw);

public sealed record StaticMountSaved(long Version);
