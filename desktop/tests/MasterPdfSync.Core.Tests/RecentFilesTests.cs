namespace MasterPdfSync.Core.Tests;

public sealed class RecentFilesTests : IDisposable
{
    private readonly TempState _temp = new();
    private readonly FileRegistry _registry;
    private readonly DateTimeOffset _now = new(2026, 12, 25, 10, 0, 0, TimeSpan.Zero);

    public RecentFilesTests()
    {
        Directory.CreateDirectory(Paths.ImagesDir);
        _registry = new FileRegistry(Paths);
    }

    public void Dispose() => _temp.Dispose();

    private SyncPaths Paths => _temp.Paths;

    private string StateFile => Path.Combine(Paths.StateDir, "recent.json");

    private RecentTransfer Transfer(string path, string id = "id", string sha = "sha", bool arrived = true, int n = 0) =>
        new(_registry.Folder.Id, path, id, sha, arrived, "Pixel", _now.AddMinutes(n));

    private string InFiles(string name) => Path.Combine(Paths.FilesDir, name);

    private RegistryEntry Entry(string id, string path, string sha = "sha") =>
        new(id, path, "phone-a", "item", sha, 1, DateTime.UtcNow);

    [Fact]
    public void KeepsTheLast30_NewestFirst_AcrossRestarts()
    {
        var recent = new RecentFiles(Paths);
        for (var n = 0; n < 35; n++) recent.Add(Transfer($"{n}.pdf", n: n));

        foreach (var list in new[] { recent.All(), new RecentFiles(Paths).All() })
        {
            Assert.Equal(30, list.Count);
            Assert.Equal("34.pdf", list[0].RelativePath);
            Assert.Equal("5.pdf", list[^1].RelativePath);
        }
        Assert.StartsWith("[", File.ReadAllText(StateFile)); // Plain JSON.
    }

    [Theory]
    [InlineData("{half")]
    [InlineData("null")]
    [InlineData("{}")]
    public void DamagedFile_StartsEmpty(string content)
    {
        Directory.CreateDirectory(Paths.StateDir);
        File.WriteAllText(StateFile, content);

        var recent = new RecentFiles(Paths);

        Assert.Empty(recent.All());
        recent.Add(Transfer("a.pdf"));
        Assert.Single(new RecentFiles(Paths).All());
    }

    [Fact]
    public void EntriesThatLackSomething_AreLeftOut()
    {
        new RecentFiles(Paths).Add(Transfer("a.pdf"));
        File.WriteAllText(StateFile, File.ReadAllText(StateFile).Replace("[", "[null,{},"));

        Assert.Equal("a.pdf", Assert.Single(new RecentFiles(Paths).All()).RelativePath);
    }

    [Fact]
    public void FailureToSave_DoesNotReachTheTransfer()
    {
        var recent = new RecentFiles(Paths);
        recent.Add(Transfer("a.pdf"));
        using (new FileStream(StateFile, FileMode.Open, FileAccess.Read, FileShare.None))
            recent.Add(Transfer("b.pdf"));

        Assert.Equal(2, recent.All().Count);
    }

    [Fact]
    public void Locate_FindsTheFile_AlsoAfterARename()
    {
        File.WriteAllText(InFiles("a.pdf"), "x");
        Assert.Equal(InFiles("a.pdf"), RecentFiles.Locate(Transfer("a.pdf"), _registry, Paths));

        File.Move(InFiles("a.pdf"), InFiles("new name.pdf"));
        Assert.Null(RecentFiles.Locate(Transfer("a.pdf"), _registry, Paths));
        _registry.Put(Entry("id", "new name.pdf"));
        Assert.Equal(InFiles("new name.pdf"), RecentFiles.Locate(Transfer("a.pdf"), _registry, Paths));
    }

    [Fact]
    public void Locate_FollowsAPcFileByItsContent()
    {
        // A PC file that is renamed is registered under a new id.
        File.WriteAllText(InFiles("new name.pdf"), "x");
        _registry.Put(Entry("other id", "new name.pdf"));

        Assert.Equal(InFiles("new name.pdf"), RecentFiles.Locate(Transfer("a.pdf"), _registry, Paths));
        Assert.Null(RecentFiles.Locate(Transfer("a.pdf", sha: "another"), _registry, Paths));
    }

    [Fact]
    public void Locate_DoesNotTakeAnotherFileWithTheOldName()
    {
        File.WriteAllText(InFiles("a.pdf"), "x");
        _registry.Put(Entry("other id", "a.pdf", "other sha"));

        Assert.Null(RecentFiles.Locate(Transfer("a.pdf"), _registry, Paths));
    }

    [Fact]
    public void Locate_OnlyLooksInTheFolderTheTransferWasIn()
    {
        File.WriteAllText(InFiles("a.pdf"), "x");
        var other = Paths with { FilesDir = Path.Combine(Paths.StateDir, "other") };
        Directory.CreateDirectory(other.FilesDir);
        File.WriteAllText(Path.Combine(other.FilesDir, "a.pdf"), "x");

        Assert.Null(RecentFiles.Locate(Transfer("a.pdf"), new FileRegistry(other), other));
    }

    [Fact]
    public void FolderMoved_TakesTheEntriesAlong()
    {
        var recent = new RecentFiles(Paths);
        recent.Add(Transfer("a.pdf"));
        var other = Paths with { FilesDir = Path.Combine(Paths.StateDir, "other") };
        Directory.CreateDirectory(other.FilesDir);
        File.WriteAllText(Path.Combine(other.FilesDir, "a.pdf"), "x");

        var there = new FileRegistry(other);
        there.SaveForFolder();
        recent.FolderMoved(_registry.Folder.Id, there.Folder.Id);

        var entry = Assert.Single(new RecentFiles(Paths).All());
        Assert.NotNull(RecentFiles.Locate(entry, new FileRegistry(other), other));
    }

    [Theory]
    [InlineData("a.pdf", true)]
    [InlineData("A.PDF", true)]
    [InlineData(@"Images\a.jpg", true)]
    [InlineData(@"Images\a.JPEG", true)]
    [InlineData(@"Images\a.png", true)]
    [InlineData("a.exe", false)]
    [InlineData("a.pdf.lnk", false)]
    [InlineData("a", false)]
    [InlineData(@"..\outside.pdf", false)]
    [InlineData(@"Images\..\..\outside.pdf", false)]
    [InlineData("a.exe:hidden.pdf", false)] // A stream hidden in another file.
    public void Locate_OnlyFilesThatMayBeOpened(string path, bool allowed)
    {
        Write(InFiles("a.pdf"), InFiles("a.exe"), InFiles("a.pdf.lnk"), InFiles("a"), InFiles(@"..\outside.pdf"),
            InFiles("a.exe:hidden.pdf"), InFiles(@"Images\a.jpg"), InFiles(@"Images\a.jpeg"), InFiles(@"Images\a.png"));

        Assert.Equal(allowed, RecentFiles.Locate(Transfer(path), _registry, Paths) is not null);

        // An absolute path is no way out either.
        Assert.Null(RecentFiles.Locate(Transfer(Path.GetFullPath(InFiles(@"..\outside.pdf"))), _registry, Paths));
        // Nor is a registry that was tampered with.
        _registry.Put(Entry("id", path));
        Assert.Equal(allowed, RecentFiles.Locate(Transfer("a.pdf"), _registry, Paths) is not null);
    }

    private static void Write(params string[] files)
    {
        foreach (var file in files) File.WriteAllText(file, "x");
    }
}
