namespace MasterPdfSync.Core;

/// <summary>Where the app keeps its private state and where it puts the synced files.</summary>
public record SyncPaths(string StateDir, string FilesDir)
{
    /// <summary>
    /// Whether a files folder that is not there is made on a first start. One the user chose is not: it may
    /// be on a drive that is not connected.
    /// </summary>
    public bool CreateFilesDir { get; init; } = true;

    public string ImagesDir => Path.Combine(FilesDir, "Images");

    public static SyncPaths Default() => new(
        Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "MasterPdfSync"),
        Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments, Environment.SpecialFolderOption.DoNotVerify),
            "Master PDF"));

    /// <summary>Whether two full paths name the same folder, going by the text alone.</summary>
    internal static bool SameFolder(string one, string other) =>
        Path.TrimEndingDirectorySeparator(one).Equals(Path.TrimEndingDirectorySeparator(other),
            StringComparison.OrdinalIgnoreCase);
}

/// <summary>The files folder is not there: a drive was removed, say. Its files do not count as deleted.</summary>
public class SyncFolderMissingException(string folder) : IOException($"The folder is missing: {folder}");
