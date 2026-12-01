using System;
using System.IO;

namespace Mpp.Client.Internal;

internal static class LocalEntries
{
    public static bool IsLink(FileSystemInfo entry) =>
        entry.LinkTarget is not null || entry.Attributes.HasFlag(FileAttributes.ReparsePoint);

    public static bool IsRegularFile(FileSystemInfo entry) =>
        OperatingSystem.IsWindows() ? IsFileOrLinkToFile(entry) : FileTypeProbe.Native.IsRegularFile(entry);

    public static bool IsFileOrLinkToFile(FileSystemInfo entry) =>
        !IsLink(entry) || entry.ResolveLinkTarget(true) is FileInfo { Exists: true };
}
