using System.Collections.Generic;

namespace Mpp.Client.Scripting;

public sealed record SharedModuleDefinition(string Name, string Source)
{
    public string? Description { get; init; }

    public bool? AllProjects { get; init; }

    public IReadOnlyList<string>? Projects { get; init; }

    public bool? Enabled { get; init; }

    public long? IfVersion { get; init; }
}
