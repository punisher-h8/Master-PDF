using System.Security.Cryptography;
using System.Text;
using System.Text.Json.Nodes;
using MasterPdfSync.Core;

namespace MasterPdfSync.Core.Tests;

public sealed class FileStoreTests : IDisposable
{
    private const string Title = "تقرير";
    private const string Name = "تقرير.pdf";
    private const string PcCopyName = "تقرير (نسخة الكمبيوتر).pdf";

    private readonly TempState _temp = new();
    private readonly FileStore _store;
    private readonly List<(string DeviceId, string Path)> _received = [];
    private readonly HashSet<string> _paired = ["phone-a", "phone-b"];

    public FileStoreTests()
    {
        _store = NewStore();
        _store.Received += (device, path) => _received.Add((device, path));
    }

    public void Dispose() => _temp.Dispose();

    private SyncPaths Paths => _temp.Paths;

    private FileStore NewStore() => new(Paths, new FileRegistry(Paths), _paired.Contains);

    private static byte[] Bytes(string text) => Encoding.UTF8.GetBytes(text);

    private static string Sha(byte[] data) => Convert.ToHexStringLower(SHA256.HashData(data));

    private Task<ReceiveResult> Send(string content, string key = "item-1", string title = Title,
        ItemKind kind = ItemKind.Pdf, string device = "phone-a") =>
        _store.ReceiveAsync(device, kind, key, title, Sha(Bytes(content)),
            new MemoryStream(Bytes(content)), content.Length, CancellationToken.None);

    private string InFiles(string name) => Path.Combine(Paths.FilesDir, name);

    private void WritePcFile(string name, string content)
    {
        Directory.CreateDirectory(Paths.FilesDir);
        File.WriteAllText(InFiles(name), content);
    }

    private string[] FileNames(string dir) => Directory.Exists(dir)
        ? TempState.FilesIn(dir, andBelow: true).Select(f => Path.GetRelativePath(dir, f)).Order().ToArray()
        : [];

    private string[] TempFiles() => FileNames(Paths.FilesDir).Where(f => f.EndsWith(".mpsync-tmp")).ToArray();

    [Fact]
    public async Task Receive_NewPdf_SavedUnderTitle()
    {
        Assert.Equal(ReceiveResult.Saved, await Send("one"));

        Assert.Equal(Bytes("one"), File.ReadAllBytes(InFiles(Name)));
        Assert.Equal([("phone-a", Name)], _received);
        Assert.Empty(TempFiles());
    }

    [Fact]
    public async Task Receive_SameItemAgain_ReplacesSameFile()
    {
        await Send("one");

        Assert.Equal(ReceiveResult.Saved, await Send("two"));

        Assert.Equal([Name], FileNames(Paths.FilesDir));
        Assert.Equal("two", File.ReadAllText(InFiles(Name)));
    }

    [Fact]
    public async Task Receive_SameContent_ReturnsUnchangedWithoutEvent()
    {
        await Send("one");

        Assert.Equal(ReceiveResult.Unchanged, await Send("one"));

        Assert.Single(_received);
        Assert.Equal([Name], FileNames(Paths.FilesDir));
        Assert.Empty(TempFiles());
    }

    [Fact]
    public async Task Receive_AfterRestart_ReusesSameFile()
    {
        await Send("one");
        var data = Bytes("two");

        var result = await NewStore().ReceiveAsync("phone-a", ItemKind.Pdf, "item-1", Title, Sha(data),
            new MemoryStream(data), data.Length, CancellationToken.None);

        Assert.Equal(ReceiveResult.Saved, result);
        Assert.Equal([Name], FileNames(Paths.FilesDir));
    }

    [Fact]
    public async Task Receive_NameTakenByUserFile_UsesCounter()
    {
        WritePcFile(Name, "mine");

        Assert.Equal(ReceiveResult.Saved, await Send("one"));

        Assert.Equal("mine", File.ReadAllText(InFiles(Name)));
        Assert.Equal("one", File.ReadAllText(InFiles("تقرير (2).pdf")));
    }

    [Fact]
    public async Task Receive_PcEditedCopy_PreservedAsPcVersion()
    {
        await Send("one");
        File.WriteAllText(InFiles(Name), "edited on the pc");

        Assert.Equal(ReceiveResult.Saved, await Send("two"));

        Assert.Equal("two", File.ReadAllText(InFiles(Name)));
        Assert.Equal("edited on the pc", File.ReadAllText(InFiles(PcCopyName)));
        Assert.Empty(_store.ListPcFiles()); // It came from a phone, so no phone is offered it.
        Assert.Equal(("phone-a", null), (EntryAt(PcCopyName).Origin, EntryAt(PcCopyName).OwnerItemKey));
    }

