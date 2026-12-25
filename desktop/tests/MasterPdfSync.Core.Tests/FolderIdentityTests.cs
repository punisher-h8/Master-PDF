using System.Security.Cryptography;
using System.Text;
using System.Text.Json.Nodes;

namespace MasterPdfSync.Core.Tests;

/// <summary>The sync folder is known by its marker, not by where it is.</summary>
public sealed class FolderIdentityTests : IDisposable
{
    private const string Marker = ".mpsync-folder";

    private readonly TempState _temp = new();
    private readonly SyncPaths _a;
    private readonly SyncPaths _b;

    public FolderIdentityTests()
    {
        _a = _temp.Paths;
        _b = _a with { FilesDir = _a.FilesDir + "-b", CreateFilesDir = false };
        Directory.CreateDirectory(_a.FilesDir);
    }

    public void Dispose() => _temp.Dispose();

    private static FileStore Open(SyncPaths paths) => new(paths, new FileRegistry(paths), _ => true);
    private static string In(SyncPaths paths, string name) => Path.Combine(paths.FilesDir, name);

    private static Task<ReceiveResult> Send(FileStore store, string content, string title, ItemKind kind = ItemKind.Pdf)
    {
        var data = Encoding.UTF8.GetBytes(content);
        return store.ReceiveAsync("phone-a", kind, "item-" + title, title, Convert.ToHexStringLower(SHA256.HashData(data)),
            new MemoryStream(data), data.Length, CancellationToken.None);
    }

    private static void Move(SyncPaths from, SyncPaths to) => Directory.Move(from.FilesDir, to.FilesDir);

    // As when only the files that show are copied.
    private static void DeleteMarker(SyncPaths paths) => File.Delete(In(paths, Marker));

    [Fact]
    public void FirstUse_LeavesAHiddenMarker()
    {
        Open(_a).ListPcFiles();

        Assert.True(File.GetAttributes(In(_a, Marker)).HasFlag(FileAttributes.Hidden));
        var id = File.ReadAllText(In(_a, Marker));
        Open(_a).ListPcFiles();
        Assert.Equal(id, File.ReadAllText(In(_a, Marker)));
    }

    [Fact] // A USB drive under another letter, or Documents redirected.
    public async Task SameFolderUnderAnotherPath_GoesOnAsBefore()
    {
        var a = Open(_a);
        await Send(a, "one", "doc");
        await Send(a, "pixels", "scan.jpg", ItemKind.Image);
        File.WriteAllText(In(_a, "pc.pdf"), "mine");
        File.WriteAllText(In(_a, "doc.pdf"), "one, edited on the pc"); // And never listed since.
        var id = Assert.Single(a.ListPcFiles()).FileId;
        Move(_a, _b);

        var b = Open(_b);

        Assert.Equal(id, Assert.Single(b.ListPcFiles()).FileId);
        Assert.Equal(ReceiveResult.Unchanged, await Send(b, "pixels", "scan.jpg", ItemKind.Image));
        Assert.Equal(ReceiveResult.Saved, await Send(b, "pixels, new", "scan.jpg", ItemKind.Image));
        Assert.Single(Directory.GetFiles(_b.ImagesDir));
        Assert.Equal(ReceiveResult.Saved, await Send(b, "two", "doc"));
        Assert.Equal("one, edited on the pc", File.ReadAllText(In(_b, "doc (نسخة الكمبيوتر).pdf")));
        Assert.Equal(id, Assert.Single(b.ListPcFiles()).FileId);
    }

    [Fact]
    public async Task SameFilesWithoutTheMarker_EditedOnesStayPhoneFiles()
    {
        var a = Open(_a);
        await Send(a, "one", "doc");
        await Send(a, "two", "other");
        await Send(a, "pixels", "scan.jpg", ItemKind.Image);
        File.WriteAllText(In(_a, "doc.pdf"), "one, edited on the pc");
        a.ListPcFiles(); // A scan is all it takes. Nobody "left" the folder.
        Move(_a, _b);
        DeleteMarker(_b);
        File.Move(In(_b, "doc.pdf"), In(_b, "renamed.pdf"));

        var b = Open(_b);
        Assert.Empty(b.ListPcFiles());

        Assert.Equal("phone-a", new FileRegistry(_b).All().Single(e => e.RelativePath == "renamed.pdf").Origin);
        Assert.Equal(ReceiveResult.Saved, await Send(b, "pixels, new", "scan.jpg", ItemKind.Image));
        Assert.Single(Directory.GetFiles(_b.ImagesDir)); // The image is still the item's.
    }

