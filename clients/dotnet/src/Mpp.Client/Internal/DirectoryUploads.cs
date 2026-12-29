using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using Mpp.Client.Files;

namespace Mpp.Client.Internal;

internal sealed record LocalFile(string Relative, string FullPath);

internal sealed record LocalTree(IReadOnlyList<string> Folders, IReadOnlyList<LocalFile> Files);

internal sealed record RemoteExtra(string Path, bool Folder);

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
        var folders = new List<string>();
        var files = new List<LocalFile>();
        Collect(root, string.Empty, folders, files);
        folders.Sort(StringComparer.Ordinal);
        files.Sort((left, right) => string.CompareOrdinal(left.Relative, right.Relative));
        return new LocalTree(folders, files);
    }

    public static string Normalize(string remote)
    {
        ArgumentNullException.ThrowIfNull(remote);
        var segments = new List<string>();
        foreach (var segment in remote.Split('/', StringSplitOptions.RemoveEmptyEntries))
        {
            if (segment == ".")
            {
                continue;
            }
            if (segment == ".." && segments.Count > 0 && segments[^1] != "..")
            {
                segments.RemoveAt(segments.Count - 1);
                continue;
            }
            segments.Add(segment);
        }
        return "/" + string.Join('/', segments);
    }

    public static string Child(string root, string relative) => root == "/" ? "/" + relative : root + "/" + relative;

    public static List<RemoteExtra> TopMostExtras(string root, IEnumerable<FileEntry> remote, LocalTree tree)
    {
        var kept = new HashSet<string>(tree.Folders, StringComparer.Ordinal);
        kept.UnionWith(tree.Files.Select(file => file.Relative));
        var prefix = root == "/" ? "/" : root + "/";
        var deletedFolders = new HashSet<string>(StringComparer.Ordinal);
        var extras = new List<RemoteExtra>();
        foreach (var entry in remote.OrderBy(entry => entry.Path, StringComparer.Ordinal))
        {
            if (!entry.Path.StartsWith(prefix, StringComparison.Ordinal) || entry.Path.Length == prefix.Length)
            {
                continue;
            }
            var relative = entry.Path[prefix.Length..];
            if (kept.Contains(relative) || UnderAny(relative, deletedFolders))
            {
                continue;
            }
            var folder = entry.Kind == FileKind.Directory;
            if (folder)
            {
                deletedFolders.Add(relative);
            }
            extras.Add(new RemoteExtra(entry.Path, folder));
        }
        return extras;
    }

    private static bool UnderAny(string relative, HashSet<string> folders)
    {
        for (var slash = relative.LastIndexOf('/'); slash > 0; slash = relative.LastIndexOf('/', slash - 1))
        {
            if (folders.Contains(relative[..slash]))
            {
                return true;
            }
        }
        return false;
    }

    private static void Collect(DirectoryInfo folder, string prefix, List<string> folders, List<LocalFile> files)
    {
        foreach (var entry in folder.EnumerateFileSystemInfos("*", OneLevel))
        {
            var relative = prefix + entry.Name;
            if (entry is DirectoryInfo child)
            {
                if (!LocalEntries.IsLink(child))
                {
                    folders.Add(relative);
                    Collect(child, relative + "/", folders, files);
                }
            }
            else if (LocalEntries.IsRegularFile(entry))
            {
                files.Add(new LocalFile(relative, entry.FullName));
            }
        }
    }
}
