using System.Text;

namespace MasterPdfSync.Core.Tests;

public sealed class StateRecoveryTests : IDisposable
{
    private readonly TempState _state = new();
    private SyncPaths Paths => _state.Paths;

    public void Dispose() => _state.Dispose();

    private string StateFile(string name) => Path.Combine(Paths.StateDir, name);

    private void WriteRaw(string name, string content)
    {
        Directory.CreateDirectory(Paths.StateDir);
        File.WriteAllText(StateFile(name), content);
    }

    [Fact]
    public void NothingSavedYet_SetsNothingAside()
    {
        Assert.Empty(StateRecovery.Run(Paths));
        Assert.False(Directory.Exists(Paths.StateDir));
    }

    [Fact]
    public void HealthyState_IsLeftAlone()
    {
        using var certificates = new CertificateStore(Paths);
        var fingerprint = certificates.FingerprintHex;
        new DeviceStore(Paths).Add("Phone");
        new FileRegistry(Paths).Put(new RegistryEntry("id", "a.pdf", "pc", null, "00", 1, DateTime.UtcNow));

        Assert.Empty(StateRecovery.Run(Paths));

        using var again = new CertificateStore(Paths);
        Assert.Equal(fingerprint, again.FingerprintHex);
        Assert.Single(new DeviceStore(Paths).All());
        Assert.Single(new FileRegistry(Paths).All());
    }

    [Theory]
    [InlineData("cert.bin")]
    [InlineData("devices.json")]
    public void UnreadableProtectedFile_IsSetAside(string name)
    {
        WriteRaw(name, "garbage");

        Assert.Equal([name], StateRecovery.Run(Paths));

        Assert.False(File.Exists(StateFile(name)));
        Assert.Equal("garbage", File.ReadAllText(StateFile(name + ".corrupt")));
        using var certificates = new CertificateStore(Paths);
        certificates.LoadOrCreate();
        Assert.Empty(new DeviceStore(Paths).All());
    }

    [Fact]
    public void CertificateThatDecryptsButIsNotACertificate_IsSetAside()
    {
        ProtectedFile.Write(StateFile("cert.bin"), [1, 2, 3]);

        Assert.Equal(["cert.bin"], StateRecovery.Run(Paths));
    }

    [Theory]
    [InlineData("not json")]
    [InlineData("null")]
    [InlineData("[null]")]
    [InlineData("[{}]")]
    [InlineData("""[{"DeviceId":"a","Name":"b","TokenSha256":"zz"}]""")]
    public void DevicesWithUnusableContent_AreSetAside(string json)
    {
        ProtectedFile.Write(StateFile("devices.json"), Encoding.UTF8.GetBytes(json));

        Assert.Equal(["devices.json"], StateRecovery.Run(Paths));
        Assert.Empty(new DeviceStore(Paths).All());
    }

    [Theory]
    [InlineData("{half")]
    [InlineData("null")]
    [InlineData("[{}]")]
    public void CorruptRegistry_MarksExistingPdfsAsNotFromThePc(string content)
    {
        Directory.CreateDirectory(Paths.ImagesDir);
        File.WriteAllText(Path.Combine(Paths.FilesDir, "from phone.pdf"), "a");
        File.WriteAllText(Path.Combine(Paths.FilesDir, "other.PDF"), "b");
        File.WriteAllText(Path.Combine(Paths.ImagesDir, "scan.jpg"), "c");
        File.WriteAllText(Path.Combine(Paths.FilesDir, "notes.txt"), "d");
        WriteRaw("registry.json", content);

        Assert.Equal(["registry.json"], StateRecovery.Run(Paths));

        Assert.Equal(content, File.ReadAllText(StateFile("registry.json.corrupt")));
        var registry = new FileRegistry(Paths);
        Assert.Equal(["from phone.pdf", "other.PDF"], registry.All().Select(e => e.RelativePath).Order());
        Assert.All(registry.All(), e => Assert.Equal("unknown", e.Origin));

        var files = new FileStore(Paths, registry, _ => true);
        Assert.Empty(files.ListPcFiles());
        File.WriteAllText(Path.Combine(Paths.FilesDir, "new.pdf"), "e");
        Assert.Equal("new.pdf", Assert.Single(files.ListPcFiles()).RelativePath);
        // Renaming one does not make it a PC file either.
        File.Move(Path.Combine(Paths.FilesDir, "from phone.pdf"), Path.Combine(Paths.FilesDir, "renamed.pdf"));
        Assert.Equal("new.pdf", Assert.Single(files.ListPcFiles()).RelativePath);
        Assert.Equal("unknown", registry.All().Single(e => e.RelativePath == "renamed.pdf").Origin);
    }

    [Fact]
    public void CorruptRegistry_WithoutAFilesFolder_StartsEmpty()
    {
        WriteRaw("registry.json", "{half");

        Assert.Equal(["registry.json"], StateRecovery.Run(Paths));
        Assert.Empty(new FileRegistry(Paths).All());
    }

    [Fact]
    public void EarlierCorruptCopy_IsKept()
    {
        WriteRaw("devices.json.corrupt", "first");
        WriteRaw("devices.json", "second");

        StateRecovery.Run(Paths);
        WriteRaw("devices.json", "third");
        StateRecovery.Run(Paths);

        var copies = Directory.GetFiles(Paths.StateDir, "devices.json.corrupt*").Select(File.ReadAllText).Order();
        Assert.Equal(["first", "second", "third"], copies);
    }

    [Fact]
    public void FileThatCannotBeOpened_IsNotTreatedAsCorrupt()
    {
        WriteRaw("registry.json", "[]");
        using (new FileStream(StateFile("registry.json"), FileMode.Open, FileAccess.Read, FileShare.None))
            Assert.Throws<IOException>(() => StateRecovery.Run(Paths));

        Assert.True(File.Exists(StateFile("registry.json")));
        Assert.False(File.Exists(StateFile("registry.json.corrupt")));
    }
}
