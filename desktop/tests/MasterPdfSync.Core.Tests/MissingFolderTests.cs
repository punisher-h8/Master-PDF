using System.Security.Cryptography;
using System.Text;

namespace MasterPdfSync.Core.Tests;

/// <summary>A folder that is gone (a USB drive, say) is not an empty one.</summary>
public sealed class MissingFolderTests : IDisposable
{
    private readonly TempState _temp = new();

    public void Dispose() => _temp.Dispose();

    private SyncPaths Paths => _temp.Paths;

    private FileStore NewStore(SyncPaths paths) => new(paths, new FileRegistry(paths), _ => true);

    private static Task<ReceiveResult> Send(FileStore store, string content, string title, ItemKind kind = ItemKind.Pdf)
    {
        var data = Encoding.UTF8.GetBytes(content);
        return store.ReceiveAsync("phone-a", kind, title, title, Convert.ToHexStringLower(SHA256.HashData(data)),
            new MemoryStream(data), data.Length, CancellationToken.None);
    }

    [Fact]
    public async Task FirstStart_CreatesTheFolder()
    {
        Assert.Empty(NewStore(Paths).ListPcFiles());
        Assert.True(Directory.Exists(Paths.FilesDir));

        Directory.Delete(Paths.FilesDir, recursive: true);
        Assert.Equal(ReceiveResult.Saved, await Send(NewStore(Paths), "one", "a"));
    }

    [Fact]
    public async Task ChosenFolder_IsNeverCreated_EvenOnAFirstStart()
    {
        var store = NewStore(Paths with { CreateFilesDir = false });

        Assert.Throws<SyncFolderMissingException>(() => store.ListPcFiles());
        await Assert.ThrowsAsync<SyncFolderMissingException>(() => Send(store, "one", "a"));
        await Assert.ThrowsAsync<SyncFolderMissingException>(() => Send(store, "one", "a.jpg", ItemKind.Image));

        Assert.False(Directory.Exists(Paths.FilesDir));
    }

    [Theory]
    [InlineData(ItemKind.Pdf)]
    [InlineData(ItemKind.Image)]
    public async Task Receive_WhileTheFolderIsAway_ChangesNothing(ItemKind kind)
    {
        var store = NewStore(Paths);
        await Send(store, "one", "a");
        File.WriteAllText(Path.Combine(Paths.FilesDir, "pc.pdf"), "mine");
        store.ListPcFiles();
        var before = File.ReadAllBytes(Path.Combine(Paths.StateDir, "registry.json"));
        var away = Paths.FilesDir + "-away";
        Directory.Move(Paths.FilesDir, away);

        await Assert.ThrowsAsync<SyncFolderMissingException>(() => Send(store, "two", "a", kind));

        Assert.False(Directory.Exists(Paths.FilesDir));
        Assert.Equal(before, File.ReadAllBytes(Path.Combine(Paths.StateDir, "registry.json")));
    }

    [Fact]
    public void PcFiles_KeepTheirIds_WhenTheFolderComesBack()
    {
        var store = NewStore(Paths);
        Directory.CreateDirectory(Paths.FilesDir);
        File.WriteAllText(Path.Combine(Paths.FilesDir, "pc.pdf"), "mine");
        var id = Assert.Single(store.ListPcFiles()).FileId;
        var away = Paths.FilesDir + "-away";
        Directory.Move(Paths.FilesDir, away);
        Assert.Throws<SyncFolderMissingException>(() => store.ListPcFiles());
        Assert.Null(store.OpenPcFile(id));
        Directory.Move(away, Paths.FilesDir);

        Assert.Equal(id, Assert.Single(store.ListPcFiles()).FileId);
    }
}
