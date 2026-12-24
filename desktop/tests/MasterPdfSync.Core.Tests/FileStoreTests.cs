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

    public FileStoreTests()
    {
        _store = NewStore();
        _store.Received += (device, path) => _received.Add((device, path));
    }

    public void Dispose() => _temp.Dispose();

    private SyncPaths Paths => _temp.Paths;

    private FileStore NewStore() => new(Paths, new FileRegistry(Paths));

    private static byte[] Bytes(string text) => Encoding.UTF8.GetBytes(text);

    private static string Sha(byte[] data) => Convert.ToHexStringLower(SHA256.HashData(data));

    private Task<ReceiveResult> Send(string content, string key = "item-1", string title = Title,
        ItemKind kind = ItemKind.Pdf) =>
        _store.ReceiveAsync("phone-a", kind, key, title, Sha(Bytes(content)),
            new MemoryStream(Bytes(content)), content.Length, CancellationToken.None);

    private string InFiles(string name) => Path.Combine(Paths.FilesDir, name);

    private void WritePcFile(string name, string content)
    {
        Directory.CreateDirectory(Paths.FilesDir);
        File.WriteAllText(InFiles(name), content);
    }

    private string[] FileNames(string dir) => Directory.Exists(dir)
        ? Directory.GetFiles(dir, "*", SearchOption.AllDirectories).Select(f => Path.GetRelativePath(dir, f)).Order().ToArray()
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
        Assert.Equal(PcCopyName, Assert.Single(_store.ListPcFiles()).RelativePath);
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
        var body = new ProbeStream(Bytes("one"), () => during.AddRange(new DirectoryInfo(directory).GetFiles()
            .Select(f => (f.Name, f.Attributes.HasFlag(FileAttributes.Hidden)))));

        await _store.ReceiveAsync("phone-a", kind, "item-1", "file", Sha(Bytes("one")), body, 3,
            CancellationToken.None);

        var (name, hidden) = during[0];
        Assert.Matches(@"^\.[0-9a-f]{32}\.mpsync-tmp$", name);
        Assert.True(hidden);
        var written = Assert.Single(new DirectoryInfo(directory).GetFiles());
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