    [Fact]
    public async Task Receive_PcCopyNameTaken_UsesCounter()
    {
        await Send("one");
        WritePcFile(PcCopyName, "older copy");
        File.WriteAllText(InFiles(Name), "edited on the pc");

        await Send("two");

        Assert.Equal("older copy", File.ReadAllText(InFiles(PcCopyName)));
        Assert.Equal("edited on the pc", File.ReadAllText(InFiles("تقرير (نسخة الكمبيوتر) (2).pdf")));
    }

    [Fact]
    public async Task Receive_HashMismatch_NothingWritten()
    {
        var result = await _store.ReceiveAsync("phone-a", ItemKind.Pdf, "item-1", Title, Sha(Bytes("other")),
            new MemoryStream(Bytes("one")), 3, CancellationToken.None);

        Assert.Equal(ReceiveResult.HashMismatch, result);
        Assert.Empty(FileNames(Paths.FilesDir));
        Assert.Empty(TempFiles());
        Assert.Empty(_received);
    }

    [Fact]
    public async Task Receive_AbortedStream_LeavesNothing()
    {
        await Assert.ThrowsAsync<IOException>(() => _store.ReceiveAsync("phone-a", ItemKind.Pdf, "item-1", Title,
            Sha(Bytes("one")), new BrokenStream(), null, CancellationToken.None));

        Assert.Empty(FileNames(Paths.FilesDir));
        Assert.Empty(TempFiles());
    }

    [Fact]
    public async Task Receive_TargetLocked_ReturnsBusy()
    {
        await Send("one");

        using (new FileStream(InFiles(Name), FileMode.Open, FileAccess.Read, FileShare.None))
            Assert.Equal(ReceiveResult.Busy, await Send("two"));

        Assert.Empty(TempFiles());
        Assert.Equal("one", File.ReadAllText(InFiles(Name)));
        Assert.Equal(ReceiveResult.Saved, await Send("two"));
        Assert.Equal([Name], FileNames(Paths.FilesDir));
    }

    [Fact]
    public async Task Receive_TargetOpenForReading_ReturnsBusy()
    {
        await Send("one");

        using (new FileStream(InFiles(Name), FileMode.Open, FileAccess.Read, FileShare.Read))
            Assert.Equal(ReceiveResult.Busy, await Send("two"));

        Assert.Empty(TempFiles());
        Assert.Equal("one", File.ReadAllText(InFiles(Name)));
    }

    [Fact]
    public async Task Receive_PcEditedAndLocked_ReturnsBusyAndKeepsEdit()
    {
        await Send("one");
        File.WriteAllText(InFiles(Name), "edited on the pc");

        using (new FileStream(InFiles(Name), FileMode.Open, FileAccess.Read, FileShare.Read))
            Assert.Equal(ReceiveResult.Busy, await Send("two"));

        Assert.Equal([Name], FileNames(Paths.FilesDir));
        Assert.Equal("edited on the pc", File.ReadAllText(InFiles(Name)));
    }

    [Theory]
    [InlineData(ItemKind.Pdf, Title, Name)]
    [InlineData(ItemKind.Image, "photo.jpg", "Images/photo.jpg")]
    public async Task Receive_UnregisteredIdenticalFile_IsAdopted(ItemKind kind, string title, string path)
    {
        Directory.CreateDirectory(Paths.ImagesDir);
        WritePcFile(path, "one"); // As left by a crash before the registry was saved.

        Assert.Equal(ReceiveResult.Unchanged, await Send("one", title: title, kind: kind));

        Assert.Single(FileNames(Paths.FilesDir));
        Assert.Empty(_received);
        var entry = Assert.Single(new FileRegistry(Paths).All());
        Assert.Equal(("phone-a", "item-1"), (entry.Origin, entry.OwnerItemKey));
    }

    [Fact]
    public async Task Receive_AdoptedFile_IsKeptAsPcCopyByTheNextVersion()
    {
        WritePcFile("x.pdf", "one");

        Assert.Equal(ReceiveResult.Unchanged, await Send("one", title: "x"));
        Assert.Equal(ReceiveResult.Unchanged, await Send("one", title: "x"));
        Assert.Equal(ReceiveResult.Saved, await Send("two", title: "x"));

        Assert.Equal("one", File.ReadAllText(InFiles("x (نسخة الكمبيوتر).pdf")));
        Assert.Equal("two", File.ReadAllText(InFiles("x.pdf")));
        Assert.Empty(_store.ListPcFiles());
        // From here on the file is one the app wrote, so it is replaced in place.
        Assert.Equal(ReceiveResult.Saved, await Send("three", title: "x"));
        Assert.Equal(2, FileNames(Paths.FilesDir).Length);
    }

