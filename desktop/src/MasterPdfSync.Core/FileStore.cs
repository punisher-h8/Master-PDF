using System.Security.Cryptography;
using System.Text.RegularExpressions;

namespace MasterPdfSync.Core;

public enum ItemKind { Pdf, Image }

public enum ReceiveResult { Saved, Unchanged, HashMismatch, TooLarge, Busy }

/// <summary>Writes the files phones send and lists the files the PC offers. Safe to use from several threads.</summary>
public partial class FileStore
{
    internal const long MaxBytes = 500L * 1024 * 1024;
    private const string PcOrigin = "pc";
    private const string PcCopyMark = " (نسخة الكمبيوتر)";
    private const string StagingExtension = ".mpsync-tmp";

    private readonly SyncPaths _paths;
    private readonly FileRegistry _registry;
    private readonly Func<string, bool> _isPaired;

    // Held while the folder and the registry are changed or compared, so two uploads cannot pick the same
    // name and a listing never sees a phone file before it is registered.
    private readonly Lock _gate = new();

    /// <param name="isPaired">Whether the phone with this deviceId is still paired.</param>
    public FileStore(SyncPaths paths, FileRegistry registry, Func<string, bool> isPaired)
    {
        _paths = paths;
        _registry = registry;
        _isPaired = isPaired;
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
            TryDelete(temp); // Does nothing once the file has been moved into place.
        }
    }

    public IReadOnlyList<RegistryEntry> ListPcFiles()
    {
        lock (_gate)
        {
            Directory.CreateDirectory(_paths.FilesDir);
            FollowPhoneFiles();
            // Entries whose file is gone are dropped, whoever they came from.
            var kept = _registry.All().Where(e => File.Exists(FullPath(e.RelativePath))).ToList();
            var listed = new List<RegistryEntry>();
            foreach (var file in new DirectoryInfo(_paths.FilesDir).EnumerateFiles("*.pdf"))
            {
                var index = kept.FindIndex(e => e.RelativePath.Equals(file.Name, StringComparison.OrdinalIgnoreCase));
                var entry = index < 0 ? null : kept[index];
                if (entry is not null && entry.Origin != PcOrigin)
                {
                    // One that could not be read when the lost registry was replaced.
                    if (entry.Sha256.Length == 0) kept[index] = entry with { Sha256 = TryHash(file.FullName) ?? "" };
                    continue;
                }

                if (entry is null || !Matches(file, entry))
                {
                    // A file that cannot be read yet (still being copied, say) is left for the next listing.
                    if (TryHash(file.FullName) is not { } sha) continue;
                    // A renamed phone file that could not be read a moment ago.
                    if (_registry.Vanished().Any(e => e.Sha256 == sha)) continue;
                    entry = new RegistryEntry(entry?.FileId ?? NewId(), file.Name, PcOrigin, null, sha,
                        file.Length, file.LastWriteTimeUtc);
                    if (index < 0) kept.Add(entry);
                    else kept[index] = entry;
                }
                listed.Add(entry);
            }
            _registry.ReplaceAll(kept, _registry.Vanished());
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

    // Lets phone files that the user renamed or moved within the folder stay phone files, told by their content.
    // One that is gone is remembered, as it may still come back. The caller holds the gate.
    private void FollowPhoneFiles()
    {
        var entries = _registry.All().ToList();
        var gone = entries.Where(e => e.Origin != PcOrigin && KindOf(e) == ItemKind.Pdf && e.Sha256.Length > 0
            && !File.Exists(FullPath(e.RelativePath))).ToList();
        var vanished = _registry.Vanished().Concat(gone.Select(e => e with { VanishedUtc = DateTime.UtcNow })).ToList();
        if (vanished.Count == 0) return;

        entries.RemoveAll(gone.Contains);
        foreach (var file in new DirectoryInfo(_paths.FilesDir).EnumerateFiles("*.pdf"))
        {
            // Unregistered, or put in the place of a PC file.
            var index = entries.FindIndex(e => IsAt(e, file.Name));
            if (index >= 0 && (entries[index].Origin != PcOrigin || Matches(file, entries[index]))) continue;
            if (!vanished.Exists(e => e.Size == file.Length) || TryHash(file.FullName) is not { } sha) continue;
            var same = vanished.Where(e => e.Sha256 == sha).ToList();
            if ((same.Find(e => IsAt(e, file.Name)) ?? same.FirstOrDefault()) is not { } back) continue;

            vanished.Remove(back);
            // Under its old name it is still the item's, unless that has another file by now. Under a new name
            // it is nobody's, so that the item's next version is written under the item's own name.
            var stillOwned = IsAt(back, file.Name) && !entries.Exists(e => e.Origin == back.Origin
                && e.OwnerItemKey == back.OwnerItemKey && KindOf(e) == ItemKind.Pdf);
            var found = back with
            {
                RelativePath = file.Name,
                OwnerItemKey = stillOwned ? back.OwnerItemKey : null,
                FormerItemKey = IsAt(back, file.Name) ? back.FormerItemKey : null,
                VanishedUtc = null,
            };
            if (index < 0) entries.Add(found);
            else entries[index] = found;
        }
        _registry.ReplaceAll(entries, vanished);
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
        FollowPhoneFiles();
        var owned = _registry.All().FirstOrDefault(e => e.Origin == deviceId && e.OwnerItemKey == itemKey
            && KindOf(e) == kind);
        // A new title that gives another file name: the old file stays as it is and this one gets its own.
        var renamed = owned?.Title is { } oldTitle && !SameName(kind, oldTitle, title);
        var entry = renamed ? null : owned;
        // Saved together with the new owner, so the old file is never unregistered and the item never unowned.
        RegistryEntry[] detached = renamed
            ? [owned! with { OwnerItemKey = null, FormerItemKey = itemKey }] : [];

        if (entry is null && (FindDetached(deviceId, kind, itemKey, title, sha)
            ?? (owned is null ? FindLeftBehind(deviceId, kind, title, sha) : null)) is { } former)
        {
            // Its stamp is kept: whatever protected the file before still does.
            _registry.Put([.. detached,
                former with
                {
                    Origin = deviceId, OwnerItemKey = itemKey, Sha256 = sha, Title = title, FormerItemKey = null,
                }]);
            return (ReceiveResult.Unchanged, former.RelativePath);
        }

        var relativePath = entry?.RelativePath ?? WantedPath(kind, title);
        // An identical file nobody owns is this item's, left behind when the registry was not saved.
        var adopted = entry is null && IsUnregisteredCopy(relativePath, sha);
        if (entry is null && !adopted) relativePath = FreePath(relativePath);
        var target = FullPath(relativePath);

        var result = adopted ? ReceiveResult.Unchanged : ReceiveResult.Saved;
        RegistryEntry[] pcCopy = [];
        try
        {
            var onDisk = new FileInfo(target);
            var overwrite = false; // Only our own file, untouched since we wrote it, may be replaced.
            if (entry is not null && onDisk.Exists)
            {
                var present = HashFile(target);
                if (present == sha) result = ReceiveResult.Unchanged;
                else if (Matches(onDisk, entry)) overwrite = true;
                else
                {
                    // Still a phone's document, so it is registered as one and not offered to phones.
                    var copy = FreePcCopyPath(target);
                    File.Move(target, copy);
                    pcCopy = [new RegistryEntry(NewId(), Path.GetRelativePath(_paths.FilesDir, copy), deviceId, null,
                        present, onDisk.Length, onDisk.LastWriteTimeUtc)];
                }
            }
            if (result == ReceiveResult.Saved)
            {
                File.SetAttributes(temp, FileAttributes.Normal); // The hidden flag would move with the file.
                File.Move(temp, target, overwrite);
            }
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            // Windows reports a file held open by another program as either of these.
            if (pcCopy.Length > 0) _registry.Put(pcCopy);
            return (ReceiveResult.Busy, relativePath);
        }

        var written = new FileInfo(target);
        // We cannot prove we wrote an adopted file, so it is stamped to count as modified until a new version
        // replaces it: the first one then keeps it as the PC copy.
        var unproven = adopted || (result == ReceiveResult.Unchanged && entry?.LastWriteUtc == DateTime.MinValue);
        // An old file that was deleted leaves its path free for the new one, which then replaces its entry.
        var saved = new RegistryEntry(entry?.FileId ?? NewId(), relativePath, deviceId, itemKey, sha,
            written.Length, unproven ? DateTime.MinValue : written.LastWriteTimeUtc, title);
        _registry.Put([.. detached.Where(d => !d.RelativePath.Equals(relativePath, StringComparison.OrdinalIgnoreCase)),
            .. pcCopy, saved]);
        return (result, relativePath);
    }

    // A file this item left under an old name, now wanted again with the content it still has.
    private RegistryEntry? FindDetached(string deviceId, ItemKind kind, string itemKey, string title, string sha) =>
        _registry.All().FirstOrDefault(e => e.Origin == deviceId && e.FormerItemKey == itemKey && e.Title is { } old
            && KindOf(e) == kind && SameName(kind, old, title) && TryHash(FullPath(e.RelativePath)) == sha);

    // A file from a pairing that has ended, with the name (perhaps numbered) and the content wanted now: a phone
    // that pairs again gets a new id. Never one of a phone that is still paired, which "unknown" might be.
    private RegistryEntry? FindLeftBehind(string deviceId, ItemKind kind, string title, string sha)
    {
        var wanted = WantedPath(kind, title);
        return _registry.All()
            .Where(e => e.Origin is not (PcOrigin or StateRecovery.UnknownOrigin) && e.Origin != deviceId
                && !_isPaired(e.Origin))
            .Select(e => (Entry: e, Number: NumberOf(e.RelativePath, wanted)))
            .Where(c => c.Number > 0)
            .OrderBy(c => c.Number)
            .Select(c => c.Entry)
            .FirstOrDefault(e => TryHash(FullPath(e.RelativePath)) == sha);
    }

    // 1 for the wanted path itself, n for the one FreePath gives as "name (n)", 0 for any other.
    private static int NumberOf(string path, string wanted)
    {
        if (path.Equals(wanted, StringComparison.OrdinalIgnoreCase)) return 1;
        var counter = Counter().Match(Path.GetFileNameWithoutExtension(path));
        if (!counter.Success || !int.TryParse(counter.Groups[1].Value, out var n) || n < 2) return 0;
        var numbered = Path.Combine(Path.GetDirectoryName(wanted)!, FileNameSanitizer.WithCounter(Path.GetFileName(wanted), n));
        return path.Equals(numbered, StringComparison.OrdinalIgnoreCase) ? n : 0;
    }

    [GeneratedRegex(@" \(([0-9]+)\)$")]
    private static partial Regex Counter();

    private static bool IsAt(RegistryEntry entry, string relativePath) =>
        entry.RelativePath.Equals(relativePath, StringComparison.OrdinalIgnoreCase);

    // File names ignore case on Windows.
    private static bool SameName(ItemKind kind, string title, string other) =>
        WantedPath(kind, title).Equals(WantedPath(kind, other), StringComparison.OrdinalIgnoreCase);

    // Where a new item would go if the name were free.
    private static string WantedPath(ItemKind kind, string title) => kind == ItemKind.Pdf
        ? PdfName(title)
        : Path.Combine("Images", ImageName(title));

    private string FreePath(string wantedPath)
    {
        var folder = Path.GetDirectoryName(wantedPath)!;
        return Path.Combine(folder, FreeName(Path.Combine(_paths.FilesDir, folder), Path.GetFileName(wantedPath)));
    }

    private bool IsUnregisteredCopy(string relativePath, string sha) =>
        File.Exists(FullPath(relativePath))
        && !_registry.All().Any(e => e.RelativePath.Equals(relativePath, StringComparison.OrdinalIgnoreCase))
        && TryHash(FullPath(relativePath)) == sha;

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
            TryDelete(file);
    }

    private static void TryDelete(string path)
    {
        try
        {
            File.Delete(path);
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            // Held by another program; the next start removes it.
        }
    }

    private string FullPath(string relativePath) => Path.Combine(_paths.FilesDir, relativePath);

    // PDFs sit in the files folder itself, images in its subfolder.
    private static ItemKind KindOf(RegistryEntry entry) =>
        Path.GetDirectoryName(entry.RelativePath) is "" ? ItemKind.Pdf : ItemKind.Image;

    private static bool Matches(FileInfo file, RegistryEntry entry) =>
        file.Length == entry.Size && file.LastWriteTimeUtc == entry.LastWriteUtc;

    private static string NewId() => Guid.NewGuid().ToString("N");

    // Not sharing write access makes a file that is still being written fail here.
    private static string HashFile(string path)
    {
        using var stream = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.Read | FileShare.Delete);
        return Convert.ToHexStringLower(SHA256.HashData(stream));
    }

    internal static string? TryHash(string path)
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
