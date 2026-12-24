namespace MasterPdfSync.Core;

/// <summary>Where the app keeps its private state and where it puts the synced files.</summary>
public record SyncPaths(string StateDir, string FilesDir)
{
    public string ImagesDir => Path.Combine(FilesDir, "Images");

    public static SyncPaths Default() => new(
        Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "MasterPdfSync"),
        Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments, Environment.SpecialFolderOption.DoNotVerify),
            "Master PDF"));
}
