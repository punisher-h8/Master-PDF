using System.Text.Json;

namespace MasterPdfSync.Core;

/// <summary>
/// One synced file. Origin is "pc" or the deviceId of the phone that sent it. A phone file without an
/// OwnerItemKey is no longer any item's: it stays under the old name of a renamed document, was renamed on the
/// PC, or is the PC's edited copy. Title is what the phone called it, null if unknown. FormerItemKey is the item
/// that left a file behind by renaming. VanishedUtc is when the file was found gone, null while it is there.
/// Folder is the id of the files folder it is in. It is null for the folder in use, and in files written by 1.1.0.
/// The Edited values describe a phone file that was edited on the PC as it is now. The others still describe it
/// as it was received, which is how an edited file is told from an untouched one.
/// </summary>
public record RegistryEntry(string FileId, string RelativePath, string Origin, string? OwnerItemKey, string Sha256,
    long Size, DateTime LastWriteUtc, string? Title = null, string? FormerItemKey = null,
    DateTime? VanishedUtc = null, string? Folder = null, string? EditedSha256 = null, long? EditedSize = null,
    DateTime? EditedWriteUtc = null);

/// <summary>
/// Who owns each file in the folder, saved in registry.json. Safe to use from several threads. Files of folders
/// used before are remembered too, for the day they are copied over or the folder is used again.
/// </summary>
public class FileRegistry
{
    internal const int MaxVanished = 2000;
    private static readonly TimeSpan VanishedLifetime = TimeSpan.FromDays(90);

    private readonly string _path;
    private readonly Lock _gate = new();
    private List<RegistryEntry> _entries;  // The files that are there.
    private List<RegistryEntry> _vanished; // Newest first.
    private List<RegistryEntry> _elsewhere; // Those of other folders, vanished ones included.

    public FileRegistry(SyncPaths paths)
    {
        _path = Path.Combine(paths.StateDir, "registry.json");
        List<RegistryEntry> saved = File.Exists(_path)
            ? JsonSerializer.Deserialize<List<RegistryEntry>>(File.ReadAllBytes(_path))!
            : [];
        Folder = new SyncFolder(paths);
        Folder.AcceptIfNothingIsKnown(id => saved.Exists(e => e.Folder is null || e.Folder == id));
        var here = saved.Where(e => e.Folder is null || e.Folder == Folder.Id).Select(e => e with { Folder = null }).ToList();
        _entries = here.Where(e => e.VanishedUtc is null).ToList();
        _vanished = Remembered(here.Where(e => e.VanishedUtc is not null));
        _elsewhere = saved.Where(e => e.Folder is not null && e.Folder != Folder.Id).ToList();
    }

    /// <summary>The folder the files are in.</summary>
    internal SyncFolder Folder { get; }

    public IReadOnlyList<RegistryEntry> All()
    {
        lock (_gate) return _entries.ToArray();
    }

    /// <summary>Phone files that are gone, remembered for a while in case they come back under another name.</summary>
    public IReadOnlyList<RegistryEntry> Vanished()
    {
        lock (_gate) return Remembered(_vanished);
    }

    /// <summary>The files of folders used before.</summary>
    internal IReadOnlyList<RegistryEntry> Elsewhere()
    {
        lock (_gate) return _elsewhere.ToArray();
    }

    /// <summary>Whether no file was ever registered, in this folder or another.</summary>
    internal bool IsEmpty
    {
        get
        {
            lock (_gate) return _entries.Count + _vanished.Count + _elsewhere.Count == 0;
        }
    }

    /// <summary>
    /// Adds the entries, replacing any others with the same id or the same path. They are saved together. The
    /// content of a phone file that is replaced is remembered: the file may have been renamed a moment ago.
    /// </summary>
    public void Put(params RegistryEntry[] added)
    {
        lock (_gate)
        {
            var replaced = _entries.Where(e => added.Any(a => a.FileId == e.FileId
                || a.RelativePath.Equals(e.RelativePath, StringComparison.OrdinalIgnoreCase))).ToList();
            Save([.. _entries.Except(replaced), .. added], WithLost(_vanished, replaced, added), _elsewhere);
        }
    }

    // Only the last content for each file, or a document that is often saved would push out everything else.
    private static List<RegistryEntry> WithLost(IReadOnlyCollection<RegistryEntry> vanished,
        IEnumerable<RegistryEntry> replaced, IReadOnlyCollection<RegistryEntry> added)
    {
        var lost = replaced.Where(e => e.Origin != "pc" && e.Sha256.Length > 0 && FileStore.KindOf(e) == ItemKind.Pdf
                && !added.Any(a => a.Origin != "pc" && a.Sha256 == e.Sha256 && a.EditedSha256 == e.EditedSha256))
            .Select(e => e with { VanishedUtc = DateTime.UtcNow, OwnerItemKey = null }).ToList();
        return Remembered(vanished.Where(v => !lost.Exists(l => l.FileId == v.FileId)).Concat(lost));
    }

    /// <summary>Replaces everything. Of the vanished ones, the oldest are forgotten.</summary>
    public void ReplaceAll(IEnumerable<RegistryEntry> entries, IEnumerable<RegistryEntry> vanished)
    {
        lock (_gate)
        {
            var next = entries.ToList();
            var nextVanished = Remembered(vanished);
            if (!next.SequenceEqual(_entries) || !nextVanished.SequenceEqual(_vanished))
                Save(next, nextVanished, _elsewhere);
        }
    }

    /// <summary>
    /// Saves which folder each file is in, whatever was read. From then on another folder can be used.
    /// </summary>
    internal void SaveForFolder()
    {
        lock (_gate) Save(_entries, _vanished, _elsewhere);
    }

    /// <summary>What is remembered of another folder.</summary>
    internal IReadOnlyList<RegistryEntry> For(SyncFolder folder)
    {
        lock (_gate) return _elsewhere.Where(e => e.Folder == folder.Id).ToArray();
    }

    /// <summary>Replaces what is remembered of another folder.</summary>
    internal void ReplaceFor(SyncFolder folder, IEnumerable<RegistryEntry> entries)
    {
        lock (_gate)
            Save(_entries, _vanished, [.. _elsewhere.Where(e => e.Folder != folder.Id),
                .. entries.Select(e => e with { Folder = folder.Id })]);
    }

    private static List<RegistryEntry> Remembered(IEnumerable<RegistryEntry> vanished)
    {
        var oldest = DateTime.UtcNow - VanishedLifetime;
        return vanished.Where(e => e.VanishedUtc > oldest).OrderByDescending(e => e.VanishedUtc)
            .Take(MaxVanished).ToList();
    }

    // Memory changes only after the file is written, so the two never disagree.
    private void Save(List<RegistryEntry> entries, List<RegistryEntry> vanished, List<RegistryEntry> elsewhere)
    {
        Folder.Remember(); // First, as the entries carry its id.
        Write(_path, [.. entries.Concat(vanished).Select(e => e with { Folder = Folder.Id }), .. elsewhere]);
        _entries = entries;
        _vanished = vanished;
        _elsewhere = elsewhere;
    }

    internal static void Write(string path, List<RegistryEntry> entries) => StateFile.Write(path, entries);
}
