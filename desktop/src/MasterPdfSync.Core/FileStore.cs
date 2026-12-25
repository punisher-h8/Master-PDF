using System.Security.Cryptography;
using System.Text.RegularExpressions;

namespace MasterPdfSync.Core;

public enum ItemKind { Pdf, Image }

public enum ReceiveResult { Saved, Unchanged, HashMismatch, TooLarge, Busy }

/// <summary>Writes the files phones send and lists the files the PC offers. Safe to use from several threads.</summary>
public partial class FileStore
{
    internal const long MaxBytes = 500L * 1024 * 1024;
    internal const int CopyBufferSize = 81920;
    private const string PcOrigin = "pc";
    private const string PcCopyMark = " (نسخة الكمبيوتر)";
    private const string StagingExtension = ".mpsync-tmp";

    private readonly SyncPaths _paths;
    private readonly FileRegistry _registry;
    private readonly Func<string, bool> _isPaired;

    // Held while the folder and the registry are changed or compared, so two uploads cannot pick the same
    // name and a listing never sees a phone file before it is registered.
    private readonly Lock _gate = new();
    private bool _closed;

    /// <param name="isPaired">Whether the phone with this deviceId is still paired.</param>
    public FileStore(SyncPaths paths, FileRegistry registry, Func<string, bool> isPaired)
    {
        _paths = paths;
        _registry = registry;
        _isPaired = isPaired;
        _offered = _registry.All().Where(e => e.Origin == PcOrigin).Select(Offer).ToHashSet();
        if (_registry.Folder.Look(_registry.All()) != FolderStatus.Ready) return;
        DeleteLeftovers(_paths.FilesDir);
        DeleteLeftovers(_paths.ImagesDir);
    }

    /// <summary>For tests: called again and again while a file is read for its hash.</summary>
    internal Action? HashStep { get; init; }

    /// <summary>A phone file was written: deviceId and path relative to the files folder.</summary>
    public event Action<string, string>? Received;

    /// <summary>
    /// Ends the use of the folder and the registry, once what is being done with them is done. A request that
    /// is still running finds the folder missing.
    /// </summary>
    internal void Close()
    {
        lock (_gate) _closed = true;
    }

    public async Task<ReceiveResult> ReceiveAsync(string deviceId, ItemKind kind, string itemKey, string suggestedTitle,
        string expectedSha256, Stream body, long? contentLength, CancellationToken ct,
        CancellationToken stopping = default)
    {
        if (contentLength > MaxBytes) return ReceiveResult.TooLarge;

        // Staged beside the target, so the final move is a rename even when Documents is on another drive.
        lock (_gate) RequireFolder();
        var folder = kind == ItemKind.Pdf ? _paths.FilesDir : _paths.ImagesDir;
        if (kind == ItemKind.Image) Directory.CreateDirectory(folder);
        var temp = StagingPath(folder);
        try
        {
            var sha = await CopyAndHashAsync(body, temp, ct);
            if (sha is null) return ReceiveResult.TooLarge;
            if (!sha.Equals(expectedSha256, StringComparison.OrdinalIgnoreCase)) return ReceiveResult.HashMismatch;

            using var ended = CancellationTokenSource.CreateLinkedTokenSource(ct, stopping);
            var (result, relativePath) = Commit(temp, sha, deviceId, kind, itemKey, suggestedTitle, ended.Token);
            if (result == ReceiveResult.Saved) Received?.Invoke(deviceId, relativePath);
            return result;
        }
        finally
        {
            TryDelete(temp); // Does nothing once the file has been moved into place.
        }
    }

    /// <summary>
    /// Copies a PDF of the user into the folder and returns the name it got. It is hidden until complete, so a
    /// half-copied file is never listed.
    /// </summary>
    internal async Task<string> AddPcFileAsync(FileInfo source, Action<int> copied, CancellationToken ct)
    {
        lock (_gate) RequireFolder();
        var temp = StagingPath(_paths.FilesDir);
        try
        {
            using var hash = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
            await using (var input = new FileStream(source.FullName, FileMode.Open, FileAccess.Read,
                FileShare.Read | FileShare.Delete))
            await using (var output = new FileStream(temp, FileMode.CreateNew, FileAccess.Write, FileShare.None))
            {
                File.SetAttributes(temp, FileAttributes.Hidden);
                var buffer = new byte[CopyBufferSize];
                int read;
                while ((read = await input.ReadAsync(buffer, ct).ConfigureAwait(false)) > 0)
                {
                    hash.AppendData(buffer, 0, read);
                    await output.WriteAsync(buffer.AsMemory(0, read), ct).ConfigureAwait(false);
                    copied(read);
                }
                output.Flush(flushToDisk: true);
            }
            File.SetLastWriteTimeUtc(temp, source.LastWriteTimeUtc);
            ct.ThrowIfCancellationRequested();
            lock (_gate) return PlacePcFile(temp, source.Name, Convert.ToHexStringLower(hash.GetHashAndReset()));
        }
        finally
        {
            TryDelete(temp); // Does nothing once the file has been moved into place.
        }
    }

