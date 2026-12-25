using System.Security.Cryptography;

namespace MasterPdfSync.Core;

/// <summary>The files could not be moved. Everything is in the old folder as before.</summary>
/// <param name="fileName">The file it failed at, if it was one.</param>
public class FolderMoveException(string? fileName, Exception cause) : IOException(cause.Message, cause)
{
    public string? FileName => fileName;
}

/// <summary>
/// Moves the program's files to another folder. The originals are deleted only after everything was copied and
/// compared and the new folder was saved as the one to use. Until then any failure is undone. Nothing else may
/// use the folder or the registry meanwhile.
/// </summary>
internal sealed class FolderMove(SyncPaths from, SyncPaths to, FileRegistry registry, Action saveSetting,
    SyncFolder? target = null)
{
    private sealed record Copy(string RelativePath, FileInfo Source, string Staged)
    {
        public bool InPlace { get; set; }
    }

    private readonly List<Copy> _copies = [];
    private readonly NewFolders _folders = new();
    private readonly SyncFolder _target = target ?? new SyncFolder(to);

    /// <summary>For tests: called with each copy before it is compared.</summary>
    internal Action<string>? Copied { get; set; }

    /// <summary>
    /// Returns how many files stayed in the old folder: ones that are open in another program, or that were
    /// changed or added meanwhile.
    /// </summary>
    /// <param name="progress">Told how much is done, from 0 to 1.</param>
    public int Run(Action<double> progress, CancellationToken ct)
    {
        _target.MakeDistinctFrom(registry.Folder);
        var remembered = registry.For(_target);
        var wasMarked = _target.IsMarked;
        string? at = null;
        try
        {
            _folders.Add(to.FilesDir);
            // From an attempt that was cut off, by a power failure say.
            FileStore.DeleteLeftovers(to.FilesDir);
            FileStore.DeleteLeftovers(to.ImagesDir);

            var files = ManagedFiles.In(from).Select(f => (Path: f, Info: new FileInfo(Path.Combine(from.FilesDir, f))))
                .ToList();
            var total = Math.Max(1, 2 * files.Sum(f => f.Info.Length)); // Written once and read once.
            long done = 0;
            foreach (var (path, info) in files)
            {
                at = path;
                CopyAndCompare(path, info, bytes => progress((double)(done += bytes) / total), ct);
            }
            foreach (var copy in _copies)
            {
                at = copy.RelativePath;
                PutInPlace(copy);
            }
            at = null;
            ct.ThrowIfCancellationRequested();
            _target.Mark();
            registry.ReplaceFor(_target, EntriesThere(remembered));
            saveSetting();
        }
        catch (Exception e)
        {
            Undo(remembered, wasMarked);
            if (e is OperationCanceledException) throw;
            throw new FolderMoveException(at, e);
        }
        progress(1);
        return DeleteOriginals();
    }

    private void CopyAndCompare(string path, FileInfo source, Action<int> step, CancellationToken ct)
    {
        var target = Path.Combine(to.FilesDir, path);
        _folders.Add(Path.GetDirectoryName(target)!);
        var copy = new Copy(path, source, FileStore.StagingPath(Path.GetDirectoryName(target)!));
        _copies.Add(copy);
        var buffer = new byte[FileStore.CopyBufferSize];
        string written;
        // A file that is still being written cannot be opened like this.
        using (var input = new FileStream(source.FullName, FileMode.Open, FileAccess.Read, FileShare.Read | FileShare.Delete))
        using (var output = new FileStream(copy.Staged, FileMode.CreateNew, FileAccess.Write, FileShare.None))
        using (var hash = IncrementalHash.CreateHash(HashAlgorithmName.SHA256))
        {
            source.Refresh(); // What it is now, so that a later change is noticed.
            File.SetAttributes(copy.Staged, FileAttributes.Hidden);
            int read;
            while ((read = input.Read(buffer)) > 0)
            {
                ct.ThrowIfCancellationRequested();
                hash.AppendData(buffer, 0, read);
                output.Write(buffer, 0, read);
                step(read);
            }
            output.Flush(flushToDisk: true);
            written = Convert.ToHexStringLower(hash.GetHashAndReset());
        }
        File.SetLastWriteTimeUtc(copy.Staged, source.LastWriteTimeUtc);
        Copied?.Invoke(copy.Staged);

        using var again = new FileStream(copy.Staged, FileMode.Open, FileAccess.Read, FileShare.Read);
        using var check = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
        int count;
        while ((count = again.Read(buffer)) > 0)
        {
            ct.ThrowIfCancellationRequested();
            check.AppendData(buffer, 0, count);
            step(count);
        }
        if (Convert.ToHexStringLower(check.GetHashAndReset()) != written)
            throw new IOException("The copy is not the same as the original.");
    }

    private void PutInPlace(Copy copy)
    {
        var target = Path.Combine(to.FilesDir, copy.RelativePath);
        File.SetAttributes(copy.Staged, FileAttributes.Normal);
        File.Move(copy.Staged, target); // Fails if the name was taken meanwhile.
        copy.InPlace = true;
        if (copy.Source.IsReadOnly) File.SetAttributes(target, FileAttributes.ReadOnly);
    }

    // The registry entries for the new folder, together with those of files that were there before.
    private List<RegistryEntry> EntriesThere(IReadOnlyList<RegistryEntry> remembered)
    {
        var copies = _copies.ToDictionary(c => c.RelativePath, StringComparer.OrdinalIgnoreCase);
        var entries = registry.All()
            .Select(e => copies.TryGetValue(e.RelativePath, out var copy) ? Restamp(e, copy) : e)
            .Concat(registry.Vanished()).ToList();
        var ids = entries.Select(e => e.FileId).ToHashSet();
        var owned = entries.Where(e => e.OwnerItemKey is not null && e.VanishedUtc is null).Select(Owner).ToHashSet();
        entries.AddRange(remembered.Select(e =>
        {
            if (!ids.Add(e.FileId)) e = e with { FileId = FileStore.NewId() };
            // The item has its file among those that came.
            if (owned.Contains(Owner(e))) e = e with { OwnerItemKey = null, FormerItemKey = e.OwnerItemKey };
            // Its place is taken, so it is gone from there. It may have another name by now.
            return e.VanishedUtc is null && copies.ContainsKey(e.RelativePath)
                ? e with { VanishedUtc = DateTime.UtcNow } : e;
        }).Where(e => e.VanishedUtc is null || (e.Origin != "pc" && FileStore.KindOf(e) == ItemKind.Pdf)));
        return entries;
    }

    private static (string, string?, ItemKind) Owner(RegistryEntry entry) =>
        (entry.Origin, entry.OwnerItemKey, FileStore.KindOf(entry));

    // Some drives keep coarser times. An untouched file must still count as untouched there, and an edited
    // one as edited.
    private RegistryEntry Restamp(RegistryEntry entry, Copy copy)
    {
        var there = new FileInfo(Path.Combine(to.FilesDir, copy.RelativePath));
        if (FileStore.Matches(copy.Source, entry)) return entry with { LastWriteUtc = there.LastWriteTimeUtc };
        return FileStore.Matches(there, entry) ? entry with { LastWriteUtc = DateTime.MinValue } : entry;
    }

    private void Undo(IReadOnlyList<RegistryEntry> remembered, bool wasMarked)
    {
        foreach (var copy in _copies)
            Delete(copy.InPlace ? Path.Combine(to.FilesDir, copy.RelativePath) : copy.Staged);
        if (!wasMarked) _target.TryDeleteMarker();
        _folders.RemoveEmpty();
        try
        {
            if (!registry.For(_target).SequenceEqual(remembered)) registry.ReplaceFor(_target, remembered);
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            // What it says about the other folder does no harm: it is only used for files with the same content.
        }
    }

    private int DeleteOriginals()
    {
        foreach (var copy in _copies)
        {
            var now = new FileInfo(copy.Source.FullName);
            if (now.Exists && now.Length == copy.Source.Length && now.LastWriteTimeUtc == copy.Source.LastWriteTimeUtc)
                Delete(now.FullName);
        }
        try
        {
            RemoveEmptyFolders(from.ImagesDir);
            var left = ManagedFiles.In(from).ToHashSet(StringComparer.OrdinalIgnoreCase);
            // Those that stayed are still what they were, should the folder be used again.
            registry.ReplaceAll(registry.All().Where(e => left.Contains(e.RelativePath)).ToList(), []);
            if (left.Count == 0) registry.Folder.TryDeleteMarker(); // It is not a sync folder any more.
            return left.Count;
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            return 0; // The old drive went away. The files are safe in the new folder.
        }
    }

    private static void RemoveEmptyFolders(string folder)
    {
        if (!Directory.Exists(folder) || new DirectoryInfo(folder).LinkTarget is not null) return;
        foreach (var sub in Directory.GetDirectories(folder)) RemoveEmptyFolders(sub);
        if (!Directory.EnumerateFileSystemEntries(folder).Any()) Directory.Delete(folder);
    }

    private static void Delete(string path)
    {
        var attributes = File.Exists(path) ? File.GetAttributes(path) : default;
        try
        {
            if (attributes.HasFlag(FileAttributes.ReadOnly)) File.SetAttributes(path, FileAttributes.Normal);
            File.Delete(path);
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            // Open in another program, so it stays, as it was.
            if (attributes.HasFlag(FileAttributes.ReadOnly) && File.Exists(path)) File.SetAttributes(path, attributes);
        }
    }
}