    [Fact]
    public async Task Receive_IdenticalFileOfAnotherItem_IsNotAdopted()
    {
        await Send("one");

        Assert.Equal(ReceiveResult.Saved, await Send("one", key: "item-2"));

        Assert.Equal(2, FileNames(Paths.FilesDir).Length);
    }

    [Fact]
    public void ListPcFiles_SkipsFileOpenForWriting()
    {
        WritePcFile("writing.pdf", "half");

        using (new FileStream(InFiles("writing.pdf"), FileMode.Open, FileAccess.Write, FileShare.ReadWrite))
            Assert.Empty(_store.ListPcFiles());

        Assert.Single(_store.ListPcFiles());
    }

    private RegistryEntry EntryAt(string path) =>
        new FileRegistry(Paths).All().Single(e => e.RelativePath == path);

    [Theory]
    [InlineData("one")]
    [InlineData("two")]
    public async Task Receive_Renamed_WritesNewFileAndKeepsOld(string content)
    {
        await Send("one", title: "a");

        Assert.Equal(ReceiveResult.Saved, await Send(content, title: "b"));

        Assert.Equal(["a.pdf", "b.pdf"], FileNames(Paths.FilesDir));
        Assert.Equal("one", File.ReadAllText(InFiles("a.pdf")));
        Assert.Equal(content, File.ReadAllText(InFiles("b.pdf")));
        Assert.Equal(("phone-a", null), (EntryAt("a.pdf").Origin, EntryAt("a.pdf").OwnerItemKey));
        Assert.Equal("item-1", EntryAt("b.pdf").OwnerItemKey);
        Assert.Equal(("phone-a", "b.pdf"), _received[^1]);
        Assert.Empty(_store.ListPcFiles());
        Assert.Equal(ReceiveResult.Unchanged, await Send(content, title: "b"));
        Assert.Equal(2, FileNames(Paths.FilesDir).Length);
    }

    [Theory]
    [InlineData("a", "A")]
    [InlineData("a", "a.pdf")]
    [InlineData("a:b", "a?b")]
    public async Task Receive_TitleGivingTheSameFileName_IsNotARename(string first, string second)
    {
        await Send("one", title: first);

        Assert.Equal(ReceiveResult.Saved, await Send("two", title: second));

        Assert.Equal("two", File.ReadAllText(InFiles(Assert.Single(FileNames(Paths.FilesDir)))));
    }

    [Fact]
    public async Task Receive_RenamedToTakenName_UsesCounter()
    {
        WritePcFile("b.pdf", "mine");
        await Send("one", title: "a");

        Assert.Equal(ReceiveResult.Saved, await Send("one", title: "b"));

        Assert.Equal("mine", File.ReadAllText(InFiles("b.pdf")));
        Assert.Equal("one", File.ReadAllText(InFiles("b (2).pdf")));
    }

    [Fact]
    public async Task Receive_RenamedWhileOldFileIsLocked_StillSaves()
    {
        await Send("one", title: "a");

        using (new FileStream(InFiles("a.pdf"), FileMode.Open, FileAccess.Read, FileShare.None))
            Assert.Equal(ReceiveResult.Saved, await Send("two", title: "b"));

        Assert.Equal("one", File.ReadAllText(InFiles("a.pdf")));
    }

    [Fact]
    public async Task Receive_RenamedBackWithSameContent_ReOwnsTheOldFile()
    {
        WritePcFile("a.pdf", "mine"); // So the item's first file is "a (2).pdf".
        await Send("one", title: "a");
        await Send("one", title: "b");

        Assert.Equal(ReceiveResult.Unchanged, await Send("one", title: "a"));

        Assert.Equal(["a (2).pdf", "a.pdf", "b.pdf"], FileNames(Paths.FilesDir));
        Assert.Equal("item-1", EntryAt("a (2).pdf").OwnerItemKey);
        Assert.Null(EntryAt("b.pdf").OwnerItemKey);
        Assert.Equal(ReceiveResult.Saved, await Send("two", title: "a"));
        Assert.Equal("two", File.ReadAllText(InFiles("a (2).pdf")));
        Assert.Equal("one", File.ReadAllText(InFiles("b.pdf")));
    }

    [Fact]
    public async Task Receive_RenamedBackWithNewContent_UsesCounter()
    {
        await Send("one", title: "a");
        await Send("one", title: "b");

        Assert.Equal(ReceiveResult.Saved, await Send("two", title: "a"));

        Assert.Equal("one", File.ReadAllText(InFiles("a.pdf")));
        Assert.Equal("two", File.ReadAllText(InFiles("a (2).pdf")));
        Assert.Equal("item-1", EntryAt("a (2).pdf").OwnerItemKey);
    }

