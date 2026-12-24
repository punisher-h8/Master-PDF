using System.Security.Cryptography;

namespace MasterPdfSync.Core;

public enum ItemKind { Pdf, Image }

public enum ReceiveResult { Saved, Unchanged, HashMismatch, TooLarge, Busy }

/// <summary>Writes the files phones send and lists the files the PC offers. Safe to use from several threads.</summary>
public class FileStore
{
    private const long MaxBytes = 500L * 1024 * 1024;
    private const string PcOrigin = "pc";
    private const string PcCopyMark = " (نسخة الكمبيوتر)";
    private const string StagingExtension = ".mpsync-tmp";

    private readonly SyncPaths _paths;
    private readonly FileRegistry _registry;

    // Held while the folder and the registry are changed or compared, so two uploads cannot pick the same
    // name and a listing never sees a phone file before it is registered.
    private readonly Lock _gate = new();

    public FileStore(SyncPaths paths, FileRegistry registry)
    {
        _paths = paths;
        _registry = registry;
        DeleteLeftovers(_paths.FilesDir);
        DeleteLeftovers(_paths.ImagesDir);
    }

    /// <summary>A phone file was written: deviceId and path relative to the files folder.</summary>
    public event Action<string, string>? Received;

    public async Task<ReceiveResult> ReceiveAsync(string deviceId, ItemKind kind, string itemKey, string suggestedTitle,
        string expectedSha256, Stream body, long? contentLength, CancellationToken ct)
    {
        if (contentLength > MaxBytes) return ReceiveResult.TooLarge;

        // Staged beside the target, so the final move is a rename even when Documents is on another drive.
        var folder = kind == ItemKind.Pdf ? _paths.FilesDir : _paths.ImagesDir;
        Directory.CreateDirectory(folder);
        var temp = Path.Combine(folder, $".{Guid.NewGuid():N}{StagingExtension}");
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
            var kept = _registry.All().Where(e => File.Exists(FullPath(e.RelativePath))).ToList();
            var listed = new List<RegistryEntry>();
            Directory.CreateDirectory(_paths.FilesDir);
            foreach (var file in new DirectoryInfo(_paths.FilesDir).EnumerateFiles("*.pdf"))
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
            _registry.ReplaceAll(kept);
            return listed;
        }
    }

    /// <summary>Returns null if there is no PC file with that id.</summary>
    public Stream? OpenPcFile(string fileId)
    {
        var entry = _registry.All().FirstOrDefault(e => e.FileId == fileId && e.Origin == PcOrigin);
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
        File.SetAttributes(temp, FileAttributes.Hidden);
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
        var entry = _registry.All().FirstOrDefault(e => e.Origin == deviceId && e.OwnerItemKey == itemKey
            && KindOf(e) == kind);
        var relativePath = entry?.RelativePath ?? FreePath(kind, title);
        var target = FullPath(relativePath);

        var result = ReceiveResult.Saved;
        try
        {
            var onDisk = new FileInfo(target);
            if (entry is not null && onDisk.Exists)
            {
                if (HashFile(target) == sha) result = ReceiveResult.Unchanged;
                else if (!Matches(onDisk, entry)) File.Move(target, FreePcCopyPath(target));
            }
            if (result == ReceiveResult.Saved)
            {
                File.SetAttributes(temp, FileAttributes.Normal); // The hidden flag would move with the file.
                File.Move(temp, target, overwrite: true);
            }
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            // Windows reports a file held open by another program as either of these.
            return (ReceiveResult.Busy, relativePath);
        }

        var written = new FileInfo(target);
        _registry.Put(new RegistryEntry(entry?.FileId ?? NewId(), relativePath, deviceId, itemKey, sha,
            written.Length, written.LastWriteTimeUtc));
        return (result, relativePath);
    }

    private string FreePath(ItemKind kind, string title)
    {
        var (folder, name) = kind == ItemKind.Pdf
            ? ("", PdfName(title))
            : ("Images", ImageName(title));
        return Path.Combine(folder, FreeName(Path.Combine(_paths.FilesDir, folder), name));
    }

    private static string PdfName(string title) => FileNameSanitizer.Sanitize(
        title.EndsWith(".pdf", StringComparison.OrdinalIgnoreCase) ? title[..^4] : title, ".pdf");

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

    // Staging files that an earlier run did not get to remove.
    private static void DeleteLeftovers(string directory)
    {
        if (!Directory.Exists(directory)) return;
        foreach (var file in Directory.GetFiles(directory, "*" + StagingExtension, new EnumerationOptions { AttributesToSkip = 0 }))
        {
            try
            {
                File.Delete(file);
            }
            catch (Exception e) when (e is IOException or UnauthorizedAccessException)
            {
                // Held by another program; the next start tries again.
            }
        }
    }

    private string FullPath(string relativePath) => Path.Combine(_paths.FilesDir, relativePath);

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
