using System.Security.Cryptography;
using System.Text;
using System.Text.Json.Nodes;

namespace MasterPdfSync.Core.Tests;

/// <summary>What the registry remembers of a folder that was left for another one.</summary>
public sealed class OtherFolderTests : IDisposable
{
    private readonly TempState _temp = new();
    private readonly SyncPaths _a;
    private readonly SyncPaths _b;

    public OtherFolderTests()
    {
        _a = _temp.Paths;
        _b = _a with { FilesDir = _a.FilesDir + "-b", CreateFilesDir = false };
        Directory.CreateDirectory(_a.FilesDir);
        Directory.CreateDirectory(_b.FilesDir);
    }

    public void Dispose() => _temp.Dispose();

    private static FileStore Open(SyncPaths paths) => new(paths, new FileRegistry(paths), _ => true);

    private static Task<ReceiveResult> Send(FileStore store, string content, string title, string device = "phone-a")
    {
        var data = Encoding.UTF8.GetBytes(content);
        return store.ReceiveAsync(device, ItemKind.Pdf, "item-" + title, title,
            Convert.ToHexStringLower(SHA256.HashData(data)), new MemoryStream(data), data.Length, CancellationToken.None);
    }

    private static string In(SyncPaths paths, string name) => Path.Combine(paths.FilesDir, name);

    private void CopyToB(string name, string? newName = null) => File.Copy(In(_a, name), In(_b, newName ?? name));

    private RegistryEntry EntryInB(string name) => new FileRegistry(_b).All().Single(e => e.RelativePath == name);

    [Fact]
    public async Task LeavingAFolderAndComingBack_ForgetsNothing()
    {
        var store = Open(_a);
        await Send(store, "one", "phone");
        File.WriteAllText(In(_a, "pc.pdf"), "mine");
        var id = Assert.Single(store.ListPcFiles()).FileId;
        store.PrepareToLeave();

        var other = Open(_b);
        Assert.Empty(other.ListPcFiles());
        Assert.Equal(ReceiveResult.Saved, await Send(other, "one, new", "phone"));
        Assert.Equal("one", File.ReadAllText(In(_a, "phone.pdf")));
        other.PrepareToLeave();

        var back = Open(_a);
        Assert.Equal(id, Assert.Single(back.ListPcFiles()).FileId);
        Assert.Equal(ReceiveResult.Saved, await Send(back, "one, newer", "phone"));
        Assert.Equal(["pc.pdf", "phone.pdf"], TempState.FilesIn(_a.FilesDir).Select(Path.GetFileName).Order());
    }

    [Fact]
    public async Task PhoneFilesCopiedToTheNewFolderByHand_StayPhoneFiles()
    {
        var store = Open(_a);
        await Send(store, "one", "a");
        await Send(store, "two", "b", "phone-b");
        await Send(store, "three", "c");
        store.PrepareToLeave();
        CopyToB("a.pdf");
        CopyToB("b.pdf", "renamed.pdf");
        CopyToB("c.pdf");
        CopyToB("c.pdf", "c again.pdf");

        Assert.Empty(Open(_b).ListPcFiles());

        Assert.Equal(("phone-a", "item-a"), (EntryInB("a.pdf").Origin, EntryInB("a.pdf").OwnerItemKey));
        Assert.Equal(("phone-b", null), (EntryInB("renamed.pdf").Origin, EntryInB("renamed.pdf").OwnerItemKey));
        Assert.Equal("phone-a", EntryInB("c again.pdf").Origin);
        Assert.Equal(4, new FileRegistry(_b).All().Select(e => e.FileId).Distinct().Count());
        // Those left behind are still known in their own folder.
        Assert.Empty(Open(_a).ListPcFiles());
        Assert.Equal(3, new FileRegistry(_a).All().Count);
    }