    [Fact]
    public async Task Receive_RegistryWithoutTitles_AdoptsTheIncomingTitle()
    {
        await Send("one", title: "a");
        var path = Path.Combine(Paths.StateDir, "registry.json");
        var json = JsonNode.Parse(File.ReadAllText(path))!.AsArray();
        foreach (var entry in json) Assert.True(entry!.AsObject().Remove("Title"));
        File.WriteAllText(path, json.ToJsonString());
        var store = NewStore();
        var data = Bytes("two");

        var result = await store.ReceiveAsync("phone-a", ItemKind.Pdf, "item-1", "b", Sha(data),
            new MemoryStream(data), data.Length, CancellationToken.None);

        Assert.Equal(ReceiveResult.Saved, result);
        Assert.Equal(["a.pdf"], FileNames(Paths.FilesDir));
        Assert.Equal("b", EntryAt("a.pdf").Title);
    }

    [Fact]
    public async Task Receive_AnotherItemWithTheSameTitleAndContent_DoesNotTakeTheDetachedFile()
    {
        await Send("one", title: "a");
        await Send("one", title: "b");

        Assert.Equal(ReceiveResult.Saved, await Send("one", key: "item-2", title: "a"));

        Assert.Equal(["a (2).pdf", "a.pdf", "b.pdf"], FileNames(Paths.FilesDir));
        Assert.Null(EntryAt("a.pdf").OwnerItemKey);
        Assert.Equal("item-2", EntryAt("a (2).pdf").OwnerItemKey);
    }

    [Fact]
    public async Task Receive_RenamedOntoItsDeletedFile_KeepsOneEntry()
    {
        WritePcFile("a.pdf", "mine");
        await Send("one", title: "a"); // Stored as "a (2).pdf".
        File.Delete(InFiles("a (2).pdf"));

        Assert.Equal(ReceiveResult.Saved, await Send("one", title: "a (2)"));

        Assert.Equal("item-1", Assert.Single(new FileRegistry(Paths).All()).OwnerItemKey);
    }

    private void Rename(string from, string to) => File.Move(InFiles(from), InFiles(to));

    [Fact]
    public async Task ListPcFiles_PhoneFileRenamedOnThePc_StaysAPhoneFile()
    {
        await Send("one", title: "a");
        await Send("two", title: "b", device: "phone-b");
        Rename("a.pdf", "mine a.pdf");
        Rename("b.pdf", "mine b.pdf");
        WritePcFile("new.pdf", "new");

        Assert.Equal("new.pdf", Assert.Single(_store.ListPcFiles()).RelativePath);
        Assert.Equal("new.pdf", Assert.Single(NewStore().ListPcFiles()).RelativePath);

        var moved = EntryAt("mine a.pdf");
        Assert.Equal(("phone-a", null, null), (moved.Origin, moved.OwnerItemKey, moved.FormerItemKey));
        Assert.Equal("phone-b", EntryAt("mine b.pdf").Origin);
        Assert.Equal(3, new FileRegistry(Paths).All().Count);
        // The next version goes under the document's own name.
        Assert.Equal(ReceiveResult.Saved, await Send("one, edited", title: "a"));
        Assert.Equal("one", File.ReadAllText(InFiles("mine a.pdf")));
        Assert.Equal("one, edited", File.ReadAllText(InFiles("a.pdf")));
    }

    [Fact]
    public async Task ListPcFiles_WhileThePhoneFileWasMovedAway_StillKnowsItWhenItReturns()
    {
        await Send("one", title: "a");
        var outside = Path.Combine(Paths.StateDir, "outside.pdf");
        File.Move(InFiles("a.pdf"), outside);
        Assert.Empty(_store.ListPcFiles());
        Assert.Empty(NewStore().ListPcFiles());
        Assert.Empty(new FileRegistry(Paths).All());

        File.Move(outside, InFiles("back.pdf"));

        Assert.Empty(NewStore().ListPcFiles());
        Assert.Equal("phone-a", EntryAt("back.pdf").Origin);
        Assert.Null(EntryAt("back.pdf").OwnerItemKey);
    }

    [Fact]
    public async Task ListPcFiles_WholeFolderAwayForAWhile_ForgetsNothing()
    {
        await Send("one", title: "a");
        var outside = Path.Combine(Paths.StateDir, "outside");
        Directory.Move(Paths.FilesDir, outside);
        Assert.Throws<SyncFolderMissingException>(() => _store.ListPcFiles());
        Assert.Throws<SyncFolderMissingException>(() => NewStore().ListPcFiles());
        Assert.False(Directory.Exists(Paths.FilesDir)); // No empty replacement.
        Directory.Move(outside, Paths.FilesDir);

        Assert.Empty(_store.ListPcFiles());
        Assert.Equal("item-1", EntryAt("a.pdf").OwnerItemKey);
    }

