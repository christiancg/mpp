namespace Mpp.Client.Files;

public sealed record StaticMountDefinition(string Name, string PathPrefix, string Directory)
{
    public string? IndexFile { get; init; }

    public string? FallbackFile { get; init; }

    public string? CacheControl { get; init; }

    public bool? ServeHidden { get; init; }

    public string? Description { get; init; }

    public bool? Enabled { get; init; }

    public long? IfVersion { get; init; }
}
