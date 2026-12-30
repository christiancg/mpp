using System.Collections.Generic;

namespace Mpp.Client.Admin;

public sealed record Permissions
{
    public bool Admin { get; init; }

    public IReadOnlyList<GlobalPermission> GlobalPermissions { get; init; } = [];

    public IReadOnlyDictionary<string, DataPermission> ProjectPermissions { get; init; } = new Dictionary<string, DataPermission>();

    public IReadOnlyDictionary<string, DataPermission> CollectionPermissions { get; init; } = new Dictionary<string, DataPermission>();

    public IReadOnlyDictionary<string, ScriptPermission> ScriptPermissions { get; init; } = new Dictionary<string, ScriptPermission>();

    public static string CollectionKey(string project, string collection) => project + "|" + collection;
}
