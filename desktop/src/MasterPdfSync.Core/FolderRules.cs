using System.Text.RegularExpressions;

namespace MasterPdfSync.Core;

/// <summary>Why a folder cannot be used.</summary>
public enum FolderProblem { Same, InsideCurrent, InsideState, CurrentMissing, NotWritable, NameClash, NoSpace }

/// <summary>What the user should know before using a folder.</summary>
[Flags]
public enum FolderWarning { None = 0, Cloud = 1, Removable = 2, Network = 4 }

/// <summary>
/// What there is to say about a folder the user picked. FileCount and Bytes are what would be moved, and
/// PdfsAlreadyThere are new PDFs in the new folder, which phones will be offered.
/// </summary>
public record FolderCheck(string Folder, FolderProblem? Problem, FolderWarning Warnings, IReadOnlyList<string> Clashes,
    int FileCount, long Bytes, int PdfsAlreadyThere);

internal interface IVolumeInfo
{
    /// <summary>Null if it is not known.</summary>
    long? FreeBytes(string folder);
    bool IsRemovable(string folder);
    bool IsNetwork(string folder);
    string LabelOf(string folder);
    /// <summary>Folders that a cloud program says are its own.</summary>
    IReadOnlyList<string> CloudRoots { get; }
}

internal sealed class WindowsVolumeInfo : IVolumeInfo
{
    public long? FreeBytes(string folder) => WindowsVolumes.FreeBytes(folder);
    public bool IsRemovable(string folder) => WindowsVolumes.IsRemovable(folder);
    public bool IsNetwork(string folder) => WindowsVolumes.IsNetwork(folder);
    public string LabelOf(string folder) => WindowsVolumes.LabelOf(folder);

    public IReadOnlyList<string> CloudRoots { get; } = new[] { "OneDrive", "OneDriveConsumer", "OneDriveCommercial" }
        .Select(Environment.GetEnvironmentVariable).OfType<string>().Where(Path.IsPathFullyQualified).ToList();
}

/// <summary>Decides whether the files can go to another folder.</summary>
internal sealed partial class FolderRules(IVolumeInfo volumes)
{
    /// <param name="move">Whether the files are to be moved there, not only new ones written.</param>
    /// <param name="known">Names of PDFs that the program knows from an earlier use of the new folder.</param>
    public FolderCheck Check(SyncPaths current, string target, bool move, IEnumerable<string>? known = null)
    {
        if (!Path.IsPathFullyQualified(target)) return Refuse(target, FolderProblem.NotWritable);
        target = Path.TrimEndingDirectorySeparator(Path.GetFullPath(target));
        // The real places, as a link or a mapped letter can lead to the same folder.
        var place = RealPlace(target);
        var currentPlace = RealPlace(current.FilesDir);
        var statePlace = RealPlace(current.StateDir);
        if (SyncPaths.SameFolder(place, currentPlace)) return Refuse(target, FolderProblem.Same);
        if (WindowsVolumes.IsInside(place, currentPlace)) return Refuse(target, FolderProblem.InsideCurrent);
        if (SyncPaths.SameFolder(place, statePlace) || WindowsVolumes.IsInside(place, statePlace))
            return Refuse(target, FolderProblem.InsideState);
        if (move && !Directory.Exists(current.FilesDir)) return Refuse(target, FolderProblem.CurrentMissing);
        if (!IsWritable(target)) return Refuse(target, FolderProblem.NotWritable);

        var files = move ? ManagedFiles.In(current) : [];
        var bytes = files.Sum(f => new FileInfo(Path.Combine(current.FilesDir, f)).Length);
        var clashes = files.Where(f => Path.Exists(Path.Combine(target, f))).ToList();
        FolderProblem? problem = clashes.Count > 0 ? FolderProblem.NameClash
            : move && volumes.FreeBytes(ExistingPart(target)) < bytes ? FolderProblem.NoSpace
            : null;
        var pdfs = !Directory.Exists(target) ? 0 : Directory.EnumerateFiles(target, "*.pdf").Select(Path.GetFileName)
            .Except(known ?? [], StringComparer.OrdinalIgnoreCase).Count();
        return new FolderCheck(target, problem, WarningsFor(target, place), clashes, files.Count, bytes, pdfs);
    }

    private static FolderCheck Refuse(string target, FolderProblem problem) =>
        new(target, problem, FolderWarning.None, [], 0, 0, 0);

    private FolderWarning WarningsFor(string target, string place)
    {
        var cloud = CloudName().IsMatch(target) || CloudName().IsMatch(place)
            || volumes.LabelOf(target).Contains("Google Drive", StringComparison.OrdinalIgnoreCase)
            || volumes.CloudRoots.Select(RealPlace)
                .Any(r => SyncPaths.SameFolder(place, r) || WindowsVolumes.IsInside(place, r));
        return (cloud ? FolderWarning.Cloud : 0)
            | (volumes.IsRemovable(place) ? FolderWarning.Removable : 0)
            | (volumes.IsNetwork(place) ? FolderWarning.Network : 0);
    }

    // The name of any folder on the way, as in "OneDrive - Company" or "Dropbox (Personal)".
    [GeneratedRegex(@"\\(OneDrive|Dropbox|Google ?Drive|My Drive)( [^\\]*)?(\\|$)", RegexOptions.IgnoreCase)]
    private static partial Regex CloudName();

    private static string RealPlace(string path)
    {
        var existing = ExistingPart(path);
        return Path.Combine(WindowsVolumes.FinalPath(existing), Path.GetRelativePath(existing, path) is var rest
            && rest == "." ? "" : rest);
    }

    private static string ExistingPart(string path)
    {
        while (!Directory.Exists(path) && Path.GetDirectoryName(path) is { } parent) path = parent;
        return path;
    }

    // Found out by writing, and what that took is removed again.
    private static bool IsWritable(string target)
    {
        var made = NewFolders.Create(target, out var error);
        try
        {
            if (error is not null) return false;
            var probe = FileStore.StagingPath(target);
            using (new FileStream(probe, FileMode.CreateNew, FileAccess.Write, FileShare.None, 1,
                FileOptions.DeleteOnClose))
            {
            }
            return true;
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            return false;
        }
        finally
        {
            made.RemoveEmpty();
        }
    }
}
