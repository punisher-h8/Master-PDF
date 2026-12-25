using System.Security.Cryptography;
using System.Text;

namespace MasterPdfSync.Core.Tests;

public sealed class PdfImporterTests : IDisposable
{
    private readonly TempState _temp = new();
    private readonly string _desktop; // Where the files are dropped from.
    private readonly FileStore _store;
    private readonly List<double> _progress = [];

    public PdfImporterTests()
    {
        Directory.CreateDirectory(Paths.ImagesDir);
        _desktop = Path.Combine(Paths.StateDir, "desktop");
        Directory.CreateDirectory(_desktop);
        _store = new FileStore(Paths, new FileRegistry(Paths), _ => true);
    }

    public void Dispose() => _temp.Dispose();

    private SyncPaths Paths => _temp.Paths;

    private string InFiles(string name) => Path.Combine(Paths.FilesDir, name);

    private string Source(string name, string content = "content")
    {
        var path = Path.Combine(_desktop, name);
        File.WriteAllText(path, content);
        return path;
    }

    private Task<ImportResult> Import(params string[] sources) =>
        new PdfImporter(_store, Paths).ImportAsync(sources, _progress.Add, CancellationToken.None);

    private string[] Names() => TempState.FilesIn(Paths.FilesDir).Select(Path.GetFileName).Order().ToArray()!;

    [Fact]
    public async Task Pdfs_AreCopiedNotMoved_AndThenOffered()
    {
        var one = Source("one.pdf", "1");
        var two = Source("TWO.PDF", "22");
        var written = new DateTime(2024, 5, 6, 7, 8, 9, DateTimeKind.Utc);
        File.SetLastWriteTimeUtc(one, written);

        var result = await Import(one, two);

        Assert.Equal(["one.pdf", "TWO.PDF"], result.Copied);
        Assert.Empty(result.Skipped);
        Assert.True(File.Exists(one) && File.Exists(two));
        Assert.Equal("1", File.ReadAllText(InFiles("one.pdf")));
        Assert.Equal(written, File.GetLastWriteTimeUtc(InFiles("one.pdf")));
        Assert.False(File.GetAttributes(InFiles("one.pdf")).HasFlag(FileAttributes.Hidden));
        Assert.Equal(["one.pdf", "TWO.PDF"], _store.ListPcFiles().Select(e => e.RelativePath).Order());
        Assert.Equal(1.0, _progress[^1]);
    }

    [Fact]
    public async Task TakenName_GetsACounter()
    {
        File.WriteAllText(InFiles("one.pdf"), "already here");

        var result = await Import(Source("one.pdf", "new"));

        Assert.Equal(["one (2).pdf"], result.Copied);
        Assert.Equal("already here", File.ReadAllText(InFiles("one.pdf")));
        Assert.Equal("new", File.ReadAllText(InFiles("one (2).pdf")));
    }

    [Fact]
    public async Task MixedDrop_CopiesThePdfsAndNamesTheRest()
    {
        var folder = Path.Combine(_desktop, "folder.pdf");
        Directory.CreateDirectory(folder);
        var missing = Path.Combine(_desktop, "gone.pdf");

        var result = await Import(Source("one.pdf"), Source("photo.jpg"), folder, Source("notes"), missing);

        Assert.Equal(["one.pdf"], result.Copied);
        Assert.Equal([("photo.jpg", SkipReason.NotPdf), ("folder.pdf", SkipReason.Folder), ("notes", SkipReason.NotPdf),
            ("gone.pdf", SkipReason.Unreadable)], result.Skipped.Select(s => (s.Name, s.Reason)));
        Assert.Equal(["one.pdf"], Names());
    }

    [Fact]
    public async Task FileAlreadyInTheFolder_IsNotCopiedAgain()
    {
        File.WriteAllText(InFiles("one.pdf"), "1");
        File.WriteAllText(InFiles(@"Images\inside.pdf"), "2");

        var result = await Import(InFiles("one.pdf"), Path.Combine(Paths.FilesDir.ToUpperInvariant(), "one.pdf"),
            InFiles(@"Images\inside.pdf"));

        Assert.Equal(["inside.pdf"], result.Copied); // It was not in the root, where phones are offered files from.
        Assert.All(result.Skipped, s => Assert.Equal(SkipReason.AlreadyThere, s.Reason));
        Assert.Equal(["inside.pdf", "one.pdf"], Names());
    }

    [Fact]
    public async Task SameFileTwiceInOneDrop_IsCopiedOnce()
    {
        var one = Source("one.pdf");

        Assert.Single((await Import(one, one)).Copied);
    }

    [Fact]
    public async Task LockedSource_IsSkipped_AndLeavesNothing()
    {
        var locked = Source("locked.pdf");
        using var held = new FileStream(locked, FileMode.Open, FileAccess.Write, FileShare.None);

        var result = await Import(locked, Source("one.pdf"));

        Assert.Equal(["one.pdf"], result.Copied);
        Assert.Equal(SkipReason.Unreadable, Assert.Single(result.Skipped).Reason);
        Assert.Equal(["one.pdf"], Names());
    }

