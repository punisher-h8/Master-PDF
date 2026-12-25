using System.Security.Cryptography;
using System.Text;

namespace MasterPdfSync.Core.Tests;

/// <summary>Moving the files to another folder, and every way that can fail.</summary>
public sealed class FolderMoveTests : IDisposable
{
    private readonly TempState _temp = new();
    private readonly SyncPaths _to;
    private readonly FileRegistry _registry;
    private readonly FileStore _store;
    private string? _setting;

    public FolderMoveTests()
    {
        _to = From with { FilesDir = From.FilesDir + "-new", CreateFilesDir = false };
        _registry = new FileRegistry(From);
        _store = new FileStore(From, _registry, _ => true);
    }

    public void Dispose()
    {
        foreach (var file in Directory.EnumerateFiles(Path.GetDirectoryName(From.FilesDir)!, "*",
            SearchOption.AllDirectories)) File.SetAttributes(file, FileAttributes.Normal);
        _temp.Dispose();
    }

    private SyncPaths From => _temp.Paths;

    private static string Sha(byte[] data) => Convert.ToHexStringLower(SHA256.HashData(data));

    private static Task<ReceiveResult> Send(FileStore store, string content, string title, string device = "phone-a",
        ItemKind kind = ItemKind.Pdf)
    {
        var data = Encoding.UTF8.GetBytes(content);
        return store.ReceiveAsync(device, kind, "item-" + title, title, Sha(data), new MemoryStream(data), data.Length,
            CancellationToken.None);
    }

    private static string[] Files(string folder) => Directory.Exists(folder)
        ? Directory.GetFiles(folder, "*", new EnumerationOptions { RecurseSubdirectories = true, AttributesToSkip = 0 })
            .Select(f => Path.GetRelativePath(folder, f)).Where(f => f != SyncFolder.MarkerName).Order(StringComparer.Ordinal).ToArray()
        : [];

    // Files of two phones and of the PC, one phone file edited here, and things the program does not manage.
    private async Task FillAsync()
    {
        await Send(_store, "one", "a");
        await Send(_store, "two", "b", "phone-b");
        await Send(_store, "three", "edited");
        await Send(_store, "pixels", "scan.jpg", kind: ItemKind.Image);
        File.WriteAllText(In(From, "edited.pdf"), "three, edited on the pc");
        File.WriteAllText(In(From, "pc.pdf"), "mine");
        File.WriteAllText(In(From, "notes.txt"), "not managed");
        Directory.CreateDirectory(In(From, "sub"));
        File.WriteAllText(In(From, @"sub\deep.pdf"), "not managed");
        Directory.CreateDirectory(In(From, @"Images\album"));
        File.WriteAllText(In(From, @"Images\album\x.png"), "own picture");
        _store.ListPcFiles();
    }

    private static readonly string[] Managed =
        [@"Images\album\x.png", @"Images\scan.jpg", "a.pdf", "b.pdf", "edited.pdf", "pc.pdf"];
    private static readonly string[] Unmanaged = ["notes.txt", @"sub\deep.pdf"];

    private static string In(SyncPaths paths, string name) => Path.Combine(paths.FilesDir, name);

    private FolderMove NewMove() => new(From, _to, _registry, () => _setting = _to.FilesDir);

    private int Move(FolderMove? move = null) => (move ?? NewMove()).Run(_ => { }, CancellationToken.None);

    private Dictionary<string, string> Snapshot() =>
        Files(From.FilesDir).ToDictionary(f => f, f => File.ReadAllText(In(From, f)));

    private void AssertNothingChanged(Dictionary<string, string> before, bool targetExisted = false)
    {
        Assert.Equal(before, Snapshot());
        Assert.Null(_setting);
        Assert.Equal(targetExisted, Directory.Exists(_to.FilesDir));
        Assert.DoesNotContain(Files(_to.FilesDir), f => f != "own.txt");
        // The old folder works as before, and nothing of the attempt is remembered.
        var registry = new FileRegistry(From);
        Assert.Empty(registry.Elsewhere());
        var store = new FileStore(From, registry, _ => true);
        Assert.Equal("pc.pdf", Assert.Single(store.ListPcFiles()).RelativePath);
    }

