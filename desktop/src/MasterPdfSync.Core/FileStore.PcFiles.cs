namespace MasterPdfSync.Core;

/// <summary>
/// The PC files as they are now. Incomplete if a file could not be read yet, being written for example.
/// </summary>
internal record PcScan(IReadOnlyList<RegistryEntry> Listed, bool Incomplete);

// Finding out what is in the folder: the PC's own files, and phone files that were edited, renamed or moved.
public partial class FileStore
{
    private static readonly IReadOnlySet<string> None = new HashSet<string>();

    private readonly SemaphoreSlim _scanTurn = new(1, 1); // Two listings at once would read the same files twice.
    private HashSet<(string FileId, string Name, string Sha256)> _offered; // What the last listing found.

    /// <summary>The list of PC files is not what it was.</summary>
    public event Action? PcFilesChanged;

    public IReadOnlyList<RegistryEntry> ListPcFiles(CancellationToken ct = default) => Scan(None, ct).Listed;

    /// <param name="unsettled">Names of files that are still changing. Their new content is not taken yet.</param>
    internal PcScan Scan(IReadOnlySet<string> unsettled, CancellationToken ct = default)
    {
        PcScan scan;
        bool changed;
        _scanTurn.Wait(ct);
        try
        {
            var hashes = new FileHashes(HashStep);
            while (!TryScan(unsettled, hashes, out scan, out changed)) hashes.ComputeNeeded(ct);
        }
        finally
        {
            _scanTurn.Release();
        }
        if (changed) PcFilesChanged?.Invoke();
        return scan;
    }

    // Returns false, having decided nothing, while hashes are needed.
    private bool TryScan(IReadOnlySet<string> unsettled, FileHashes hashes, out PcScan scan, out bool changed)
    {
        var listed = new List<RegistryEntry>();
        var offered = new HashSet<(string, string, string)>();
        var incomplete = false;
        lock (_gate)
        {
            RequireFolder();
            var files = Pdfs(); // Once: a file renamed between two looks would be lost track of.
            FollowPhoneFiles(files, hashes);
            var present = files.Select(f => f.Name).Concat(ImagePaths()).ToHashSet(StringComparer.OrdinalIgnoreCase);
            // Entries whose file is gone are dropped, whoever they came from.
            var kept = _registry.All().Where(e => present.Contains(e.RelativePath)).ToList();
            foreach (var file in files)
            {
                var index = kept.FindIndex(e => IsAt(e, file.Name));
                var entry = index < 0 ? null : kept[index];
                if (entry is not null && entry.Origin != PcOrigin)
                {
                    kept[index] = unsettled.Contains(file.Name) ? entry : AsItIsNow(entry, file, hashes);
                    incomplete |= !IsContentKnown(kept[index], file);
                    continue;
                }
                if (file.Length > MaxBytes) continue; // Phones do not take these.

                if (entry is null || !Matches(file, entry))
                {
                    // A file that cannot be read yet (still being copied, say) is left for the next listing.
                    // So is a renamed phone file that could not be read a moment ago.
                    if (unsettled.Contains(file.Name) || hashes.Of(file) is not { } sha
                        || (sha != entry?.Sha256 && IsPhoneContent(file, sha, entry, kept)))
                    {
                        incomplete = true;
                        if (entry is not null) offered.Add(Offer(entry)); // Not gone, only being changed.
                        continue;
                    }
                    if (entry is null && PhoneFileNamed(file.Name, sha) is { } namesake)
                    {
                        kept.Add(OfUnknownContent(namesake, file, sha));
                        continue;
                    }
                    entry = new RegistryEntry(entry?.FileId ?? IdOfPcFile(file.Name, sha, kept), file.Name, PcOrigin,
                        null, sha, file.Length, file.LastWriteTimeUtc);
                    if (index < 0) kept.Add(entry);
                    else kept[index] = entry;
                }
                listed.Add(entry);
                offered.Add(Offer(entry));
            }
            scan = new PcScan(listed, incomplete);
            changed = !hashes.AreNeeded && !offered.SetEquals(_offered);
            if (hashes.AreNeeded) return false;
            Update(kept, _registry.Vanished());
            _offered = offered;
        }
        return true;
    }

    /// <summary>
    /// Brings the registry up to date for the day this folder is used again, and saves which folder it is about.
    /// Files copied from here to another folder are then known for what they are. Refused while a phone file
    /// cannot be read, as its copy would be taken for a PC file and offered to other phones.
    /// </summary>
    internal void PrepareToLeave(CancellationToken ct = default)
    {
        try
        {
            Scan(None, ct);
            var unread = _registry.All().FirstOrDefault(e => e.Origin != PcOrigin && KindOf(e) == ItemKind.Pdf
                && new FileInfo(FullPath(e.RelativePath)) is { Exists: true } file && !IsContentKnown(e, file));
            if (unread is not null) throw new FileUnreadableException(unread.RelativePath);
        }
        catch (SyncFolderMissingException)
        {
            // Then it stays as it was last seen.
        }
        _registry.SaveForFolder();
    }