    [Fact]
    public async Task EditedPhoneFileCopiedByHand_StaysAPhoneFile()
    {
        var store = Open(_a);
        await Send(store, "one", "a");
        File.WriteAllText(In(_a, "a.pdf"), "one, edited on the pc");
        store.PrepareToLeave();
        CopyToB("a.pdf");

        var other = Open(_b);
        Assert.Empty(other.ListPcFiles());

        // Back in the old folder, and in the new one, the edit is still never overwritten.
        Assert.Equal(ReceiveResult.Saved, await Send(Open(_a), "two", "a"));
        Assert.Equal("one, edited on the pc", File.ReadAllText(In(_a, "a (نسخة الكمبيوتر).pdf")));
        Assert.Equal(ReceiveResult.Saved, await Send(other, "two", "a"));
        Assert.Equal("one, edited on the pc", File.ReadAllText(In(_b, "a (نسخة الكمبيوتر).pdf")));
    }

    [Fact]
    public void PcFilesCopiedByHand_KeepTheirIds()
    {
        var store = Open(_a);
        File.WriteAllText(In(_a, "a.pdf"), "one");
        File.WriteAllText(In(_a, "b.pdf"), "two");
        var ids = store.ListPcFiles().ToDictionary(e => e.Sha256, e => e.FileId);
        store.PrepareToLeave();
        CopyToB("a.pdf");
        CopyToB("b.pdf", "new name.pdf");
        CopyToB("b.pdf", "twice.pdf");
        File.WriteAllText(In(_b, "other.pdf"), "three");

        var listed = Open(_b).ListPcFiles();

        Assert.Equal(4, listed.Select(e => e.FileId).Distinct().Count());
        Assert.Equal(ids.Values.Order(), listed.Where(e => ids.ContainsValue(e.FileId)).Select(e => e.FileId).Order());
        Assert.All(listed.Where(e => ids.ContainsValue(e.FileId)), e => Assert.Equal(ids[e.Sha256], e.FileId));
    }

    [Fact]
    public async Task RegistryOf110_BelongsToTheFolderInUse()
    {
        await Send(Open(_a), "one", "a");
        var path = Path.Combine(_a.StateDir, "registry.json");
        var json = JsonNode.Parse(File.ReadAllText(path))!.AsArray();
        foreach (var entry in json) Assert.True(entry!.AsObject().Remove("Folder")); // 1.1.0 did not have it.
        File.WriteAllText(path, json.ToJsonString());

        var store = Open(_a);
        Assert.Empty(store.ListPcFiles());
        Assert.Equal("a.pdf", Assert.Single(new FileRegistry(_a).All()).RelativePath);
        store.PrepareToLeave();

        Assert.Empty(new FileRegistry(_b).All());
        CopyToB("a.pdf");
        Assert.Empty(Open(_b).ListPcFiles());
    }

    [Fact]
    public void LeavingAFolderThatIsAway_KeepsWhatIsKnown()
    {
        File.WriteAllText(In(_a, "a.pdf"), "one");
        var store = Open(_a);
        var id = Assert.Single(store.ListPcFiles()).FileId;
        Directory.Move(_a.FilesDir, _a.FilesDir + "-away");

        store.PrepareToLeave();
        Assert.Empty(Open(_b).ListPcFiles());
        Directory.Move(_a.FilesDir + "-away", _a.FilesDir);

        Assert.Equal(id, Assert.Single(Open(_a).ListPcFiles()).FileId);
    }

    [Theory]
    [InlineData(FileAccess.ReadWrite, FileShare.Read)]
    [InlineData(FileAccess.Read, FileShare.None)]
    public async Task LeavingAFolder_WithAnEditedPhoneFileThatCannotBeRead_IsRefused(FileAccess access, FileShare share)
    {
        var store = Open(_a);
        await Send(store, "one", "doc");
        File.WriteAllText(In(_a, "doc.pdf"), "one, annotated");
        using (new FileStream(In(_a, "doc.pdf"), FileMode.Open, access, share))
            Assert.Contains("doc.pdf", Assert.ThrowsAny<IOException>(() => store.PrepareToLeave()).Message);

        store.PrepareToLeave();
        CopyToB("doc.pdf");
        Assert.Empty(Open(_b).ListPcFiles());
    }
}