    [Fact]
    public async Task Move_TakesTheManagedFilesOnly()
    {
        await FillAsync();
        var progress = new List<double>();

        var left = NewMove().Run(progress.Add, CancellationToken.None);

        Assert.Equal(0, left);
        Assert.Equal(_to.FilesDir, _setting);
        Assert.Equal(Managed, Files(_to.FilesDir));
        Assert.Equal(Unmanaged, Files(From.FilesDir));
        Assert.False(Directory.Exists(From.ImagesDir));
        Assert.Equal(1.0, progress[^1]);
        Assert.Equal(progress.Order(), progress);
        Assert.False(File.GetAttributes(In(_to, "a.pdf")).HasFlag(FileAttributes.Hidden));
    }

    [Fact]
    public async Task Move_KeepsEveryRuleAboutWhoOwnsAFile()
    {
        await FillAsync();
        await Send(_store, "old name", "before");
        await Send(_store, "x", "gone");
        File.Move(In(From, "gone.pdf"), Path.Combine(From.StateDir, "gone.pdf"));
        var pcId = Assert.Single(_store.ListPcFiles()).FileId;

        Move();

        var registry = new FileRegistry(_to);
        var store = new FileStore(_to, registry, _ => true);
        // Phone files are still not offered, and the PC's own keeps its id.
        Assert.Equal(pcId, Assert.Single(store.ListPcFiles()).FileId);
        Assert.Equal("phone-b", registry.All().Single(e => e.RelativePath == "b.pdf").Origin);
        // What a phone sends again is known; its new version replaces the file in place.
        Assert.Equal(ReceiveResult.Unchanged, await Send(store, "one", "a"));
        Assert.Equal(ReceiveResult.Saved, await Send(store, "one, new", "a"));
        Assert.Equal("one, new", File.ReadAllText(In(_to, "a.pdf")));
        Assert.Equal(ReceiveResult.Saved, await Send(store, "pixels, new", "scan.jpg", kind: ItemKind.Image));
        Assert.Equal(2, Files(_to.ImagesDir).Length);
        // The edited one is still kept aside.
        Assert.Equal(ReceiveResult.Saved, await Send(store, "three, new", "edited"));
        Assert.Equal("three, edited on the pc", File.ReadAllText(In(_to, "edited (نسخة الكمبيوتر).pdf")));
        // A phone file that was away during the move is still recognised.
        File.Move(Path.Combine(From.StateDir, "gone.pdf"), In(_to, "back.pdf"));
        Assert.Equal(pcId, Assert.Single(store.ListPcFiles()).FileId);
    }

    [Theory]
    [InlineData(0)] // Rounded times, as on a USB drive with FAT.
    [InlineData(1)]
    public async Task Move_ToADriveWithCoarseTimes_KeepsTheRules(int seconds)
    {
        await FillAsync();
        var move = NewMove();
        move.Copied = copy =>
        {
            var time = File.GetLastWriteTimeUtc(copy);
            File.SetLastWriteTimeUtc(copy, new DateTime(time.Ticks / TimeSpan.TicksPerSecond * TimeSpan.TicksPerSecond,
                DateTimeKind.Utc).AddSeconds(seconds));
        };

        Move(move);

        var store = new FileStore(_to, new FileRegistry(_to), _ => true);
        Assert.Equal(ReceiveResult.Saved, await Send(store, "one, new", "a"));
        Assert.Equal(ReceiveResult.Saved, await Send(store, "three, new", "edited"));
        Assert.Equal(["a.pdf", "b.pdf", "edited (نسخة الكمبيوتر).pdf", "edited.pdf", "pc.pdf"],
            Files(_to.FilesDir).Where(f => !f.StartsWith("Images")));
    }

    [Fact]
    public async Task Move_BackAgain_Works()
    {
        await FillAsync();
        Move();
        var registry = new FileRegistry(_to);

        new FolderMove(_to, From, registry, () => _setting = From.FilesDir).Run(_ => { }, CancellationToken.None);

        Assert.Equal(Managed.Concat(Unmanaged).Order(StringComparer.Ordinal), Files(From.FilesDir));
        Assert.Empty(new FileRegistry(From).Elsewhere());
        Assert.Single(new FileStore(From, new FileRegistry(From), _ => true).ListPcFiles());
    }

