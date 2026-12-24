using System.Security.Cryptography;

namespace MasterPdfSync.Core;

public enum ItemKind { Pdf, Image }

public enum ReceiveResult { Saved, Unchanged, HashMismatch, TooLarge, Busy }

/// <summary>Writes the files phones send and lists the files the PC offers. Safe to use from several threads.</summary>
public class FileStore(SyncPaths paths, FileRegistry registry)
{
    private const long MaxBytes = 500L * 1024 * 1024;
    private const string PcOrigin = "pc";
    private const string PcCopyMark = " (نسخة الكمبيوتر)";

    // Held while the folder and the registry are changed or compared, so two uploads cannot pick the same
    // name and a listing never sees a phone file before it is registered.
    private readonly Lock _gate = new();

    /// <summary>A phone file was written: deviceId and path relative to the files folder.</summary>
    public event Action<string, string>? Received;

    public async Task<ReceiveResult> ReceiveAsync(string deviceId, ItemKind kind, string itemKey, string suggestedTitle,
        string expectedSha256, Stream body, long? contentLength, CancellationToken ct)
    {
        if (contentLength > MaxBytes) return ReceiveResult.TooLarge;

        var tempDir = Path.Combine(paths.StateDir, "tmp");
        Directory.CreateDirectory(tempDir);
        var temp = Path.Combine(tempDir, Guid.NewGuid().ToString("N"));
        try
        {
            var sha = await CopyAndHashAsync(body, temp, ct);
            if (sha is null) return ReceiveResult.TooLarge;
            if (!sha.Equals(expectedSha256, StringComparison.OrdinalIgnoreCase)) return ReceiveResult.HashMismatch;

            ReceiveResult result;
            string relativePath;
            lock (_gate) (result, relativePath) = Commit(temp, sha, deviceId, kind, itemKey, suggestedTitle);
            if (result == ReceiveResult.Saved) Received?.Invoke(deviceId, relativePath);
            return result;
        }
        finally
        {
            File.Delete(temp); // Does nothing once the file has been moved into place.
        }
    }

    public IReadOnlyList<RegistryEntry> ListPcFiles()
    {
        lock (_gate)
        {
            // Entries whose file is gone are dropped, whoever they came from.
            var kept = registry.All().Where(e => File.Exists(FullPath(e.RelativePath))).ToList();
            var listed = new List<RegistryEntry>();
            Directory.CreateDirectory(paths.FilesDir);
            foreach (var file in new DirectoryInfo(paths.FilesDir).EnumerateFiles("*.pdf"))
            {
                var index = kept.FindIndex(e => e.RelativePath.Equals(file.Name, StringComparison.OrdinalIgnoreCase));
                var entry = index < 0 ? null : kept[index];
                if (entry is not null && entry.Origin != PcOrigin) continue;

                if (entry is null || !Matches(file, entry))
                {
                    // A file that cannot be read yet (still being copied, say) is left for the next listing.
                    if (TryHash(file.FullName) is not { } sha) continue;
                    entry = new RegistryEntry(entry?.FileId ?? NewId(), file.Name, PcOrigin, null, sha,
                        file.Length, file.LastWriteTimeUtc);
                    if (index < 0) kept.Add(entry);
                    else kept[index] = entry;
                }
                listed.Add(entry);
            }
            registry.ReplaceAll(kept);
            return listed;
        }
    }

    /// <summary>Returns null if there is no PC file with that id.</summary>
    public Stream? OpenPcFile(string fileId)
    {
        var entry = registry.All().FirstOrDefault(e => e.FileId == fileId && e.Origin == PcOrigin);
        if (entry is null) return null;
        try
        {
            return new FileStream(FullPath(entry.RelativePath), FileMode.Open, FileAccess.Read,
                FileShare.ReadWrite | FileShare.Delete);
        }
        catch (Exception e) when (e is FileNotFoundException or DirectoryNotFoundException)
        {
            return null;
        }
    }