    [Fact]
    public async Task ListPcFiles_PhoneFileBackUnderItsOwnName_IsStillTheItems()
    {
        await Send("one", title: "a");
        var outside = Path.Combine(Paths.StateDir, "outside.pdf");
        File.Move(InFiles("a.pdf"), outside);
        _store.ListPcFiles();
        File.Move(outside, InFiles("a.pdf"));

        Assert.Empty(_store.ListPcFiles());
        Assert.Equal(ReceiveResult.Saved, await Send("two", title: "a"));

        Assert.Equal(["a.pdf"], FileNames(Paths.FilesDir));
    }

    [Fact]
    public async Task Receive_NewVersionBeforeTheRenameWasSeen_KeepsTheRenamedFileAPhoneFile()
    {
        await Send("one", title: "a");
        Rename("a.pdf", "mine.pdf");

        Assert.Equal(ReceiveResult.Saved, await Send("two", title: "a"));

        Assert.Empty(_store.ListPcFiles());
        Assert.Equal(["a.pdf", "mine.pdf"], FileNames(Paths.FilesDir));
        Assert.Equal(("phone-a", null), (EntryAt("mine.pdf").Origin, EntryAt("mine.pdf").OwnerItemKey));
    }

    [Fact]
    public async Task Receive_NewVersionWhileTheOldFileIsAway_StillKnowsTheOldOne()
    {
        await Send("one", title: "a");
        var outside = Path.Combine(Paths.StateDir, "outside.pdf");
        File.Move(InFiles("a.pdf"), outside);
        await Send("two", title: "a");
        File.Move(outside, InFiles("old.pdf"));

        Assert.Empty(_store.ListPcFiles());
    }

    [Fact]
    public async Task ListPcFiles_PhoneFileMovedOverAPcFile_IsNotOffered()
    {
        await Send("one", title: "a");
        WritePcFile("mine.pdf", "mine");
        Assert.Single(_store.ListPcFiles());

        File.Move(InFiles("a.pdf"), InFiles("mine.pdf"), overwrite: true);

        Assert.Empty(_store.ListPcFiles());
        Assert.Equal("phone-a", Assert.Single(new FileRegistry(Paths).All()).Origin);
    }

    [Fact]
    public async Task ListPcFiles_RenamedPhoneFileThatIsLocked_IsNotOfferedLater()
    {
        await Send("one", title: "a");
        Rename("a.pdf", "mine.pdf");
        using (new FileStream(InFiles("mine.pdf"), FileMode.Open, FileAccess.Read, FileShare.None))
            Assert.Empty(_store.ListPcFiles());

        Assert.Empty(_store.ListPcFiles());
        Assert.Equal("phone-a", EntryAt("mine.pdf").Origin);
    }

    [Fact]
    public void ListPcFiles_RemembersVanishedFiles_OnlyForSoLongAndSoMany()
    {
        RegistryEntry Gone(int n, DateTime vanished) => new($"id{n}", $"{n}.pdf", "phone-a", $"item-{n}",
            Sha(Bytes($"content {n}")), $"content {n}".Length, DateTime.UtcNow, VanishedUtc: vanished);
        var now = DateTime.UtcNow;
        Directory.CreateDirectory(Paths.StateDir);
        FileRegistry.Write(Path.Combine(Paths.StateDir, "registry.json"),
        [
            Gone(0, now.AddDays(-91)),
            Gone(1, now.AddDays(-89)),
            .. Enumerable.Range(2, FileRegistry.MaxVanished - 1).Select(n => Gone(n, now)),
        ]);
        WritePcFile("expired.pdf", "content 0");
        WritePcFile("known.pdf", "content 1");

        var listed = NewStore().ListPcFiles();

        Assert.Equal("expired.pdf", Assert.Single(listed).RelativePath);

        var registry = new FileRegistry(Paths);
        registry.ReplaceAll([], Enumerable.Range(0, FileRegistry.MaxVanished + 1).Select(n => Gone(n, now.AddSeconds(n))));
        Assert.Equal(FileRegistry.MaxVanished, registry.Vanished().Count);
        Assert.DoesNotContain(registry.Vanished(), e => e.FileId == "id0"); // The oldest goes first.
    }

