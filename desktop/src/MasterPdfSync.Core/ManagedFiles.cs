namespace MasterPdfSync.Core;

/// <summary>The files in the files folder that are the program's business: the PDFs in it and all of Images.</summary>
internal static class ManagedFiles
{
    /// <summary>Their paths relative to the folder.</summary>
    public static List<string> In(SyncPaths paths)
    {
        var found = new DirectoryInfo(paths.FilesDir).EnumerateFiles("*.pdf").Select(f => f.FullName).ToList();
        var images = new DirectoryInfo(paths.ImagesDir);
        if (images.Exists) AddAll(images, found);
        return found.Where(f => !FileStore.IsStaging(f)).Select(f => Path.GetRelativePath(paths.FilesDir, f)).ToList();
    }

    private static void AddAll(DirectoryInfo folder, List<string> found)
    {
        found.AddRange(folder.EnumerateFiles().Select(f => f.FullName));
        // A link leads to files that are somewhere else.
        foreach (var sub in folder.EnumerateDirectories().Where(d => d.LinkTarget is null)) AddAll(sub, found);
    }
}