    [Fact] // Edited after the last scan, so nothing but its name tells what it is.
    public async Task UnknownFileWithTheNameOfAPhoneFileFromElsewhere_IsNotOffered()
    {
        var a = Open(_a);
        await Send(a, "one", "doc");
        a.ListPcFiles();
        File.WriteAllText(In(_a, "doc.pdf"), "edited since");
        Directory.CreateDirectory(_b.FilesDir);
        File.Copy(In(_a, "doc.pdf"), In(_b, "doc.pdf"));
        File.WriteAllText(In(_b, "new.pdf"), "of the pc");

        var b = Open(_b);
        Assert.Equal("new.pdf", Assert.Single(b.ListPcFiles()).RelativePath);

        // It is nobody's to replace.
        Assert.Equal(ReceiveResult.Saved, await Send(b, "two", "doc"));
        Assert.Equal("edited since", File.ReadAllText(In(_b, "doc.pdf")));
        Assert.Equal("new.pdf", Assert.Single(b.ListPcFiles()).RelativePath);
    }

    [Fact]
    public async Task EditedPhoneFile_StillCountsAsEdited_AfterManyScans()
    {
        var store = Open(_a);
        await Send(store, "one", "doc");
        File.WriteAllText(In(_a, "doc.pdf"), "edited");
        store.ListPcFiles();
        store.ListPcFiles();
        Open(_a).ListPcFiles();

        Assert.Equal(ReceiveResult.Saved, await Send(Open(_a), "two", "doc"));

        Assert.Equal("edited", File.ReadAllText(In(_a, "doc (نسخة الكمبيوتر).pdf")));
    }

    [Fact]
    public async Task AnotherFolderAtTheSamePath_IsNotTheFolder()
    {
        File.WriteAllText(In(_a, "pc.pdf"), "mine");
        var store = Open(_a);
        var id = Assert.Single(store.ListPcFiles()).FileId;
        Move(_a, _b);
        Directory.CreateDirectory(_a.FilesDir);
        File.WriteAllText(In(_a, "somebody else's.pdf"), "private");

        Assert.Throws<SyncFolderMissingException>(() => store.ListPcFiles());
        Assert.Throws<SyncFolderMissingException>(() => Open(_a).ListPcFiles());
        await Assert.ThrowsAsync<SyncFolderMissingException>(() => Send(store, "one", "doc"));
        await Assert.ThrowsAsync<SyncFolderMissingException>(() =>
            new PdfImporter(store, _a).ImportAsync([In(_b, "pc.pdf")], _ => { }, CancellationToken.None));

        Assert.Equal(["somebody else's.pdf"], TempState.FilesIn(_a.FilesDir).Select(Path.GetFileName));
        Directory.Delete(_a.FilesDir, recursive: true);
        Move(_b, _a);
        Assert.Equal(id, Assert.Single(store.ListPcFiles()).FileId);
    }

    [Fact]
    public void AnotherSyncFolderAtTheSamePath_IsNotTheFolderEither()
    {
        File.WriteAllText(In(_a, "pc.pdf"), "mine");
        Open(_a).ListPcFiles();
        Directory.CreateDirectory(_b.FilesDir);
        File.WriteAllText(In(_b, "pc.pdf"), "mine");
        Open(_b).ListPcFiles();
        Directory.Delete(_a.FilesDir, recursive: true);
        Move(_b, _a); // The drives have swapped their letters.

        Assert.Throws<SyncFolderMissingException>(() => Open(_a).ListPcFiles());
    }

    [Theory]
    [InlineData(null)]
    [InlineData("")]
    [InlineData("not an id")]
    public async Task MarkerDeletedOrDamaged_IsMadeAgain_WhileTheFilesAreThere(string? content)
    {
        var store = Open(_a);
        await Send(store, "one", "doc");
        File.WriteAllText(In(_a, "pc.pdf"), "mine");
        var id = Assert.Single(store.ListPcFiles()).FileId;
        var marker = File.Exists(In(_a, Marker)) ? File.ReadAllText(In(_a, Marker)) : "none";
        DeleteMarker(_a);
        if (content is not null) File.WriteAllText(In(_a, Marker), content);

        Assert.Equal(id, Assert.Single(store.ListPcFiles()).FileId);

        Assert.Equal(marker, File.ReadAllText(In(_a, Marker)));
    }