    [Fact]
    public async Task Receive_PcEditedFilesOfTwoPhones_AreOfferedToNeither()
    {
        await Send("one", title: "a");
        await Send("two", title: "b", device: "phone-b");
        await Send("pixels", title: "scan.jpg", kind: ItemKind.Image);
        File.WriteAllText(InFiles("a.pdf"), "a edited on the pc");
        File.WriteAllText(InFiles("b.pdf"), "b edited on the pc");
        File.WriteAllText(InFiles("Images/scan.jpg"), "drawn on");

        await Send("one, new", title: "a");
        await Send("two, new", title: "b", device: "phone-b");
        await Send("pixels, new", title: "scan.jpg", kind: ItemKind.Image);

        Assert.Empty(_store.ListPcFiles());
        Assert.Equal("phone-a", EntryAt("a (نسخة الكمبيوتر).pdf").Origin);
        Assert.Equal("phone-b", EntryAt("b (نسخة الكمبيوتر).pdf").Origin);
        // The copy keeps its origin when it is renamed too.
        Rename("a (نسخة الكمبيوتر).pdf", "final.pdf");
        Assert.Empty(_store.ListPcFiles());
        Assert.Equal("a edited on the pc", File.ReadAllText(InFiles("final.pdf")));
    }

    [Fact]
    public async Task Receive_AfterPairingAgain_TakesOverTheFilesOfTheOldPairing()
    {
        WritePcFile("X.pdf", "mine");
        await Send("one", key: "1", title: "X", device: "phone-old"); // "X (2).pdf"
        await Send("two", key: "2", title: "Y", device: "phone-old");
        await Send("pixels", key: "3", title: "scan.jpg", kind: ItemKind.Image, device: "phone-old");
        var files = FileNames(Paths.FilesDir);
        _received.Clear();

        Assert.Equal(ReceiveResult.Unchanged, await Send("one", key: "1", title: "X"));
        Assert.Equal(ReceiveResult.Unchanged, await Send("two", key: "2", title: "Y"));
        Assert.Equal(ReceiveResult.Unchanged, await Send("pixels", key: "3", title: "scan.jpg", kind: ItemKind.Image));

        Assert.Equal(files, FileNames(Paths.FilesDir));
        Assert.Empty(_received);
        Assert.Equal(("phone-a", "1", "X"),
            (EntryAt("X (2).pdf").Origin, EntryAt("X (2).pdf").OwnerItemKey, EntryAt("X (2).pdf").Title));
        // From here on they are this pairing's files.
        Assert.Equal(ReceiveResult.Saved, await Send("one, new", key: "1", title: "X"));
        Assert.Equal(files, FileNames(Paths.FilesDir));
        Assert.Equal("mine", File.ReadAllText(InFiles("X.pdf")));
    }

    [Fact]
    public async Task Receive_TwoOldFilesWithTheSameNameAndContent_AreTakenOverOneEach()
    {
        await Send("one", key: "1", title: "X", device: "phone-old");
        await Send("one", key: "2", title: "X", device: "phone-old");

        Assert.Equal(ReceiveResult.Unchanged, await Send("one", key: "1", title: "X"));
        Assert.Equal(ReceiveResult.Unchanged, await Send("one", key: "2", title: "X"));
        Assert.Equal(ReceiveResult.Saved, await Send("one", key: "3", title: "X"));

        Assert.Equal(["X (2).pdf", "X (3).pdf", "X.pdf"], FileNames(Paths.FilesDir));
        Assert.Equal("1", EntryAt("X.pdf").OwnerItemKey);
        Assert.Equal("2", EntryAt("X (2).pdf").OwnerItemKey);
    }

    [Fact]
    public async Task Receive_IdenticalFileOfAPhoneStillPaired_IsNeverTakenOver()
    {
        await Send("one", title: "X", device: "phone-b");

        Assert.Equal(ReceiveResult.Saved, await Send("one", title: "X"));

        Assert.Equal("phone-b", EntryAt("X.pdf").Origin);
        Assert.Equal("phone-a", EntryAt("X (2).pdf").Origin);
    }

    [Theory]
    [InlineData("unknown")] // It may be a paired phone's: the registry was lost.
    [InlineData("pc")]
    public async Task Receive_IdenticalFileOfNoPhone_IsNotTakenOver(string origin)
    {
        WritePcFile("X.pdf", "one");
        var file = new FileInfo(InFiles("X.pdf"));
        new FileRegistry(Paths).Put(new RegistryEntry("id", "X.pdf", origin, null, Sha(Bytes("one")), file.Length,
            file.LastWriteTimeUtc));
        var data = Bytes("one");

        Assert.Equal(ReceiveResult.Saved, await NewStore().ReceiveAsync("phone-a", ItemKind.Pdf, "1", "X", Sha(data),
            new MemoryStream(data), data.Length, CancellationToken.None));

        Assert.Equal(origin, EntryAt("X.pdf").Origin);
    }

