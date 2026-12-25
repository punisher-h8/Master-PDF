using System.Security.Cryptography;
using System.Text.Json;

namespace MasterPdfSync.Core;

/// <summary>Sets damaged state files aside, so the app can start fresh instead of failing.</summary>
public static class StateRecovery
{
    internal const string UnknownOrigin = "unknown"; // Never "pc": such a file is not offered to phones.

    /// <summary>
    /// Call before the stores are opened. Returns the names of the state files that were damaged. A file that
    /// cannot be opened at all (locked, say) is not damaged: that exception is left to the caller.
    /// </summary>
    public static IReadOnlyList<string> Run(SyncPaths paths) =>
        [.. RecoverLink(paths), .. RecoverRegistry(paths) ? ["registry.json"] : Array.Empty<string>()];

    /// <summary>The certificate and the phones. The files folder is not needed.</summary>
    internal static IReadOnlyList<string> RecoverLink(SyncPaths paths)
    {
        var damaged = new List<string>();
        var certificate = Path.Combine(paths.StateDir, "cert.bin");
        if (File.Exists(certificate) && !Loads(() => LoadCertificate(paths)))
        {
            File.Move(certificate, BackupPath(certificate));
            damaged.Add("cert.bin");
        }

        var devices = Path.Combine(paths.StateDir, "devices.json");
        if (File.Exists(devices) && !Loads(() => LoadDevices(devices)))
        {
            File.Move(devices, BackupPath(devices));
            damaged.Add("devices.json");
        }
        return damaged;
    }

    internal static bool IsRegistryDamaged(SyncPaths paths)
    {
        var registry = RegistryPath(paths);
        return File.Exists(registry) && !Loads(() => LoadRegistry(registry));
    }

    /// <summary>
    /// Call with the files folder in place, as its files are what a lost registry is rebuilt from. Returns
    /// whether that was needed.
    /// </summary>
    internal static bool RecoverRegistry(SyncPaths paths, CancellationToken ct = default)
    {
        if (!IsRegistryDamaged(paths)) return false;
        var registry = RegistryPath(paths);
        var rebuilt = PdfsOfUnknownOrigin(paths, ct); // Takes the time. Nothing has changed if it is cancelled.
        // Copied and then overwritten: a missing registry would offer phone files to phones as PC files.
        File.Copy(registry, BackupPath(registry));
        FileRegistry.Write(registry, rebuilt);
        return true;
    }

    private static string RegistryPath(SyncPaths paths) => Path.Combine(paths.StateDir, "registry.json");

    private static bool Loads(Action load)
    {
        try
        {
            load();
            return true;
        }
        catch (Exception e) when (e is CryptographicException or JsonException or InvalidDataException)
        {
            return false;
        }
    }

    private static void LoadCertificate(SyncPaths paths)
    {
        using var store = new CertificateStore(paths);
        store.LoadOrCreate();
    }

    // Valid JSON can still lack what the stores rely on.
    private static void LoadDevices(string path)
    {
        var devices = JsonSerializer.Deserialize<List<PairedDevice?>>(ProtectedFile.Read(path)!);
        if (devices is null || !devices.All(d => d is { DeviceId: not null, Name: not null, TokenSha256.Length: 64 }
                && d.TokenSha256.All(char.IsAsciiHexDigit)))
            throw new InvalidDataException();
    }

    private static void LoadRegistry(string path)
    {
        var entries = JsonSerializer.Deserialize<List<RegistryEntry?>>(File.ReadAllBytes(path));
        if (entries is null || !entries.All(e => e is
                { FileId: not null, RelativePath: not null, Origin: not null, Sha256: not null }))
            throw new InvalidDataException();
    }

    private static List<RegistryEntry> PdfsOfUnknownOrigin(SyncPaths paths, CancellationToken ct)
    {
        var folder = new DirectoryInfo(paths.FilesDir);
        if (!folder.Exists) return [];
        return folder.EnumerateFiles("*.pdf")
            .Select(f => new RegistryEntry(Guid.NewGuid().ToString("N"), f.Name, UnknownOrigin, null,
                FileHashes.TryCompute(f.FullName, ct) ?? "", f.Length, f.LastWriteTimeUtc))
            .ToList();
    }

    // "<name>.corrupt", with the time added when an earlier one is there.
    internal static string BackupPath(string path)
    {
        var backup = path + ".corrupt";
        if (!File.Exists(backup)) return backup;
        var stamped = $"{backup}-{DateTime.Now:yyyyMMdd-HHmmss}";
        var candidate = stamped;
        for (var n = 2; File.Exists(candidate); n++) candidate = $"{stamped}-{n}";
        return candidate;
    }
}
