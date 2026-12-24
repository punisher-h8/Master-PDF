using System.Security.Cryptography;

namespace MasterPdfSync.Core;

/// <summary>A file encrypted with DPAPI for the current Windows user.</summary>
internal static class ProtectedFile
{
    public static byte[]? Read(string path)
    {
        if (!OperatingSystem.IsWindows()) throw new PlatformNotSupportedException();
        if (!File.Exists(path)) return null;
        return ProtectedData.Unprotect(File.ReadAllBytes(path), null, DataProtectionScope.CurrentUser);
    }

    public static void Write(string path, byte[] data)
    {
        if (!OperatingSystem.IsWindows()) throw new PlatformNotSupportedException();
        Directory.CreateDirectory(Path.GetDirectoryName(path)!);
        // Write beside the target and swap, so a crash never leaves a half-written file.
        var temp = path + ".tmp";
        using (var stream = new FileStream(temp, FileMode.Create, FileAccess.Write, FileShare.None))
        {
            stream.Write(ProtectedData.Protect(data, null, DataProtectionScope.CurrentUser));
            stream.Flush(flushToDisk: true);
        }
        File.Move(temp, path, overwrite: true);
    }
}