    [Fact]
    public async Task Receive_OldPairingsFileEditedOnThePc_IsNotTakenOver()
    {
        await Send("one", title: "X", device: "phone-old");
        File.WriteAllText(InFiles("X.pdf"), "edited on the pc");

        Assert.Equal(ReceiveResult.Saved, await Send("one", title: "X"));

        Assert.Equal("edited on the pc", File.ReadAllText(InFiles("X.pdf")));
        Assert.Equal("phone-old", EntryAt("X.pdf").Origin);
        Assert.Equal("phone-a", EntryAt("X (2).pdf").Origin);
        Assert.Empty(_store.ListPcFiles());
    }

    [Fact]
    public async Task Receive_OldFileWithAnotherName_IsNotTakenOver()
    {
        await Send("one", title: "X (draft)", device: "phone-old");
        await Send("one", title: "X (1)", device: "phone-old");

        Assert.Equal(ReceiveResult.Saved, await Send("one", title: "X"));

        Assert.Equal(3, FileNames(Paths.FilesDir).Length);
    }

    [Fact]
    public async Task Receive_TooLarge()
    {
        var body = new BrokenStream(); // Throws if read.

        var result = await _store.ReceiveAsync("phone-a", ItemKind.Pdf, "item-1", Title, Sha([]), body,
            600L * 1024 * 1024, CancellationToken.None);

        Assert.Equal(ReceiveResult.TooLarge, result);
        Assert.Empty(FileNames(Paths.FilesDir));
    }

    [Fact]
    public async Task Receive_TooLargeWithoutContentLength()
    {
        var result = await _store.ReceiveAsync("phone-a", ItemKind.Pdf, "item-1", Title, Sha([]),
            new ZeroStream(524_288_001), null, CancellationToken.None);

        Assert.Equal(ReceiveResult.TooLarge, result);
        Assert.Empty(FileNames(Paths.FilesDir));
        Assert.Empty(TempFiles());
    }

    [Fact]
    public async Task ListPcFiles_ExcludesPhoneFiles_AssignsStableIds()
    {
        WritePcFile("mine.pdf", "mine");
        WritePcFile("notes.txt", "not a pdf");
        await Send("one");

        var first = Assert.Single(_store.ListPcFiles());
        var second = Assert.Single(NewStore().ListPcFiles());

        Assert.Equal("mine.pdf", first.RelativePath);
        Assert.Equal("pc", first.Origin);
        Assert.Equal(Sha(Bytes("mine")), first.Sha256);
        Assert.Equal(first.FileId, second.FileId);
    }

    [Fact]
    public void ListPcFiles_RehashesChangedFiles_AndDropsVanishedOnes()
    {
        WritePcFile("mine.pdf", "mine");
        var first = Assert.Single(_store.ListPcFiles());

        File.WriteAllText(InFiles("mine.pdf"), "mine, edited");
        var changed = Assert.Single(_store.ListPcFiles());

        Assert.Equal(first.FileId, changed.FileId);
        Assert.Equal(Sha(Bytes("mine, edited")), changed.Sha256);
        File.Delete(InFiles("mine.pdf"));
        Assert.Empty(_store.ListPcFiles());
        Assert.Empty(new FileRegistry(Paths).All());
    }

    [Fact]
    public void ListPcFiles_SkipsFileThatCannotBeRead()
    {
        WritePcFile("locked.pdf", "locked");
        WritePcFile("free.pdf", "free");

        using (new FileStream(InFiles("locked.pdf"), FileMode.Open, FileAccess.Read, FileShare.None))
            Assert.Equal("free.pdf", Assert.Single(_store.ListPcFiles()).RelativePath);

        Assert.Equal(2, _store.ListPcFiles().Count);
    }

    [Fact]
    public async Task OpenPcFile_OpensOnlyPcFiles()
    {
        WritePcFile("mine.pdf", "mine");
        await Send("one");
        var id = Assert.Single(_store.ListPcFiles()).FileId;
        var phoneId = new FileRegistry(Paths).All().Single(e => e.Origin == "phone-a").FileId;

        using (var stream = _store.OpenPcFile(id))
            Assert.Equal("mine", new StreamReader(stream!).ReadToEnd());

        Assert.Null(_store.OpenPcFile(phoneId));
        Assert.Null(_store.OpenPcFile("unknown"));
        File.Delete(InFiles("mine.pdf"));
        Assert.Null(_store.OpenPcFile(id));
    }

    [Theory]
    [InlineData("صورة.jpg", "صورة.jpg")]
    [InlineData("scan.PNG", "scan.PNG")]
    [InlineData("a:b.jpeg", "a_b.jpeg")]
    [InlineData("anim.gif", "anim.jpg")]
    [InlineData("plain", "plain.jpg")]
    public async Task Receive_Image_GoesToImagesFolder(string displayName, string expected)
    {
        Assert.Equal(ReceiveResult.Saved, await Send("pixels", title: displayName, kind: ItemKind.Image));

        Assert.Equal("pixels", File.ReadAllText(Path.Combine(Paths.ImagesDir, expected)));
        Assert.Equal(Path.Combine("Images", expected), Assert.Single(_received).Path);
    }

