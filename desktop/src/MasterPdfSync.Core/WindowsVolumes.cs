using System.Runtime.InteropServices;
using Microsoft.Win32.SafeHandles;

namespace MasterPdfSync.Core;

/// <summary>What Windows says about the place a folder is in.</summary>
internal static partial class WindowsVolumes
{
    private const int BackupSemantics = 0x02000000; // Needed to open a folder.
    private const int AnyShare = 7;
    private const int OpenExisting = 3;

    public static bool IsNetwork(string folder) => TypeOf(folder) == DriveType.Network;

    public static bool IsRemovable(string folder) => TypeOf(folder) == DriveType.Removable;

    /// <summary>The name of the drive, empty if it has none.</summary>
    public static string LabelOf(string folder)
    {
        try
        {
            return Path.GetPathRoot(folder) is { Length: 3 } root ? new DriveInfo(root).VolumeLabel : "";
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException or ArgumentException)
        {
            return "";
        }
    }

    /// <summary>The space this user has left in an existing folder. Null if Windows does not say.</summary>
    public static long? FreeBytes(string folder) =>
        GetDiskFreeSpaceEx(WithSeparator(folder), out var free, out _, out _)
            ? (long)Math.Min(free, long.MaxValue)
            : null;

    /// <summary>
    /// The one true path of something that exists, whatever links or mapped letters lead to it. The path as it
    /// is if there is nothing there.
    /// </summary>
    public static string FinalPath(string path)
    {
        using var handle = CreateFile(path, 0, AnyShare, 0, OpenExisting, BackupSemantics, 0);
        if (handle.IsInvalid) return path;
        var buffer = new char[1024];
        var length = GetFinalPathNameByHandle(handle, buffer, buffer.Length, 0);
        if (length <= 0 || length >= buffer.Length) return path;
        var final = new string(buffer, 0, length);
        if (final.StartsWith(@"\\?\UNC\", StringComparison.OrdinalIgnoreCase)) return @"\\" + final[8..];
        return final.StartsWith(@"\\?\", StringComparison.Ordinal) ? final[4..] : final;
    }

    /// <summary>Whether a path is below a folder. Both are full paths.</summary>
    public static bool IsInside(string path, string folder) =>
        path.StartsWith(WithSeparator(folder), StringComparison.OrdinalIgnoreCase);

    // The root of a drive has one already.
    private static string WithSeparator(string folder) => folder.EndsWith('\\') ? folder : folder + '\\';

    private static DriveType TypeOf(string folder)
    {
        var root = Path.GetPathRoot(folder);
        if (root is null || root.StartsWith(@"\\", StringComparison.Ordinal)) return DriveType.Network;
        try
        {
            return new DriveInfo(root).DriveType;
        }
        catch (ArgumentException)
        {
            return DriveType.Unknown;
        }
    }

    [LibraryImport("kernel32.dll", EntryPoint = "GetDiskFreeSpaceExW", StringMarshalling = StringMarshalling.Utf16)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static partial bool GetDiskFreeSpaceEx(string folder, out ulong available, out ulong total, out ulong free);

    [LibraryImport("kernel32.dll", EntryPoint = "CreateFileW", StringMarshalling = StringMarshalling.Utf16)]
    private static partial SafeFileHandle CreateFile(string name, int access, int share, nint security, int creation,
        int flags, nint template);

    [LibraryImport("kernel32.dll", EntryPoint = "GetFinalPathNameByHandleW", StringMarshalling = StringMarshalling.Utf16)]
    private static partial int GetFinalPathNameByHandle(SafeFileHandle file, [Out] char[] path, int length, int flags);
}