    // Returns null once the body is larger than the limit.
    private static async Task<string?> CopyAndHashAsync(Stream body, string temp, CancellationToken ct)
    {
        using var hash = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
        await using var output = new FileStream(temp, FileMode.CreateNew, FileAccess.Write, FileShare.None);
        var buffer = new byte[81920];
        long total = 0;
        int read;
        while ((read = await body.ReadAsync(buffer, ct)) > 0)
        {
            total += read;
            if (total > MaxBytes) return null;
            hash.AppendData(buffer, 0, read);
            await output.WriteAsync(buffer.AsMemory(0, read), ct);
        }
        output.Flush(flushToDisk: true);
        return Convert.ToHexStringLower(hash.GetHashAndReset());
    }

    // Moves the received file into place. The caller holds the gate.
    private (ReceiveResult, string relativePath) Commit(string temp, string sha, string deviceId, ItemKind kind,
        string itemKey, string title)
    {
        var entry = registry.All().FirstOrDefault(e => e.Origin == deviceId && e.OwnerItemKey == itemKey
            && KindOf(e) == kind);
        var relativePath = entry?.RelativePath ?? FreePath(kind, title);
        var target = FullPath(relativePath);
        Directory.CreateDirectory(Path.GetDirectoryName(target)!);

        var result = ReceiveResult.Saved;
        try
        {
            var onDisk = new FileInfo(target);
            if (entry is not null && onDisk.Exists)
            {
                if (HashFile(target) == sha) result = ReceiveResult.Unchanged;
                else if (!Matches(onDisk, entry)) File.Move(target, FreePcCopyPath(target));
            }
            if (result == ReceiveResult.Saved) File.Move(temp, target, overwrite: true);
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            // Windows reports a file held open by another program as either of these.
            return (ReceiveResult.Busy, relativePath);
        }

        var written = new FileInfo(target);
        registry.Put(new RegistryEntry(entry?.FileId ?? NewId(), relativePath, deviceId, itemKey, sha,
            written.Length, written.LastWriteTimeUtc));
        return (result, relativePath);
    }

    private string FreePath(ItemKind kind, string title)
    {
        var (folder, name) = kind == ItemKind.Pdf
            ? ("", FileNameSanitizer.Sanitize(title, ".pdf"))
            : ("Images", ImageName(title));
        return Path.Combine(folder, FreeName(Path.Combine(paths.FilesDir, folder), name));
    }

    private static string ImageName(string displayName)
    {
        var extension = Path.GetExtension(displayName);
        var stem = displayName[..^extension.Length];
        var known = extension.ToLowerInvariant() is ".jpg" or ".jpeg" or ".png";
        return FileNameSanitizer.Sanitize(stem, known ? extension : ".jpg");
    }

    private static string FreePcCopyPath(string target)
    {
        var directory = Path.GetDirectoryName(target)!;
        var name = FileNameSanitizer.Sanitize(Path.GetFileNameWithoutExtension(target),
            PcCopyMark + Path.GetExtension(target));
        return Path.Combine(directory, FreeName(directory, name));
    }

    private static string FreeName(string directory, string name)
    {
        var candidate = name;
        for (var n = 2; Path.Exists(Path.Combine(directory, candidate)); n++)
            candidate = FileNameSanitizer.WithCounter(name, n);
        return candidate;
    }

    private string FullPath(string relativePath) => Path.Combine(paths.FilesDir, relativePath);

    // PDFs sit in the files folder itself, images in its subfolder.
    private static ItemKind KindOf(RegistryEntry entry) =>
        Path.GetDirectoryName(entry.RelativePath) is "" ? ItemKind.Pdf : ItemKind.Image;

    private static bool Matches(FileInfo file, RegistryEntry entry) =>
        file.Length == entry.Size && file.LastWriteTimeUtc == entry.LastWriteUtc;

    private static string NewId() => Guid.NewGuid().ToString("N");

    private static string HashFile(string path)
    {
        using var stream = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete);
        return Convert.ToHexStringLower(SHA256.HashData(stream));
    }

    private static string? TryHash(string path)
    {
        try
        {
            return HashFile(path);
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            return null;
        }
    }
}
