using System.Text.Json;

namespace MasterPdfSync.Core;

/// <summary>
/// A file that arrived from a phone, or that a phone took. Folder is the files folder it was in, and
/// RelativePath its path there.
/// </summary>
public record RecentTransfer(string Folder, string RelativePath, string FileId, string Sha256, bool Arrived,
    string PhoneName, DateTimeOffset When);

/// <summary>The last transfers, saved in recent.json. Safe to use from several threads.</summary>
public class RecentFiles
{
    private const int MaxCount = 30;
    private static readonly string[] Openable = [".pdf", ".jpg", ".jpeg", ".png"];

    private readonly string _path;
    private readonly Lock _gate = new();
    private List<RecentTransfer> _transfers; // Newest first.

    public RecentFiles(SyncPaths paths)
    {
        _path = Path.Combine(paths.StateDir, "recent.json");
        _transfers = Load(_path);
    }

    public IReadOnlyList<RecentTransfer> All()
    {
        lock (_gate) return _transfers.ToArray();
    }

    public void Add(RecentTransfer transfer)
    {
        lock (_gate) Replace([transfer, .. _transfers.Take(MaxCount - 1)]);
    }

    /// <summary>The files were moved to another folder.</summary>
    internal void FolderMoved(string from, string to)
    {
        lock (_gate)
            Replace(_transfers.Select(t => SyncPaths.SameFolder(t.Folder, from) ? t with { Folder = to } : t).ToList());
    }

    /// <summary>
    /// Where the file is now, also if it was renamed. Null if it is gone, or if it is not a file this program
    /// may open: a document or image inside the files folder.
    /// </summary>
    internal static string? Locate(RecentTransfer transfer, FileRegistry registry, SyncPaths paths)
    {
        if (!SyncPaths.SameFolder(transfer.Folder, paths.FilesDir)) return null;
        var entries = registry.All();
        var known = entries.FirstOrDefault(e => e.FileId == transfer.FileId)
            // A PC file gets a new id when it is renamed.
            ?? entries.FirstOrDefault(e => e.Sha256 == transfer.Sha256);
        var taken = entries.Any(e => e.RelativePath.Equals(transfer.RelativePath, StringComparison.OrdinalIgnoreCase));
        var path = known?.RelativePath ?? (taken ? null : transfer.RelativePath);
        return path is null ? null : Allowed(path, paths.FilesDir);
    }

    private static string? Allowed(string relativePath, string folder)
    {
        // A colon would name a stream hidden inside another file.
        if (Path.IsPathRooted(relativePath) || relativePath.Contains(':')) return null;
        var path = Path.GetFullPath(Path.Combine(folder, relativePath));
        if (!Openable.Contains(Path.GetExtension(path).ToLowerInvariant()) || !File.Exists(path)) return null;
        // Links are followed first, as one could lead out of the folder.
        return WindowsVolumes.IsInside(WindowsVolumes.FinalPath(path), WindowsVolumes.FinalPath(folder)) ? path : null;
    }

    // The list is a convenience: failing to save it must not fail the transfer.
    private void Replace(List<RecentTransfer> transfers)
    {
        _transfers = transfers;
        try
        {
            StateFile.Write(_path, transfers);
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            // Saved with the next one.
        }
    }

    private static List<RecentTransfer> Load(string path)
    {
        try
        {
            var saved = File.Exists(path)
                ? JsonSerializer.Deserialize<List<RecentTransfer?>>(File.ReadAllBytes(path))
                : null;
            return (saved ?? []).OfType<RecentTransfer>().Where(t => t is
                { Folder: not null, RelativePath: not null, FileId: not null, Sha256: not null, PhoneName: not null })
                .Take(MaxCount).ToList();
        }
        catch (Exception e) when (e is JsonException or IOException or UnauthorizedAccessException)
        {
            return [];
        }
    }
}