    [Fact]
    public async Task Move_IntoAFolderUsedBefore_KeepsWhatWasKnownThere()
    {
        // The new folder was used first and left with its files in it.
        Directory.CreateDirectory(_to.FilesDir);
        var first = new FileStore(_to, new FileRegistry(_to), _ => true);
        await Send(first, "from there", "there");
        first.PrepareToLeave();
        Directory.CreateDirectory(From.FilesDir);
        var registry = new FileRegistry(From);
        var store = new FileStore(From, registry, _ => true);
        await Send(store, "one", "a");

        new FolderMove(From, _to, registry, () => { }).Run(_ => { }, CancellationToken.None);

        Assert.Empty(new FileStore(_to, new FileRegistry(_to), _ => true).ListPcFiles());
        Assert.Equal(["a.pdf", "there.pdf"], new FileRegistry(_to).All().Select(e => e.RelativePath).Order());
    }

    [Fact]
    public async Task ReadOnlyFiles_AreMovedAndStayReadOnly()
    {
        await FillAsync();
        File.SetAttributes(In(From, "pc.pdf"), FileAttributes.ReadOnly);

        Assert.Equal(0, Move());

        Assert.False(File.Exists(In(From, "pc.pdf")));
        Assert.True(File.GetAttributes(In(_to, "pc.pdf")).HasFlag(FileAttributes.ReadOnly));
    }

    [Fact]
    public async Task SourceThatCannotBeRead_LeavesEverythingAsItWas()
    {
        await FillAsync();
        var before = Snapshot();
        using (new FileStream(In(From, "pc.pdf"), FileMode.Open, FileAccess.Read, FileShare.None))
        {
            var error = Assert.Throws<FolderMoveException>(() => Move());
            Assert.Equal("pc.pdf", error.FileName);
        }

        AssertNothingChanged(before);
    }

    [Fact]
    public async Task CopyThatIsNotTheSame_LeavesEverythingAsItWas()
    {
        await FillAsync();
        var before = Snapshot();
        var move = NewMove();
        var copies = 0;
        move.Copied = copy =>
        {
            if (++copies != 3) return;
            using var damaged = new FileStream(copy, FileMode.Open, FileAccess.Write);
            damaged.WriteByte(0);
        };

        Assert.Throws<FolderMoveException>(() => Move(move));

        AssertNothingChanged(before);
    }

    [Fact]
    public async Task NameTakenMeanwhile_LeavesEverythingAsItWas()
    {
        await FillAsync();
        var before = Snapshot();
        Directory.CreateDirectory(_to.FilesDir);
        var move = NewMove();
        move.Copied = _ => File.WriteAllText(In(_to, "pc.pdf"), "somebody else's");

        Assert.Throws<FolderMoveException>(() => Move(move));

        Assert.Equal(before, Snapshot());
        Assert.Equal(["pc.pdf"], Files(_to.FilesDir));
        Assert.Equal("somebody else's", File.ReadAllText(In(_to, "pc.pdf")));
        File.Delete(In(_to, "pc.pdf"));
        AssertNothingChanged(before, targetExisted: true);
    }

    [Fact]
    public async Task RegistryThatCannotBeSaved_LeavesEverythingAsItWas()
    {
        await FillAsync();
        var before = Snapshot();
        using (new FileStream(Path.Combine(From.StateDir, "registry.json"), FileMode.Open, FileAccess.Read, FileShare.Read))
            Assert.Throws<FolderMoveException>(() => Move());

        AssertNothingChanged(before);
    }

    [Fact]
    public async Task SettingThatCannotBeSaved_LeavesEverythingAsItWas()
    {
        await FillAsync();
        var before = Snapshot();

        Assert.Throws<FolderMoveException>(() =>
            Move(new FolderMove(From, _to, _registry, () => throw new IOException("The disk is full."))));

        AssertNothingChanged(before);
    }

    [Fact]
    public async Task Cancelling_LeavesEverythingAsItWas()
    {
        await FillAsync();
        var before = Snapshot();
        Directory.CreateDirectory(_to.FilesDir);
        File.WriteAllText(In(_to, "own.txt"), "was there");
        using var cancel = new CancellationTokenSource();
        var move = NewMove();
        move.Copied = _ => cancel.Cancel();

        Assert.ThrowsAny<OperationCanceledException>(() => move.Run(_ => { }, cancel.Token));

        AssertNothingChanged(before, targetExisted: true);
        Assert.Equal(["own.txt"], Files(_to.FilesDir));
    }

