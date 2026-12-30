using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using Mpp.Client.Files;

namespace Mpp.Client.Internal;

internal sealed record LocalFile(string Relative, string FullPath);

internal sealed record LocalTree(IReadOnlyList<string> Directories, IReadOnlyList<LocalFile> Files);

internal sealed record RemoteExtra(string Path, bool Directory);

internal static class DirectoryUploads
{
    private static readonly EnumerationOptions OneLevel = new()
    {
        AttributesToSkip = 0,
        IgnoreInaccessible = false,
        RecurseSubdirectories = false,
        ReturnSpecialDirectories = false,
    };

    public static LocalTree Walk(string local)
    {
        ArgumentException.ThrowIfNullOrEmpty(local);
        var root = new DirectoryInfo(local);
        if (!root.Exists)
        {
            throw new ArgumentException($"{local} is not an existing directory", nameof(local));
        }
        var directories = new List<string>();
        var files = new List<LocalFile>();
        Collect(root, string.Empty, directories, files);
        directories.Sort(StringComparer.Ordinal);
        files.Sort((left, right) => string.CompareOrdinal(left.Relative, right.Relative));
        return new LocalTree(directories, files);
    }

    public static string Normalize(string remote)
    {
        ArgumentNullException.ThrowIfNull(remote);
        var segments = new List<string>();
        foreach (var segment in remote.Split('/', StringSplitOptions.RemoveEmptyEntries))
        {
            switch (segment)
            {
                case ".":
                    break;
                case ".." when segments.Count > 0 && segments[^1] != "..":
                    segments.RemoveAt(segments.Count - 1);
                    break;
                default:
                    segments.Add(segment);
                    break;
            }
        }
        return "/" + string.Join('/', segments);
    }

    public static string Child(string root, string relative) => root == "/" ? "/" + relative : root + "/" + relative;

    public static List<RemoteExtra> TopMostExtras(string root, IEnumerable<Files.FileInfo> remote, LocalTree tree)
    {
        var kept = new HashSet<string>(tree.Directories, StringComparer.Ordinal);
        kept.UnionWith(tree.Files.Select(file => file.Relative));
        var prefix = root == "/" ? "/" : root + "/";
        var deletedDirectories = new HashSet<string>(StringComparer.Ordinal);
        var extras = new List<RemoteExtra>();
        foreach (var entry in remote.OrderBy(entry => entry.Path, StringComparer.Ordinal))
        {
            if (!entry.Path.StartsWith(prefix, StringComparison.Ordinal) || entry.Path.Length == prefix.Length)
            {
                continue;
            }
            var relative = entry.Path[prefix.Length..];
            if (kept.Contains(relative) || UnderAny(relative, deletedDirectories))
            {
                continue;
            }
            var directory = entry.Kind == FileKind.Directory;
            if (directory)
            {
                deletedDirectories.Add(relative);
            }
            extras.Add(new RemoteExtra(entry.Path, directory));
        }
        return extras;
    }

    private static bool UnderAny(string relative, HashSet<string> directories)
    {
        for (var slash = relative.LastIndexOf('/'); slash > 0; slash = relative.LastIndexOf('/', slash - 1))
        {
            if (directories.Contains(relative[..slash]))
            {
                return true;
            }
        }
        return false;
    }

    private static void Collect(DirectoryInfo directory, string prefix, List<string> directories, List<LocalFile> files)
    {
        foreach (var entry in directory.EnumerateFileSystemInfos("*", OneLevel))
        {
            var relative = prefix + entry.Name;
            if (entry is DirectoryInfo child)
            {
                if (LocalEntries.IsLink(child))
                {
                    continue;
                }
                directories.Add(relative);
                Collect(child, relative + "/", directories, files);
            }
            else if (LocalEntries.IsRegularFile(entry))
            {
                files.Add(new LocalFile(relative, entry.FullName));
            }
        }
    }
}