    // Notes what an edited phone file contains now, so that it can be recognised anywhere.
    private static RegistryEntry AsItIsNow(RegistryEntry entry, FileInfo file, FileHashes hashes)
    {
        if (entry.Sha256.Length == 0) // It could not be read when the lost registry was replaced.
            return hashes.Of(file) is { } first ? entry with { Sha256 = first } : entry;
        if (Matches(file, entry))
            return entry.EditedSha256 is null ? entry
                : entry with { EditedSha256 = null, EditedSize = null, EditedWriteUtc = null };
        if (IsContentKnown(entry, file)) return entry;
        return hashes.Of(file) is { } sha
            ? entry with { EditedSha256 = sha, EditedSize = file.Length, EditedWriteUtc = file.LastWriteTimeUtc }
            : entry;
    }

    // Files that are too large do not count, as they are never offered to phones.
    private static bool IsContentKnown(RegistryEntry entry, FileInfo file) => file.Length > MaxBytes
        || (entry.Sha256.Length > 0 && (Matches(file, entry)
            || (entry.EditedSize == file.Length && entry.EditedWriteUtc == file.LastWriteTimeUtc)));

    // Lets phone files that the user renamed or moved within the folder stay phone files, told by their content.
    // One that is gone is remembered, as it may still come back. So are those of folders used before, which may
    // have been copied here. The caller holds the gate. Files whose hash is needed are left as they are.
    private void FollowPhoneFiles(List<FileInfo> files, FileHashes hashes)
    {
        var present = files.Select(f => f.Name).ToHashSet(StringComparer.OrdinalIgnoreCase);
        var entries = _registry.All().ToList();
        var gone = entries.Where(e => IsPhonePdf(e) && !present.Contains(e.RelativePath)).ToList();
        var vanished = _registry.Vanished().Concat(gone.Select(e => e with { VanishedUtc = DateTime.UtcNow })).ToList();
        var elsewhere = _registry.Elsewhere();
        if (vanished.Count == 0 && elsewhere.Count == 0) return;

        entries.RemoveAll(gone.Contains);
        FollowImages(entries, elsewhere, hashes);
        var phonePdfs = elsewhere.Where(IsPhonePdf).ToList();
        foreach (var file in files)
        {
            // Unregistered, or put in the place of a PC file.
            var index = entries.FindIndex(e => IsAt(e, file.Name));
            var entry = index < 0 ? null : entries[index];
            if (entry is not null && (entry.Origin != PcOrigin || Matches(file, entry))) continue;
            var sameSize = vanished.Concat(phonePdfs)
                .Where(e => e.Size == file.Length || e.EditedSize == file.Length).ToList();
            if (sameSize.Count == 0 || hashes.Of(file) is not { } sha || sha == entry?.Sha256) continue;
            var same = sameSize.Where(e => Contains(e, sha)).ToList();
            if ((same.Find(e => IsAt(e, file.Name)) ?? same.FirstOrDefault()) is not { } back) continue;
            if (!IsAt(back, file.Name) && IsPcContent(file.Name, sha, entries, present)) continue;

            vanished.Remove(back); // One of another folder stays known there.
            // Under its old name it is still the item's, unless that has another file by now. Under a new name
            // it is nobody's, so that the item's next version is written under the item's own name.
            var stillOwned = IsAt(back, file.Name) && !IsOwnedAlready(back, entries);
            var found = back with
            {
                FileId = FreeId(back, entries),
                RelativePath = file.Name,
                OwnerItemKey = stillOwned ? back.OwnerItemKey : null,
                FormerItemKey = IsAt(back, file.Name) ? back.FormerItemKey : null,
                VanishedUtc = null,
                Folder = null,
                // One that was edited keeps counting as edited, whatever its times say.
                LastWriteUtc = back.Sha256 != sha && Matches(file, back) ? DateTime.MinValue : back.LastWriteUtc,
            };
            if (index < 0) entries.Add(found);
            else entries[index] = found;
        }
        Update(entries, vanished);
    }

    // Images are never offered, but one copied over with its folder is still the item's.
    private void FollowImages(List<RegistryEntry> entries, IReadOnlyList<RegistryEntry> elsewhere, FileHashes hashes)
    {
        foreach (var image in elsewhere.Where(e => KindOf(e) == ItemKind.Image && e.VanishedUtc is null))
        {
            var file = new FileInfo(FullPath(image.RelativePath));
            if (!file.Exists || file.Length != image.Size || entries.Exists(e => IsAt(e, image.RelativePath))
                || hashes.Of(file) != image.Sha256) continue;
            entries.Add(image with
            {
                FileId = FreeId(image, entries), Folder = null,
                OwnerItemKey = IsOwnedAlready(image, entries) ? null : image.OwnerItemKey,
            });
        }
    }