    [Fact]
    public async Task OriginalThatCannotBeDeleted_StaysAndIsCounted()
    {
        await FillAsync();
        using (new FileStream(In(From, "b.pdf"), FileMode.Open, FileAccess.Read, FileShare.Read))
            Assert.Equal(1, Move());

        Assert.Equal(_to.FilesDir, _setting);
        Assert.Equal(Managed, Files(_to.FilesDir));
        Assert.Equal(["b.pdf", .. Unmanaged], Files(From.FilesDir));
        // It is still known as phone B's, should this folder be used again.
        Assert.Equal("phone-b", Assert.Single(new FileRegistry(From).All()).Origin);
    }

    [Fact]
    public async Task OriginalChangedOrAddedMeanwhile_IsNotDeleted()
    {
        await FillAsync();
        var move = new FolderMove(From, _to, _registry, () =>
        {
            File.WriteAllText(In(From, "pc.pdf"), "edited while the files were being copied");
            File.WriteAllText(In(From, "new.pdf"), "added while the files were being copied");
        });

        Assert.Equal(2, Move(move));

        Assert.Equal("edited while the files were being copied", File.ReadAllText(In(From, "pc.pdf")));
        Assert.True(File.Exists(In(From, "new.pdf")));
        Assert.Equal("mine", File.ReadAllText(In(_to, "pc.pdf")));
    }

    [Fact]
    public async Task LeftoversOfAnAttemptThatWasCutOff_AreRemoved()
    {
        await FillAsync();
        Directory.CreateDirectory(_to.ImagesDir);
        File.WriteAllText(In(_to, ".x.mpsync-tmp"), "half");
        File.WriteAllText(In(_to, @"Images\.y.mpsync-tmp"), "half");

        Move();

        Assert.Equal(Managed, Files(_to.FilesDir));
    }

    // The new folder was used before: there, item "k" had the file "doc.pdf".
    private async Task<FileRegistry> UsedBefore(string titleHere)
    {
        Directory.CreateDirectory(_to.FilesDir);
        var there = new FileStore(_to, new FileRegistry(_to), _ => true);
        await Send(there, "v1", "doc");
        there.PrepareToLeave();
        Directory.CreateDirectory(From.FilesDir);
        var registry = new FileRegistry(From);
        var here = new FileStore(From, registry, _ => true);
        var data = Encoding.UTF8.GetBytes("v2");
        await here.ReceiveAsync("phone-a", ItemKind.Pdf, "item-doc", titleHere, Sha(data), new MemoryStream(data), 2,
            CancellationToken.None);
        return registry;
    }

    [Fact]
    public async Task Move_OverTheNameOfARenamedPhoneFile_StillKnowsThatFile()
    {
        var registry = await UsedBefore("doc");
        File.Move(In(_to, "doc.pdf"), In(_to, "doc old.pdf"));

        new FolderMove(From, _to, registry, () => { }).Run(_ => { }, CancellationToken.None);

        Assert.Empty(new FileStore(_to, new FileRegistry(_to), _ => true).ListPcFiles());
        Assert.Equal("phone-a", new FileRegistry(_to).All().Single(e => e.RelativePath == "doc old.pdf").Origin);
    }

    [Fact]
    public async Task Move_LeavesAnItemWithOneFile()
    {
        var registry = await UsedBefore("doc renamed");

        new FolderMove(From, _to, registry, () => { }).Run(_ => { }, CancellationToken.None);

        var store = new FileStore(_to, new FileRegistry(_to), _ => true);
        store.ListPcFiles();
        for (var v = 3; v <= 6; v++)
        {
            var data = Encoding.UTF8.GetBytes("v" + v);
            await store.ReceiveAsync("phone-a", ItemKind.Pdf, "item-doc", "doc renamed", Sha(data), new MemoryStream(data),
                2, CancellationToken.None);
        }
        Assert.Equal(["doc renamed.pdf=v6", "doc.pdf=v1"], Files(_to.FilesDir).Where(f => f.EndsWith(".pdf"))
            .Select(f => f + "=" + File.ReadAllText(In(_to, f))));
        var old = new FileRegistry(_to).All().Single(e => e.RelativePath == "doc.pdf");
        Assert.Equal((null, "item-doc"), (old.OwnerItemKey, old.FormerItemKey));
    }
}
