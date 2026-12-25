using System.Text.Json;

namespace MasterPdfSync.Core;

internal enum FolderStatus
{
    Ready,
    Missing,
    /// <summary>Something is there, but it is another drive or folder.</summary>
    Different,
    /// <summary>The marker cannot be read yet, so it may be either.</summary>
    NotReady,
}

/// <summary>
/// Which folder the files folder is. A hidden marker file in it carries an id, so the folder is known again
/// under another path, and another one at the same path is not taken for it. Which id belongs to which path is
/// kept in folders.json.
/// </summary>
internal sealed class SyncFolder
{
    internal const string MarkerName = ".mpsync-folder";

    // Path is null for the default folder, which moves when Windows moves the user's documents.
    private sealed record KnownFolder(string Id, string? Path);

    private readonly SyncPaths _paths;
    private readonly string _book;
    private bool _remembered; // Whether folders.json says so too.
    private volatile Stamp? _verified; // The marker file as it was when it was right.

    private sealed record Stamp(long Size, DateTime Written, DateTime Made)
    {
        public Stamp(FileInfo marker) : this(marker.Length, marker.LastWriteTimeUtc, marker.CreationTimeUtc)
        {
        }
    }

    public SyncFolder(SyncPaths paths)
    {
        _paths = paths;
        _book = Path.Combine(paths.StateDir, "folders.json");
        var known = Load().Find(IsHere)?.Id;
        IsKnown = known is not null;
        try
        {
            // A folder that is new at this path may be one that was used under another.
            Id = known ?? ReadMarker() ?? FileStore.NewId();
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            throw new SyncFolderNotReadyException(paths.FilesDir);
        }
    }

    public string Id { get; private set; }

    /// <summary>Whether it is recorded which folder belongs at this path. 1.1.0 did not do that.</summary>
    public bool IsKnown { get; private set; }

    private string Marker => Path.Combine(_paths.FilesDir, MarkerName);

    /// <summary>
    /// Takes the folder that is there for the one meant. Its own id counts, if it has one. To be remembered.
    /// </summary>
    public void Accept()
    {
        Id = ReadMarker() ?? FileStore.NewId();
        _remembered = false;
    }

    /// <summary>If no files are known here, there is nothing that another folder could be confused with.</summary>
    public void AcceptIfNothingIsKnown(Func<string, bool> hasFiles)
    {
        if (hasFiles(Id) || TryReadMarker() is not { } there || there == Id) return;
        Id = there;
        _remembered = false;
        TryRemember();
    }

    /// <summary>Gives a folder that carries the marker of another one, being a copy of it, an id of its own.</summary>
    public void MakeDistinctFrom(SyncFolder other)
    {
        if (Id != other.Id) return;
        Id = FileStore.NewId();
        _remembered = false;
    }

    /// <param name="entries">The files that should be in it.</param>
    public FolderStatus Look(IReadOnlyCollection<RegistryEntry> entries)
    {
        var marker = new FileInfo(Marker);
        if (marker.Exists && _verified == new Stamp(marker)) return FolderStatus.Ready; // Without opening it.
        _verified = null;
        if (!Directory.Exists(_paths.FilesDir)) return FolderStatus.Missing;
        string? there;
        try
        {
            there = ReadMarker();
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            return FolderStatus.NotReady; // Held by a scanner, or in a cloud whose program does not run yet.
        }
        if (there == Id)
        {
            _verified = new Stamp(marker);
            return FolderStatus.Ready;
        }
        if (there is not null) return FolderStatus.Different;
        // The default folder of 1.1.0 is taken whatever is left in it: some people take the files out as they
        // arrive. This is before it is recorded, so only once.
        return entries.Count == 0 || (_paths.IsDefault && !IsKnown) || HasKnownFiles(entries)
            ? FolderStatus.Ready
            : FolderStatus.Different;
    }

    /// <summary>Marks the folder, unless it is marked. Call when it was found to be the right one.</summary>
    public void Mark()
    {
        TryRemember();
        if (_verified is not null) return;
        try
        {
            if (ReadMarker() != Id)
            {
                TryDeleteMarker(); // A damaged one. A hidden file cannot be overwritten.
                var temp = FileStore.StagingPath(_paths.FilesDir);
                File.WriteAllText(temp, Id);
                File.SetAttributes(temp, FileAttributes.Hidden);
                File.Move(temp, Marker);
            }
            _verified = new Stamp(new FileInfo(Marker));
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            // Tried again the next time. Until then its files tell the folder.
        }
    }

    public bool IsMarked => TryReadMarker() == Id;

    public void TryDeleteMarker()
    {
        _verified = null;
        FileStore.TryDelete(Marker);
    }

    /// <summary>Saves which folder is at this path.</summary>
    public void Remember()
    {
        if (_remembered) return;
        var known = Load();
        var here = new KnownFolder(Id, _paths.IsDefault ? null : _paths.FilesDir);
        if (!known.Contains(here))
            StateFile.Write(_book, known.Where(k => k.Id != Id && !IsHere(k)).Append(here).ToList());
        _remembered = IsKnown = true;
    }

    private void TryRemember()
    {
        try
        {
            Remember();
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            // Tried again the next time.
        }
    }

    // At least half of them by name, as some may have been deleted. One also has to have the right size, except
    // in a folder used by 1.1.0, where nothing else is known that could be there instead.
    private bool HasKnownFiles(IReadOnlyCollection<RegistryEntry> entries)
    {
        var there = entries.Select(e => (Entry: e, File: new FileInfo(Path.Combine(_paths.FilesDir, e.RelativePath))))
            .Where(f => f.File.Exists).ToList();
        return there.Count > 0 && there.Count * 2 >= entries.Count
            && (!IsKnown || there.Exists(f => f.File.Length == f.Entry.Size || f.File.Length == f.Entry.EditedSize));
    }

    private bool IsHere(KnownFolder known) => known.Path is null ? _paths.IsDefault
        : !_paths.IsDefault && SyncPaths.SameFolder(known.Path, _paths.FilesDir);

    // Null if there is none, or it says nothing useful.
    private string? ReadMarker()
    {
        try
        {
            using var file = new FileStream(Marker, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete);
            var content = new byte[32];
            var length = file.ReadAtLeast(content, content.Length, throwOnEndOfStream: false);
            return length == 32 && file.Length == 32 && content.All(b => char.IsAsciiHexDigitLower((char)b))
                ? System.Text.Encoding.ASCII.GetString(content)
                : null;
        }
        catch (Exception e) when (e is FileNotFoundException or DirectoryNotFoundException)
        {
            return null;
        }
    }

    private string? TryReadMarker()
    {
        try
        {
            return ReadMarker();
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            return null;
        }
    }

    // A damaged list is started afresh: the markers and the files still tell.
    private List<KnownFolder> Load()
    {
        try
        {
            return File.Exists(_book)
                ? JsonSerializer.Deserialize<List<KnownFolder?>>(File.ReadAllBytes(_book))!
                    .OfType<KnownFolder>().Where(k => k.Id is not null).ToList()
                : [];
        }
        catch (Exception e) when (e is JsonException or ArgumentNullException)
        {
            return [];
        }
    }
}
