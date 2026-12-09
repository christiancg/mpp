using System;
using System.Collections.Generic;

namespace Mpp.Client.Scripting;

public sealed record SharedModuleInfo(
    string Name,
    string? Description,
    bool AllProjects,
    IReadOnlyList<string> Projects,
    long Version,
    bool Enabled,
    string? SourceHash,
    string? Source,
    DateTimeOffset CreatedAt,
    DateTimeOffset UpdatedAt,
    string? UpdatedBy,
    Document Raw);

public sealed record SharedModuleSaved(long Version);
