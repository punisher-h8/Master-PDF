using MasterPdfSync.Core;

namespace MasterPdfSync.Core.Tests;

/// <summary>A throwaway state and files directory for one test.</summary>
public sealed class TempState : IDisposable
{
    private readonly string _root = Directory.CreateTempSubdirectory("mps-test-").FullName;

    public SyncPaths Paths => new(Path.Combine(_root, "state"), Path.Combine(_root, "files"));

    /// <summary>The files in a folder, except the marker that tells which folder it is.</summary>
    public static string[] FilesIn(string folder, bool andBelow = false) =>
        Directory.GetFiles(folder, "*", andBelow ? SearchOption.AllDirectories : SearchOption.TopDirectoryOnly)
            .Where(f => Path.GetFileName(f) != SyncFolder.MarkerName).ToArray();

    public void Dispose() => Directory.Delete(_root, recursive: true);
}
