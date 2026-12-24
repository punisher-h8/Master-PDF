using MasterPdfSync.Core;

namespace MasterPdfSync.Core.Tests;

/// <summary>A throwaway state and files directory for one test.</summary>
public sealed class TempState : IDisposable
{
    private readonly string _root = Directory.CreateTempSubdirectory("mps-test-").FullName;

    public SyncPaths Paths => new(Path.Combine(_root, "state"), Path.Combine(_root, "files"));

    public void Dispose() => Directory.Delete(_root, recursive: true);
}