    // Registered at once: the user added it, so it is the PC's even if a phone once sent the same content.
    // The caller holds the gate.
    private string PlacePcFile(string temp, string wantedName, string sha)
    {
        RequireFolder();
        FollowPhoneFiles(Pdfs(), new FileHashes()); // A phone file just deleted must not leave its registration to this one.
        var name = FreeName(_paths.FilesDir, wantedName);
        var target = FullPath(name);
        var placed = new FileInfo(temp);
        var (size, writtenUtc) = (placed.Length, placed.LastWriteTimeUtc);
        File.SetAttributes(temp, FileAttributes.Normal); // The hidden flag would move with the file.
        File.Move(temp, target);
        if (size > MaxBytes) return name;
        var entries = _registry.All();
        // A PC file of that name that was just deleted: this is its new version.
        var id = entries.FirstOrDefault(e => IsAt(e, name))?.FileId ?? IdOfPcFile(name, sha, entries);
        _registry.Put(new RegistryEntry(id, name, PcOrigin, null, sha, size, writtenUtc));
        return name;
    }

    /// <summary>Returns null if there is no PC file with that id.</summary>
    internal RegistryEntry? FindPcFile(string fileId) =>
        _registry.All().FirstOrDefault(e => e.FileId == fileId && e.Origin == PcOrigin);

