using System;
using System.IO;
using System.Runtime.CompilerServices;
using System.Runtime.InteropServices;

namespace Mpp.Client.Internal;

internal sealed class FileTypeProbe(Func<string, int?> modeOf)
{
    private const int TypeMask = 0xF000;
    private const int RegularFile = 0x8000;

    private volatile bool _unavailable;

    public static FileTypeProbe Native { get; } = new(NativeModeOf);

    public bool IsRegularFile(FileSystemInfo entry)
    {
        if (_unavailable)
        {
            return LocalEntries.IsFileOrLinkToFile(entry);
        }
        try
        {
            return modeOf(entry.FullName) is { } mode && (mode & TypeMask) == RegularFile;
        }
        catch (Exception missing) when (missing is DllNotFoundException or EntryPointNotFoundException)
        {
            _unavailable = true;
            return LocalEntries.IsFileOrLinkToFile(entry);
        }
    }

    private static int? NativeModeOf(string path) => Stat(path, out var status) == 0 ? status.Mode : null;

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