    [Fact]
    public async Task Receive_SameKeyForPdfAndImage_KeepsBoth()
    {
        await Send("doc");
        await Send("pixels", title: "photo.jpg", kind: ItemKind.Image);

        Assert.Equal([Path.Combine("Images", "photo.jpg"), Name], FileNames(Paths.FilesDir));
    }

    [Fact]
    public async Task Receive_ConcurrentSameTitle_GetsDistinctNames()
    {
        var results = await Task.WhenAll(Enumerable.Range(0, 20)
            .Select(i => Task.Run(() => Send($"content {i}", key: $"item-{i}"))));

        Assert.All(results, r => Assert.Equal(ReceiveResult.Saved, r));
        Assert.Equal(20, FileNames(Paths.FilesDir).Length);
        Assert.Equal(20, new FileRegistry(Paths).All().Count);
    }

    [Theory]
    [InlineData(ItemKind.Pdf, "")]
    [InlineData(ItemKind.Image, "Images")]
    public async Task Receive_StagesHiddenFileInTargetFolder(ItemKind kind, string folder)
    {
        var directory = Path.Combine(Paths.FilesDir, folder);
        var during = new List<(string Name, bool Hidden)>();
        var body = new ProbeStream(Bytes("one"), () => during.AddRange(TempState.FilesIn(directory).Select(f => new FileInfo(f))
            .Select(f => (f.Name, f.Attributes.HasFlag(FileAttributes.Hidden)))));

        await _store.ReceiveAsync("phone-a", kind, "item-1", "file", Sha(Bytes("one")), body, 3,
            CancellationToken.None);

        var (name, hidden) = during[0];
        Assert.Matches(@"^\.[0-9a-f]{32}\.mpsync-tmp$", name);
        Assert.True(hidden);
        var written = Assert.Single(TempState.FilesIn(directory).Select(f => new FileInfo(f)));
        Assert.False(written.Attributes.HasFlag(FileAttributes.Hidden));
    }

    [Fact]
    public void NewStore_DeletesLeftoverStagingFiles()
    {
        Directory.CreateDirectory(Paths.ImagesDir);
        foreach (var directory in new[] { Paths.FilesDir, Paths.ImagesDir })
        {
            var leftover = Path.Combine(directory, ".abc.mpsync-tmp");
            File.WriteAllText(leftover, "partial");
            File.SetAttributes(leftover, FileAttributes.Hidden);
        }
        WritePcFile("mine.pdf", "mine");

        NewStore();

        Assert.Equal(["mine.pdf"], FileNames(Paths.FilesDir));
    }

    [Theory]
    [InlineData("x.pdf", "x.pdf")]
    [InlineData("x.PDF", "x.pdf")]
    [InlineData("x.pdf.pdf", "x.pdf.pdf")]
    public async Task Receive_PdfTitleWithExtension_IsNotDoubled(string title, string expected)
    {
        await Send("one", title: title);

        Assert.Equal([expected], FileNames(Paths.FilesDir));
    }

    private sealed class ProbeStream(byte[] data, Action onSecondRead) : MemoryStream(data)
    {
        private int _reads;

        public override ValueTask<int> ReadAsync(Memory<byte> buffer, CancellationToken ct = default)
        {
            if (++_reads == 2) onSecondRead();
            return base.ReadAsync(buffer, ct);
        }
    }

    private class ZeroStream(long length) : Stream
    {
        private long _left = length;

        public override bool CanRead => true;
        public override bool CanSeek => false;
        public override bool CanWrite => false;
        public override long Length => throw new NotSupportedException();
        public override long Position { get => throw new NotSupportedException(); set => throw new NotSupportedException(); }

        public override int Read(byte[] buffer, int offset, int count)
        {
            var read = (int)Math.Min(count, _left);
            Array.Clear(buffer, offset, read);
            _left -= read;
            return read;
        }

        public override void Flush() { }
        public override long Seek(long offset, SeekOrigin origin) => throw new NotSupportedException();
        public override void SetLength(long value) => throw new NotSupportedException();
        public override void Write(byte[] buffer, int offset, int count) => throw new NotSupportedException();
    }

    // Delivers a few bytes, then fails like a dropped connection.
    private sealed class BrokenStream() : ZeroStream(long.MaxValue)
    {
        private bool _started;

        public override int Read(byte[] buffer, int offset, int count)
        {
            if (_started) throw new IOException("connection lost");
            _started = true;
            return base.Read(buffer, offset, Math.Min(count, 4));
        }
    }
}