    /// <summary>Returns null if there is no PC file with that id.</summary>
    public Stream? OpenPcFile(string fileId)
    {
        if (FindPcFile(fileId) is not { } entry) return null;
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
        var buffer = new byte[CopyBufferSize];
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

    // Moves the received file into place. Other files are read for this without holding the gate.
    private (ReceiveResult, string relativePath) Commit(string temp, string sha, string deviceId, ItemKind kind,
        string itemKey, string title, CancellationToken ct)
    {
        var hashes = new FileHashes(HashStep);
        while (true)
        {
            try
            {
                lock (_gate) return Commit(temp, sha, deviceId, kind, itemKey, title, hashes);
            }
            catch (HashNeededException)
            {
                hashes.ComputeNeeded(ct);
            }
        }
    }

    // The caller holds the gate. Nothing is changed before every hash that is needed is known.
    private (ReceiveResult, string relativePath) Commit(string temp, string sha, string deviceId, ItemKind kind,
        string itemKey, string title, FileHashes hashes)
    {
        RequireFolder();
        FollowPhoneFiles(Pdfs(), hashes);
        hashes.ThrowIfNeeded();
        var content = new Content(sha, new FileInfo(temp).Length, hashes);
        var owned = _registry.All().FirstOrDefault(e => e.Origin == deviceId && e.OwnerItemKey == itemKey
            && KindOf(e) == kind);
        // A new title that gives another file name: the old file stays as it is and this one gets its own.
        var renamed = owned?.Title is { } oldTitle && !SameName(kind, oldTitle, title);
        var entry = renamed ? null : owned;
        // Saved together with the new owner, so the old file is never unregistered and the item never unowned.
        RegistryEntry[] detached = renamed
            ? [owned! with { OwnerItemKey = null, FormerItemKey = itemKey }] : [];

        if (entry is null && (FindDetached(deviceId, kind, itemKey, title, content)
            ?? (owned is null ? FindLeftBehind(deviceId, kind, title, content) : null)) is { } former)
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
        var adopted = entry is null && IsUnregisteredCopy(relativePath, content);
        if (entry is null && !adopted) relativePath = FreePath(relativePath);
        var target = FullPath(relativePath);

        var result = adopted ? ReceiveResult.Unchanged : ReceiveResult.Saved;
        RegistryEntry[] pcCopy = [];
        // As it will be registered. Not asked for later, when the user may have renamed it already.
        var written = new FileInfo(temp);
        var (size, writtenUtc) = (written.Length, written.LastWriteTimeUtc);
        try
        {
            var onDisk = new FileInfo(target);
            var overwrite = false; // Only our own file, untouched since we wrote it, may be replaced.
            if (entry is not null && onDisk.Exists)
            {
                if (content.IsIn(onDisk)) (result, writtenUtc) = (ReceiveResult.Unchanged, onDisk.LastWriteTimeUtc);
                else if (Matches(onDisk, entry)) overwrite = true;
                else
                {
                    var tooLarge = onDisk.Length > MaxBytes; // It is only kept, never compared.
                    if (hashes.Require(onDisk) is not { } present)
                    {
                        if (!tooLarge) return (ReceiveResult.Busy, relativePath);
                        present = "";
                    }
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

        // We cannot prove we wrote an adopted file, so it is stamped to count as modified until a new version
        // replaces it: the first one then keeps it as the PC copy.
        var unproven = adopted || (result == ReceiveResult.Unchanged && entry?.LastWriteUtc == DateTime.MinValue);
        // An old file that was deleted leaves its path free for the new one, which then replaces its entry.
        var saved = new RegistryEntry(entry?.FileId ?? NewId(), relativePath, deviceId, itemKey, sha,
            size, unproven ? DateTime.MinValue : writtenUtc, title);
        _registry.Put([.. detached.Where(d => !d.RelativePath.Equals(relativePath, StringComparison.OrdinalIgnoreCase)),
            .. pcCopy, saved]);
        return (result, relativePath);
    }

    // A file this item left under an old name, now wanted again with the content it still has.
    private RegistryEntry? FindDetached(string deviceId, ItemKind kind, string itemKey, string title, Content wanted) =>
        _registry.All().FirstOrDefault(e => e.Origin == deviceId && e.FormerItemKey == itemKey && e.Title is { } old
            && KindOf(e) == kind && SameName(kind, old, title) && wanted.IsIn(new FileInfo(FullPath(e.RelativePath))));

    // A file from a pairing that has ended, with the name (perhaps numbered) and the content wanted now: a phone
    // that pairs again gets a new id. Never one of a phone that is still paired, which "unknown" might be.
    private RegistryEntry? FindLeftBehind(string deviceId, ItemKind kind, string title, Content content)
    {
        var wanted = WantedPath(kind, title);
        return _registry.All()
            .Where(e => e.Origin is not (PcOrigin or StateRecovery.UnknownOrigin) && e.Origin != deviceId
                && !_isPaired(e.Origin))
            .Select(e => (Entry: e, Number: NumberOf(e.RelativePath, wanted)))
            .Where(c => c.Number > 0)
            .OrderBy(c => c.Number)
            .Select(c => c.Entry)
            .FirstOrDefault(e => content.IsIn(new FileInfo(FullPath(e.RelativePath))));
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

    private bool IsUnregisteredCopy(string relativePath, Content content) =>
        !_registry.All().Any(e => e.RelativePath.Equals(relativePath, StringComparison.OrdinalIgnoreCase))
        && content.IsIn(new FileInfo(FullPath(relativePath)));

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
    internal static void DeleteLeftovers(string directory)
    {
        if (!Directory.Exists(directory)) return;
        foreach (var file in Directory.GetFiles(directory, "*" + StagingExtension, new EnumerationOptions { AttributesToSkip = 0 }))
            TryDelete(file);
    }

    internal static void TryDelete(string path)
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

    internal static bool IsStaging(string path) => path.EndsWith(StagingExtension, StringComparison.OrdinalIgnoreCase);

    internal static string StagingPath(string folder) =>
        Path.Combine(folder, $".{Guid.NewGuid():N}{StagingExtension}");

    private string FullPath(string relativePath) => Path.Combine(_paths.FilesDir, relativePath);

    // PDFs sit in the files folder itself, images in its subfolder.
    internal static ItemKind KindOf(RegistryEntry entry) =>
        Path.GetDirectoryName(entry.RelativePath) is "" ? ItemKind.Pdf : ItemKind.Image;

    internal static bool Matches(FileInfo file, RegistryEntry entry) =>
        file.Length == entry.Size && file.LastWriteTimeUtc == entry.LastWriteUtc;

    internal static string NewId() => Guid.NewGuid().ToString("N");

    // What was received. Files of another size need not be read to know that they are not it.
    private sealed record Content(string Sha256, long Size, FileHashes Hashes)
    {
        public bool IsIn(FileInfo file) => file.Exists && file.Length == Size && Hashes.Require(file) == Sha256;
    }
}