    [Fact]
    public async Task HalfCopiedFile_IsNeverListed()
    {
        var sizes = new List<int>();
        var staged = new List<string>();
        var big = Path.Combine(_desktop, "big.pdf");
        File.WriteAllBytes(big, new byte[1_000_000]);

        await new PdfImporter(_store, Paths).ImportAsync([big], done =>
        {
            if (done >= 1) return;
            sizes.Add(_store.ListPcFiles().Count);
            staged.AddRange(TempState.FilesIn(Paths.FilesDir));
        }, CancellationToken.None);

        Assert.True(sizes.Count > 1);
        Assert.All(sizes, s => Assert.Equal(0, s));
        Assert.All(staged, f => Assert.EndsWith(".mpsync-tmp", f));
        Assert.Single(_store.ListPcFiles());
    }

    [Fact]
    public async Task Cancelling_LeavesNothingHalfDone()
    {
        var big = Path.Combine(_desktop, "big.pdf");
        File.WriteAllBytes(big, new byte[1_000_000]);
        using var cancel = new CancellationTokenSource();

        await Assert.ThrowsAnyAsync<OperationCanceledException>(() =>
            new PdfImporter(_store, Paths).ImportAsync([big], _ => cancel.Cancel(), cancel.Token));

        Assert.Empty(Names());
    }

    [Fact]
    public async Task MissingFolder_IsNotReplaced()
    {
        File.WriteAllText(InFiles("a.pdf"), "1");
        _store.ListPcFiles();
        Directory.Move(Paths.FilesDir, Paths.FilesDir + "-away");

        await Assert.ThrowsAsync<SyncFolderMissingException>(() => Import(Source("one.pdf")));

        Assert.False(Directory.Exists(Paths.FilesDir));
    }

    [Fact]
    public async Task NameOfAPhoneFileJustDeleted_DoesNotMakeItAPhoneFile()
    {
        var data = Encoding.UTF8.GetBytes("from the phone");
        await _store.ReceiveAsync("phone-a", ItemKind.Pdf, "item", "one", Convert.ToHexStringLower(SHA256.HashData(data)),
            new MemoryStream(data), data.Length, CancellationToken.None);
        File.Delete(InFiles("one.pdf"));

        await Import(Source("one.pdf", "another document"));

        Assert.Equal("one.pdf", Assert.Single(_store.ListPcFiles()).RelativePath);
    }

    [Fact]
    public async Task FileAPhoneOnceSent_IsOfferedWhenTheUserAddsIt()
    {
        await SendFromPhone("the same", "doc");
        var own = Path.Combine(_desktop, "doc.pdf");
        File.Move(InFiles("doc.pdf"), own);
        _store.ListPcFiles();

        Assert.Equal(["doc.pdf"], (await Import(own)).Copied);

        var offered = Assert.Single(_store.ListPcFiles());
        Assert.Equal(offered, Assert.Single(new FileStore(Paths, new FileRegistry(Paths), _ => true).ListPcFiles()));
        // Also after it was saved again without a change, and after a rename.
        File.SetLastWriteTimeUtc(InFiles("doc.pdf"), DateTime.UtcNow.AddHours(-1));
        Assert.Equal(offered.FileId, Assert.Single(_store.ListPcFiles()).FileId);
        File.Move(InFiles("doc.pdf"), InFiles("my name.pdf"));
        Assert.Equal("my name.pdf", Assert.Single(_store.ListPcFiles()).RelativePath);
    }

    [Fact]
    public async Task FileAPhoneSent_NextToIt_IsOfferedUnderItsOwnName()
    {
        await SendFromPhone("the same", "doc");

        Assert.Equal(["doc (2).pdf"], (await Import(Source("doc.pdf", "the same"))).Copied);

        Assert.Equal("doc (2).pdf", Assert.Single(_store.ListPcFiles()).RelativePath);
    }

    private Task SendFromPhone(string content, string title)
    {
        var data = Encoding.UTF8.GetBytes(content);
        return _store.ReceiveAsync("phone-a", ItemKind.Pdf, "item", title, Convert.ToHexStringLower(SHA256.HashData(data)),
            new MemoryStream(data), data.Length, CancellationToken.None);
    }

    [Fact]
    public async Task FileOverTheLimit_IsCopiedAndNamedAsNotSent()
    {
        var big = Path.Combine(_desktop, "big.pdf");
        using (var file = new FileStream(big, FileMode.CreateNew)) file.SetLength(524_288_001);

        var result = await Import(big, Source("one.pdf"));

        Assert.Equal(["big.pdf", "one.pdf"], result.Copied);
        Assert.Equal(["big.pdf"], result.TooLarge);
        Assert.Equal("one.pdf", Assert.Single(_store.ListPcFiles()).RelativePath);
    }
}
