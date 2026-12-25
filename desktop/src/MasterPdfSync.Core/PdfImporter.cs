namespace MasterPdfSync.Core;

public enum SkipReason { NotPdf, Folder, AlreadyThere, Unreadable }

public record SkippedFile(string Name, SkipReason Reason);

/// <summary>The names the copies got, and what was not copied.</summary>
public record ImportResult(IReadOnlyList<string> Copied, IReadOnlyList<SkippedFile> Skipped)
{
    /// <summary>Those of the copies that are too large to be sent to phones.</summary>
    public IReadOnlyList<string> TooLarge { get; init; } = [];
}

/// <summary>Copies PDFs the user picked into the files folder, for phones to take.</summary>
internal sealed class PdfImporter(FileStore store, SyncPaths paths)
{
    /// <param name="progress">Told how much is done, from 0 to 1.</param>
    public async Task<ImportResult> ImportAsync(IReadOnlyList<string> sources, Action<double> progress,
        CancellationToken ct)
    {
        var copied = new List<string>();
        var skipped = new List<SkippedFile>();
        var tooLarge = new List<string>();
        var accepted = new List<FileInfo>();
        var root = WindowsVolumes.FinalPath(paths.FilesDir);
        foreach (var source in sources.Distinct(StringComparer.OrdinalIgnoreCase))
        {
            var file = new FileInfo(source);
            if (Directory.Exists(source)) skipped.Add(new SkippedFile(file.Name, SkipReason.Folder));
            else if (!file.Extension.Equals(".pdf", StringComparison.OrdinalIgnoreCase))
                skipped.Add(new SkippedFile(file.Name, SkipReason.NotPdf));
            else if (!file.Exists) skipped.Add(new SkippedFile(file.Name, SkipReason.Unreadable));
            else if (SyncPaths.SameFolder(WindowsVolumes.FinalPath(file.DirectoryName!), root))
                skipped.Add(new SkippedFile(file.Name, SkipReason.AlreadyThere));
            else accepted.Add(file);
        }

        var total = Math.Max(1, accepted.Sum(f => f.Length));
        long done = 0;
        foreach (var file in accepted)
        {
            var before = done;
            try
            {
                var name = await store.AddPcFileAsync(file, bytes => progress((double)(done += bytes) / total), ct)
                    .ConfigureAwait(false);
                copied.Add(name);
                if (file.Length > FileStore.MaxBytes) tooLarge.Add(name);
            }
            catch (Exception e) when (e is IOException or UnauthorizedAccessException
                                      && e is not SyncFolderMissingException)
            {
                skipped.Add(new SkippedFile(file.Name, SkipReason.Unreadable));
            }
            done = before + file.Length;
        }
        progress(1);
        return new ImportResult(copied, skipped) { TooLarge = tooLarge };
    }
}
