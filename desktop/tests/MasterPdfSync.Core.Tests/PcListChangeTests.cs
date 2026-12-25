using System.Security.Cryptography;
using System.Text;

namespace MasterPdfSync.Core.Tests;

/// <summary>When the store says that the list of PC files changed.</summary>
public sealed class PcListChangeTests : IDisposable
{
    private readonly TempState _temp = new();
    private readonly FileStore _store;
    private int _changes;

    public PcListChangeTests()
    {
        Directory.CreateDirectory(_temp.Paths.FilesDir);
        _store = NewStore();
    }

    public void Dispose() => _temp.Dispose();

    private FileStore NewStore()
    {
        var store = new FileStore(_temp.Paths, new FileRegistry(_temp.Paths), _ => true);
        store.PcFilesChanged += () => _changes++;
        return store;
    }

    private string InFiles(string name) => Path.Combine(_temp.Paths.FilesDir, name);

    private int ChangesAfterListing()
    {
        _changes = 0;
        _store.ListPcFiles();
        return _changes;
    }

    private Task<ReceiveResult> Send(string content, string title)
    {
        var data = Encoding.UTF8.GetBytes(content);
        return _store.ReceiveAsync("phone-a", ItemKind.Pdf, "item", title,
            Convert.ToHexStringLower(SHA256.HashData(data)), new MemoryStream(data), data.Length, CancellationToken.None);
    }

    [Fact]
    public void NewChangedRenamedAndRemovedPcFiles_EachCountOnce()
    {
        Assert.Equal(0, ChangesAfterListing());

        File.WriteAllText(InFiles("a.pdf"), "one");
        Assert.Equal(1, ChangesAfterListing());
        Assert.Equal(0, ChangesAfterListing());

        File.WriteAllText(InFiles("a.pdf"), "another");
        Assert.Equal(1, ChangesAfterListing());

        File.Move(InFiles("a.pdf"), InFiles("b.pdf"));
        Assert.Equal(1, ChangesAfterListing());

        File.Delete(InFiles("b.pdf"));
        Assert.Equal(1, ChangesAfterListing());
        Assert.Equal(0, ChangesAfterListing());
    }

    [Fact]
    public async Task PhoneFiles_DoNotCount()
    {
        await Send("one", "a");
        Assert.Equal(0, ChangesAfterListing());
        await Send("two", "a");
        Assert.Equal(0, ChangesAfterListing());
        File.Move(InFiles("a.pdf"), InFiles("renamed.pdf"));
        Assert.Equal(0, ChangesAfterListing());
        File.WriteAllText(InFiles("renamed.pdf"), "edited on the pc");
        Assert.Equal(0, ChangesAfterListing());
        File.Delete(InFiles("renamed.pdf"));
        Assert.Equal(0, ChangesAfterListing());
    }

    [Fact]
    public void SavingTheSameContentAgain_DoesNotCount()
    {
        File.WriteAllText(InFiles("a.pdf"), "one");
        ChangesAfterListing();

        File.SetLastWriteTimeUtc(InFiles("a.pdf"), DateTime.UtcNow.AddHours(-1));

        Assert.Equal(0, ChangesAfterListing());
    }

    [Fact]
    public void FileBeingWritten_CountsOnlyOnceItIsComplete()
    {
        File.WriteAllText(InFiles("a.pdf"), "one");
        ChangesAfterListing();
        using (var writer = new FileStream(InFiles("a.pdf"), FileMode.Open, FileAccess.Write, FileShare.ReadWrite))
        {
            writer.Write("half"u8);
            writer.Flush();
            Assert.Equal(0, ChangesAfterListing()); // Neither announced nor taken for removed.
        }

        Assert.Equal(1, ChangesAfterListing());
    }

    [Fact]
    public void UnsettledFile_IsLeftForTheNextScan()
    {
        File.WriteAllText(InFiles("a.pdf"), "half");
        File.WriteAllText(InFiles("b.pdf"), "done");

        var scan = _store.Scan(new HashSet<string>(StringComparer.OrdinalIgnoreCase) { "A.PDF" });

        Assert.Equal("b.pdf", Assert.Single(scan.Listed).RelativePath);
        Assert.True(scan.Incomplete);
        Assert.False(_store.Scan(new HashSet<string>()).Incomplete);
        Assert.Equal(2, _store.ListPcFiles().Count);
    }

    [Fact]
    public void ChangesMadeWhileTheProgramWasClosed_Count()
    {
        File.WriteAllText(InFiles("a.pdf"), "one");
        ChangesAfterListing();
        var restarted = NewStore();
        _changes = 0;
        restarted.ListPcFiles();
        Assert.Equal(0, _changes);

        File.WriteAllText(InFiles("b.pdf"), "two");
        NewStore().ListPcFiles();

        Assert.Equal(1, _changes);
    }
}