    [Theory]
    [InlineData(true, true)]
    [InlineData(true, false)] // Somebody who takes the files out as they arrive.
    [InlineData(false, true)]
    [InlineData(false, false)]
    public async Task FolderOf110_IsAdopted_TheDefaultOneWhateverIsInIt(bool isDefault, bool there)
    {
        var folder = _a with { IsDefault = isDefault };
        var store = Open(_a);
        foreach (var name in new[] { "a", "b", "c" }) await Send(store, name, name);
        AsOf110();
        File.Delete(In(_a, "c.pdf")); // Deleted since the last sync.
        File.WriteAllText(In(_a, "b.pdf"), "edited since");
        if (!there) foreach (var file in Directory.GetFiles(_a.FilesDir)) File.Delete(file);
        File.WriteAllText(In(_a, "x.pdf"), "of the pc");

        if (!isDefault && !there)
        {
            Assert.Throws<SyncFolderMissingException>(() => Open(folder).ListPcFiles());
            return;
        }
        store = Open(folder);
        Assert.Equal("x.pdf", Assert.Single(store.ListPcFiles()).RelativePath);
        Assert.True(File.Exists(In(_a, Marker)));

        // Only the once: from now on another folder in its place is noticed, in this run and the next.
        Move(_a, _b);
        Directory.CreateDirectory(_a.FilesDir);
        File.WriteAllText(In(_a, "private.pdf"), "somebody else's");
        Assert.Throws<SyncFolderMissingException>(() => store.ListPcFiles());
        Assert.Throws<SyncFolderMissingException>(() => Open(folder).ListPcFiles());
    }

    // Leaves the state and the folder as 1.1.0 would.
    private void AsOf110()
    {
        DeleteMarker(_a);
        File.Delete(Path.Combine(_a.StateDir, "folders.json"));
        var path = Path.Combine(_a.StateDir, "registry.json");
        var json = JsonNode.Parse(File.ReadAllText(path))!.AsArray();
        foreach (var entry in json)
            foreach (var name in new[] { "Folder", "EditedSha256", "EditedSize", "EditedWriteUtc" })
                entry!.AsObject().Remove(name);
        File.WriteAllText(path, json.ToJsonString());
    }

    [Fact]
    public void PdfsOverTheLimit_AreNeitherReadNorOffered()
    {
        using (var big = new FileStream(In(_a, "big.pdf"), FileMode.CreateNew)) big.SetLength(524_288_001);
        using (var big = new FileStream(In(_a, "just right.pdf"), FileMode.CreateNew)) big.SetLength(1000);
        var store = Open(_a);

        Assert.Equal("just right.pdf", Assert.Single(store.ListPcFiles()).RelativePath);

        Assert.False(store.Scan(new HashSet<string>()).Incomplete);
    }

    [Fact] // Windows moved the user's documents, and the hidden marker was lost on the way.
    public async Task DefaultFolder_IsTheSameOneAfterItsPathChanged()
    {
        var here = _a with { IsDefault = true };
        var there = _b with { IsDefault = true, CreateFilesDir = true };
        var store = Open(here);
        await Send(store, "one", "doc");
        await Send(store, "pixels", "scan.jpg", ItemKind.Image);
        File.WriteAllText(In(_a, "pc.pdf"), "mine");
        var id = Assert.Single(store.ListPcFiles()).FileId;
        Move(_a, _b);
        DeleteMarker(_b);
        File.WriteAllText(In(_b, "doc.pdf"), "edited after the move");

        var moved = Open(there);

        Assert.Equal(id, Assert.Single(moved.ListPcFiles()).FileId);
        Assert.Equal(ReceiveResult.Unchanged, await Send(moved, "pixels", "scan.jpg", ItemKind.Image));
        Assert.DoesNotContain("files", File.ReadAllText(Path.Combine(_a.StateDir, "folders.json"))); // No path at all.
    }

    [Fact] // The whole folder copied, marker included; used, changed, and the first one used again.
    public async Task FolderCopiedWithItsMarker_OffersNoPhoneFile_InEitherDirection()
    {
        var a = Open(_a);
        await Send(a, "one", "doc");
        await Send(a, "two", "two");
        File.WriteAllText(In(_a, "pc.pdf"), "mine");
        File.WriteAllText(In(_a, "two.pdf"), "two, edited");
        var id = Assert.Single(a.ListPcFiles()).FileId;
        Directory.CreateDirectory(_b.FilesDir);
        foreach (var file in Directory.GetFiles(_a.FilesDir)) File.Copy(file, In(_b, Path.GetFileName(file)));
        a.PrepareToLeave();
        a.Close();

        var b = Open(_b);
        Assert.Equal(id, Assert.Single(b.ListPcFiles()).FileId);
        await Send(b, "one, new", "doc");
        File.Delete(In(_b, "two.pdf"));
        await Send(b, "three", "three");
        b.ListPcFiles();
        b.PrepareToLeave();
        b.Close();

        var back = Open(_a);
        Assert.Equal("pc.pdf", Assert.Single(back.ListPcFiles()).RelativePath);
        await Send(back, "one, newest", "doc");
        Assert.Equal("pc.pdf", Assert.Single(back.ListPcFiles()).RelativePath);
    }
}
