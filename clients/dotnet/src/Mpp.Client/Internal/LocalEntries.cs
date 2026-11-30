using System;
using System.IO;
using System.Runtime.CompilerServices;
using System.Runtime.InteropServices;

namespace Mpp.Client.Internal;

internal static class LocalEntries
{
    private const int TypeMask = 0xF000;
    private const int RegularFile = 0x8000;

    public static bool IsLink(FileSystemInfo entry) =>
        entry.LinkTarget is not null || entry.Attributes.HasFlag(FileAttributes.ReparsePoint);

    public static bool IsRegularFile(FileSystemInfo entry) =>
        OperatingSystem.IsWindows()
            ? !IsLink(entry) || entry.ResolveLinkTarget(true) is FileInfo { Exists: true }
            : Stat(entry.FullName, out var status) == 0 && (status.Mode & TypeMask) == RegularFile;

    [DllImport("libSystem.Native", EntryPoint = "SystemNative_Stat", CharSet = CharSet.Ansi, BestFitMapping = false, ThrowOnUnmappableChar = true)]
    [DefaultDllImportSearchPaths(DllImportSearchPath.SafeDirectories)]
    private static extern int Stat(string path, out FileStatus status);

    [StructLayout(LayoutKind.Sequential)]
    private struct FileStatus
    {
        public int Flags;
        public int Mode;
        public FileStatusTail Tail;
    }

    [InlineArray(32)]
    private struct FileStatusTail
    {
        private long _element;
    }
}
