using System.Text.Json;

namespace MasterPdfSync.Core;

/// <summary>
/// One synced file. Origin is "pc" or the deviceId of the phone that sent it. A phone file without an
/// OwnerItemKey is no longer any item's: it stays under the old name of a renamed document, was renamed on the
/// PC, or is the PC's edited copy. Title is what the phone called it, null if unknown. FormerItemKey is the item
/// that left a file behind by renaming. VanishedUtc is when the file was found gone, null while it is there.
/// </summary>
public record RegistryEntry(string FileId, string RelativePath, string Origin, string? OwnerItemKey, string Sha256,
    long Size, DateTime LastWriteUtc, string? Title = null, string? FormerItemKey = null,
    DateTime? VanishedUtc = null);

/// <summary>Who owns each file in the folder, saved in registry.json. Safe to use from several threads.</summary>
public class FileRegistry
{
    internal const int MaxVanished = 2000;
    private static readonly TimeSpan VanishedLifetime = TimeSpan.FromDays(90);

    private readonly string _path;
    private readonly Lock _gate = new();
    private List<RegistryEntry> _entries;  // The files that are there.
    private List<RegistryEntry> _vanished; // Newest first.

    public FileRegistry(SyncPaths paths)
    {
        _path = Path.Combine(paths.StateDir, "registry.json");
        List<RegistryEntry> saved = File.Exists(_path)
            ? JsonSerializer.Deserialize<List<RegistryEntry>>(File.ReadAllBytes(_path))!
            : [];
        _entries = saved.Where(e => e.VanishedUtc is null).ToList();
        _vanished = Remembered(saved.Where(e => e.VanishedUtc is not null));
    }

    public IReadOnlyList<RegistryEntry> All()
    {
        lock (_gate) return _entries.ToArray();
    }

    /// <summary>Phone files that are gone, remembered for a while in case they come back under another name.</summary>
    public IReadOnlyList<RegistryEntry> Vanished()
    {
        lock (_gate) return Remembered(_vanished);
    }

    /// <summary>
    /// Adds the entries, replacing any others with the same id or the same path. They are saved together.
    /// </summary>
    public void Put(params RegistryEntry[] added)
    {
        lock (_gate)
            Save([.. _entries.Where(e => !added.Any(a => a.FileId == e.FileId
                || a.RelativePath.Equals(e.RelativePath, StringComparison.OrdinalIgnoreCase))), .. added], _vanished);
    }

    /// <summary>Replaces everything. Of the vanished ones, the oldest are forgotten.</summary>
    public void ReplaceAll(IEnumerable<RegistryEntry> entries, IEnumerable<RegistryEntry> vanished)
    {
        lock (_gate)
        {
            var next = entries.ToList();
            var nextVanished = Remembered(vanished);
            if (!next.SequenceEqual(_entries) || !nextVanished.SequenceEqual(_vanished)) Save(next, nextVanished);
        }
    }

    private static List<RegistryEntry> Remembered(IEnumerable<RegistryEntry> vanished)
    {
        var oldest = DateTime.UtcNow - VanishedLifetime;
        return vanished.Where(e => e.VanishedUtc > oldest).OrderByDescending(e => e.VanishedUtc)
            .Take(MaxVanished).ToList();
    }

    // Memory changes only after the file is written, so the two never disagree.
    private void Save(List<RegistryEntry> entries, List<RegistryEntry> vanished)
    {
        Write(_path, [.. entries, .. vanished]);
        _entries = entries;
        _vanished = vanished;
    }

    internal static void Write(string path, List<RegistryEntry> entries)
    {
        Directory.CreateDirectory(Path.GetDirectoryName(path)!);
        var temp = path + ".tmp";
        using (var stream = new FileStream(temp, FileMode.Create, FileAccess.Write, FileShare.None))
        {
            JsonSerializer.Serialize(stream, entries);
            stream.Flush(flushToDisk: true);
        }
        File.Move(temp, path, overwrite: true);
    }
}
