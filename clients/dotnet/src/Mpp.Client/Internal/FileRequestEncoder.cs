using System;
using System.Text.Json.Nodes;
using Mpp.Client.Files;
using static Mpp.Client.Internal.RequestEncoder;

namespace Mpp.Client.Internal;

internal static class FileRequestEncoder
{
    public const string Base64 = "base64";
    public const string Utf8 = "utf8";

    public static JsonObject Write(string project, string path, string content, string encoding, FileWriteOptions options)
    {
        var frame = PathRequest("WRITE_FILE", project, path);
        frame["content"] = content;
        frame["encoding"] = encoding;
        frame["mode"] = WireNames.Upper(options.Mode.ToString());
        frame["createParents"] = options.CreateParents;
        if (options.IfVersion is { } version)
        {
            frame["ifVersion"] = version;
        }
        return frame;
    }

    public static JsonObject Read(string project, string path, long offset, long? length, string encoding)
    {
        ArgumentOutOfRangeException.ThrowIfNegative(offset);
        var frame = PathRequest("READ_FILE", project, path);
        frame["offset"] = offset;
        if (length is { } window)
        {
            ArgumentOutOfRangeException.ThrowIfNegativeOrZero(window, nameof(length));
            frame["length"] = window;
        }
        frame["encoding"] = encoding;
        return frame;
    }

    public static JsonObject Stat(string project, string path) => PathRequest("STAT_FILE", project, path);

    public static JsonObject List(string project, string path, bool recursive, int? pageSize, string? after)
    {
        var frame = PathRequest("LIST_FILES", project, path);
        frame["recursive"] = recursive;
        if (pageSize is { } limit)
        {
            ArgumentOutOfRangeException.ThrowIfNegativeOrZero(limit, nameof(pageSize));
            frame["limit"] = limit;
        }
        if (after is not null)
        {
            frame["after"] = after;
        }
        return frame;
    }

    public static JsonObject Delete(string project, string path, bool recursive) =>
        With(PathRequest("DELETE_FILE", project, path), "recursive", recursive);

    public static JsonObject Move(string project, string from, string to, bool overwrite)
    {
        ArgumentException.ThrowIfNullOrEmpty(from);
        ArgumentException.ThrowIfNullOrEmpty(to);
        var frame = Request("MOVE_FILE", project);
        frame["from"] = from;
        frame["to"] = to;
        frame["overwrite"] = overwrite;
        frame["createParents"] = true;
        return frame;
    }

    public static JsonObject MakeDirectory(string project, string path, bool createParents) =>
        With(PathRequest("MAKE_DIRECTORY", project, path), "createParents", createParents);

    public static JsonObject SaveMount(string project, StaticMountDefinition mount)
    {
        ArgumentNullException.ThrowIfNull(mount);
        var frame = Request("SAVE_STATIC_MOUNT", project);
        frame["name"] = mount.Name;
        frame["pathPrefix"] = mount.PathPrefix;
        frame["directory"] = mount.Directory;
        Optional(frame, "indexFile", mount.IndexFile);
        Optional(frame, "fallbackFile", mount.FallbackFile);
        Optional(frame, "cacheControl", mount.CacheControl);
        Optional(frame, "serveHidden", mount.ServeHidden);
        Optional(frame, "description", mount.Description);
        Optional(frame, "enabled", mount.Enabled);
        Optional(frame, "ifVersion", mount.IfVersion);
        return frame;
    }

    public static JsonObject DeleteMount(string project, string name) => With(Request("DELETE_STATIC_MOUNT", project), "name", name);

    public static JsonObject ListMounts(string project) => Request("LIST_STATIC_MOUNTS", project);

    private static void Optional(JsonObject frame, string field, JsonNode? value)
    {
        if (value is not null)
        {
            frame[field] = value;
        }
    }

    private static JsonObject PathRequest(string type, string project, string path)
    {
        ArgumentException.ThrowIfNullOrEmpty(path);
        return With(Request(type, project), "path", path);
    }
}