    private static string FreeId(RegistryEntry entry, List<RegistryEntry> entries) =>
        entries.Exists(e => e.FileId == entry.FileId) ? NewId() : entry.FileId;

    private static bool IsOwnedAlready(RegistryEntry entry, List<RegistryEntry> entries) =>
        entries.Exists(e => e.Origin == entry.Origin && e.OwnerItemKey == entry.OwnerItemKey && KindOf(e) == KindOf(entry));

    private static (string, string, string) Offer(RegistryEntry entry) =>
        (entry.FileId, entry.RelativePath, entry.Sha256);

    private static bool IsPhonePdf(RegistryEntry entry) =>
        entry.Origin != PcOrigin && KindOf(entry) == ItemKind.Pdf && entry.Sha256.Length > 0;

    private static bool Contains(RegistryEntry entry, string sha) => entry.Sha256 == sha || entry.EditedSha256 == sha;

    // The user may have added a file that a phone once sent. It is still a PC file after a rename, or in the
    // place it had in a folder used before.
    private bool IsPcContent(string name, string sha, List<RegistryEntry> entries, HashSet<string> present) =>
        entries.Exists(e => e.Origin == PcOrigin && e.Sha256 == sha && !present.Contains(e.RelativePath))
        || _registry.Elsewhere().Any(e => e.Origin == PcOrigin && e.Sha256 == sha && IsAt(e, name));

    private bool IsPhoneContent(FileInfo file, string sha, RegistryEntry? entry, List<RegistryEntry> kept)
    {
        var known = _registry.Vanished().Concat(_registry.Elsewhere().Where(IsPhonePdf)).Where(e => Contains(e, sha)).ToList();
        if (known.Count == 0) return false;
        var present = kept.Select(e => e.RelativePath).ToHashSet(StringComparer.OrdinalIgnoreCase);
        return known.Exists(e => IsAt(e, file.Name)) || !IsPcContent(file.Name, sha, _registry.All().ToList(), present);
    }

    // The phone file of a folder used before that has this name, if nothing says that the content is the PC's own.
    // It may be that file, edited since it was last seen.
    private RegistryEntry? PhoneFileNamed(string name, string sha)
    {
        var elsewhere = _registry.Elsewhere();
        return elsewhere.Any(e => e.Origin == PcOrigin && e.Sha256 == sha) ? null
            : elsewhere.FirstOrDefault(e => e.Origin != PcOrigin && IsAt(e, name));
    }

    // Nobody's to replace, as it might be a file of the user after all.
    private static RegistryEntry OfUnknownContent(RegistryEntry namesake, FileInfo file, string sha) =>
        new(NewId(), file.Name, namesake.Origin, null, sha, file.Length, DateTime.MinValue,
            EditedSha256: sha, EditedSize: file.Length, EditedWriteUtc: file.LastWriteTimeUtc);

    // A PC file copied here from a folder used before keeps the id phones know it by, so they do not take it
    // for another document.
    private string IdOfPcFile(string name, string sha, IReadOnlyList<RegistryEntry> kept) =>
        _registry.Elsewhere()
            .Where(e => e.Origin == PcOrigin && e.Sha256 == sha && !kept.Any(k => k.FileId == e.FileId))
            .OrderByDescending(e => IsAt(e, name))
            .FirstOrDefault()?.FileId ?? NewId();

    private List<FileInfo> Pdfs()
    {
        try
        {
            return new DirectoryInfo(_paths.FilesDir).EnumerateFiles("*.pdf").ToList();
        }
        catch (DirectoryNotFoundException)
        {
            throw new SyncFolderMissingException(_paths.FilesDir);
        }
    }

    private IEnumerable<string> ImagePaths() => Directory.Exists(_paths.ImagesDir)
        ? Directory.EnumerateFiles(_paths.ImagesDir).Select(f => Path.GetRelativePath(_paths.FilesDir, f))
        : [];

    // The caller holds the gate.
    private void Update(List<RegistryEntry> entries, IReadOnlyList<RegistryEntry> vanished)
    {
        // Had the folder gone away meanwhile, its files would look deleted.
        Require(_registry.Folder.Look(_registry.All()));
        _registry.ReplaceAll(entries, vanished);
    }

    // A first start makes the folder. After that, one that is not there is missing and never replaced, and
    // another one in its place is left alone. The caller holds the gate.
    private void RequireFolder()
    {
        if (_closed) throw new SyncFolderMissingException(_paths.FilesDir);
        var status = _registry.Folder.Look(_registry.All());
        if (status == FolderStatus.Missing && _paths.CreateFilesDir && _registry.IsEmpty)
            Directory.CreateDirectory(_paths.FilesDir);
        else Require(status);
        _registry.Folder.Mark();
    }

    private void Require(FolderStatus status)
    {
        if (status == FolderStatus.NotReady) throw new SyncFolderNotReadyException(_paths.FilesDir);
        if (status != FolderStatus.Ready) throw new SyncFolderMissingException(_paths.FilesDir);
    }
}
