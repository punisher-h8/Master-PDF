using System.Text.Json;

namespace MasterPdfSync.Core;

/// <summary>One synced file. Origin is "pc" or the deviceId of the phone that sent it.</summary>
public record RegistryEntry(string FileId, string RelativePath, string Origin, string? OwnerItemKey, string Sha256,
    long Size, DateTime LastWriteUtc);

/// <summary>Who owns each file in the folder, saved in registry.json. Safe to use from several threads.</summary>
public class FileRegistry
{
    private readonly string _path;
    private readonly Lock _gate = new();
    private List<RegistryEntry> _entries;

    public FileRegistry(SyncPaths paths)
    {
        _path = Path.Combine(paths.StateDir, "registry.json");
        _entries = File.Exists(_path) ? JsonSerializer.Deserialize<List<RegistryEntry>>(File.ReadAllBytes(_path))! : [];
    }

    public IReadOnlyList<RegistryEntry> All()
    {
        lock (_gate) return _entries.ToArray();
    }

    /// <summary>Adds the entry, replacing any other with the same id or the same path.</summary>
    public void Put(RegistryEntry entry)
    {
        lock (_gate)
            Save([.. _entries.Where(e => e.FileId != entry.FileId
                && !e.RelativePath.Equals(entry.RelativePath, StringComparison.OrdinalIgnoreCase)), entry]);
    }

    public void ReplaceAll(IEnumerable<RegistryEntry> entries)
    {
        lock (_gate)
        {
            var next = entries.ToList();
            if (!next.SequenceEqual(_entries)) Save(next);
        }
    }

    // Memory changes only after the file is written, so the two never disagree.
    private void Save(List<RegistryEntry> entries)
    {
        Write(_path, entries);
        _entries = entries;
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
