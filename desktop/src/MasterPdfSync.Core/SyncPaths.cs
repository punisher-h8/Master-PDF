namespace MasterPdfSync.Core;

/// <summary>Where the app keeps its private state and where it puts the synced files.</summary>
public record SyncPaths(string StateDir, string FilesDir)
{
    /// <summary>
    /// Whether a files folder that is not there is made on a first start. One the user chose is not: it may
    /// be on a drive that is not connected.
    /// </summary>
    public bool CreateFilesDir { get; init; } = true;

    /// <summary>
    /// Whether this is the folder used unless the user chooses another. It is still the same one after Windows
    /// has moved the user's documents.
    /// </summary>
    public bool IsDefault { get; init; }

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

/// <summary>
/// The files folder is not there: a drive was removed, say, or another one is in its place. Its files do not
/// count as deleted.
/// </summary>
public class SyncFolderMissingException(string folder) : IOException($"The folder is missing: {folder}");

/// <summary>
/// The folder is there, but its marker cannot be read yet, so nobody can say whether it is the right one.
/// </summary>
public class SyncFolderNotReadyException(string folder) : SyncFolderMissingException(folder);

/// <summary>A file cannot be read now, being open in another program for example, but has to be.</summary>
public class FileUnreadableException(string fileName) : IOException($"The file cannot be read: {fileName}")
{
    public string FileName => fileName;
}
