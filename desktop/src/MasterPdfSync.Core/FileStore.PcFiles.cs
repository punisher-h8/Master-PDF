namespace MasterPdfSync.Core;

/// <summary>
/// The PC files as they are now. Incomplete if a file could not be read yet, being written for example.
/// </summary>
internal record PcScan(IReadOnlyList<RegistryEntry> Listed, bool Incomplete);

// Finding out what is in the folder: the PC's own files, and phone files that were renamed or moved.
public partial class FileStore
{
    private static readonly IReadOnlySet<string> None = new HashSet<string>();

    private HashSet<(string FileId, string Name, string Sha256)> _offered; // What the last listing found.

    /// <summary>The list of PC files is not what it was.</summary>
    public event Action? PcFilesChanged;

    public IReadOnlyList<RegistryEntry> ListPcFiles() => Scan(None).Listed;

    /// <param name="unsettled">Names of files that are still changing. Their new content is not taken yet.</param>
    internal PcScan Scan(IReadOnlySet<string> unsettled)
    {
        var listed = new List<RegistryEntry>();
        var incomplete = false;
        bool changed;
        lock (_gate)
        {
            RequireFolder();
            FollowPhoneFiles();
            var files = Pdfs();
            var present = files.Select(f => f.Name).Concat(ImagePaths()).ToHashSet(StringComparer.OrdinalIgnoreCase);
            // Entries whose file is gone are dropped, whoever they came from.
            var kept = _registry.All().Where(e => present.Contains(e.RelativePath)).ToList();
            var offered = new HashSet<(string, string, string)>();
            foreach (var file in files)
            {
                var index = kept.FindIndex(e => IsAt(e, file.Name));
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
                    // So is a renamed phone file that could not be read a moment ago.
                    if (unsettled.Contains(file.Name) || TryHash(file.FullName) is not { } sha || IsKnownPhoneFile(sha))
                    {
                        incomplete = true;
                        if (entry is not null) offered.Add(Offer(entry)); // Not gone, only being changed.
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
            Update(kept, _registry.Vanished());
            changed = !offered.SetEquals(_offered);
            _offered = offered;
        }
        if (changed) PcFilesChanged?.Invoke();
        return new PcScan(listed, incomplete);
    }

    /// <summary>
    /// Brings the registry up to date for the day this folder is used again, and saves which folder it is about.
    /// Files copied from here to another folder are then known for what they are.
    /// </summary>
    internal void PrepareToLeave()
    {
        try
        {
            Scan(None);
            lock (_gate) Update(_registry.All().Select(WithPresentContent).ToList(), _registry.Vanished());
        }
        catch (SyncFolderMissingException)
        {
            // Then it stays as it was last seen.
        }
        _registry.SaveForFolder();
    }

    // A phone file that was edited on the PC is told by its edited content from now on. It still counts as edited.
    private RegistryEntry WithPresentContent(RegistryEntry entry)
    {
        if (entry.Origin == PcOrigin || KindOf(entry) != ItemKind.Pdf) return entry;
        var file = new FileInfo(FullPath(entry.RelativePath));
        if (!file.Exists || Matches(file, entry) || TryHash(file.FullName) is not { } sha) return entry;
        return entry with
        {
            Sha256 = sha, Size = file.Length,
            LastWriteUtc = file.LastWriteTimeUtc == entry.LastWriteUtc ? DateTime.MinValue : entry.LastWriteUtc,
        };
    }

    // Lets phone files that the user renamed or moved within the folder stay phone files, told by their content.
    // One that is gone is remembered, as it may still come back. So are those of folders used before, which may
    // have been copied here. The caller holds the gate.
    private void FollowPhoneFiles()
    {
        var files = Pdfs();
        var present = files.Select(f => f.Name).ToHashSet(StringComparer.OrdinalIgnoreCase);
        var entries = _registry.All().ToList();
        var gone = entries.Where(e => e.Origin != PcOrigin && KindOf(e) == ItemKind.Pdf && e.Sha256.Length > 0
            && !present.Contains(e.RelativePath)).ToList();
        var vanished = _registry.Vanished().Concat(gone.Select(e => e with { VanishedUtc = DateTime.UtcNow })).ToList();
        var elsewhere = _registry.Elsewhere().Where(IsPhonePdf).ToList();
        if (vanished.Count == 0 && elsewhere.Count == 0) return;

        entries.RemoveAll(gone.Contains);
        foreach (var file in files)
        {
            // Unregistered, or put in the place of a PC file.
            var index = entries.FindIndex(e => IsAt(e, file.Name));
            if (index >= 0 && (entries[index].Origin != PcOrigin || Matches(file, entries[index]))) continue;
            var sameSize = vanished.Concat(elsewhere).Where(e => e.Size == file.Length).ToList();
            if (sameSize.Count == 0 || TryHash(file.FullName) is not { } sha) continue;
            var same = sameSize.Where(e => e.Sha256 == sha).ToList();
            if ((same.Find(e => IsAt(e, file.Name)) ?? same.FirstOrDefault()) is not { } back) continue;

            vanished.Remove(back); // One of another folder stays known there.
            // Under its old name it is still the item's, unless that has another file by now. Under a new name
            // it is nobody's, so that the item's next version is written under the item's own name.
            var stillOwned = IsAt(back, file.Name) && !entries.Exists(e => e.Origin == back.Origin
                && e.OwnerItemKey == back.OwnerItemKey && KindOf(e) == ItemKind.Pdf);
            var found = back with
            {
                FileId = entries.Exists(e => e.FileId == back.FileId) ? NewId() : back.FileId,
                RelativePath = file.Name,
                OwnerItemKey = stillOwned ? back.OwnerItemKey : null,
                FormerItemKey = IsAt(back, file.Name) ? back.FormerItemKey : null,
                VanishedUtc = null,
                Folder = null,
            };
            if (index < 0) entries.Add(found);
            else entries[index] = found;
        }
        Update(entries, vanished);
    }

    private static (string, string, string) Offer(RegistryEntry entry) =>
        (entry.FileId, entry.RelativePath, entry.Sha256);

    private static bool IsPhonePdf(RegistryEntry entry) =>
        entry.Origin != PcOrigin && KindOf(entry) == ItemKind.Pdf && entry.Sha256.Length > 0;

    private bool IsKnownPhoneFile(string sha) =>
        _registry.Vanished().Any(e => e.Sha256 == sha)
        || _registry.Elsewhere().Any(e => IsPhonePdf(e) && e.Sha256 == sha);

    // A PC file copied here from a folder used before keeps the id phones know it by, so they do not take it
    // for another document.
    private string IdOfPcFile(string name, string sha, List<RegistryEntry> kept) =>
        _registry.Elsewhere()
            .Where(e => e.Origin == PcOrigin && e.Sha256 == sha && !kept.Exists(k => k.FileId == e.FileId))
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
        if (!Directory.Exists(_paths.FilesDir)) throw new SyncFolderMissingException(_paths.FilesDir);
        _registry.ReplaceAll(entries, vanished);
    }

    // A first start makes the folder. After that, one that is not there is missing and never replaced.
    // The caller holds the gate.
    private void RequireFolder()
    {
        if (_closed) throw new SyncFolderMissingException(_paths.FilesDir);
        if (Directory.Exists(_paths.FilesDir)) return;
        if (!_paths.CreateFilesDir || !_registry.IsEmpty) throw new SyncFolderMissingException(_paths.FilesDir);
        Directory.CreateDirectory(_paths.FilesDir);
    }
}
