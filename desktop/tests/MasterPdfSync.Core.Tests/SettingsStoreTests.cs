namespace MasterPdfSync.Core.Tests;

public sealed class SettingsStoreTests : IDisposable
{
    private readonly TempState _temp = new();

    public void Dispose() => _temp.Dispose();

    private string File_ => Path.Combine(_temp.Paths.StateDir, "settings.json");

    private void Write(string content)
    {
        Directory.CreateDirectory(_temp.Paths.StateDir);
        File.WriteAllText(File_, content);
    }

    [Fact]
    public void WithoutAFile_TheDefaultFolderIsUsed_AndNothingIsWritten()
    {
        var settings = new SettingsStore(_temp.Paths);

        Assert.Equal(_temp.Paths with { IsDefault = true }, settings.Paths(filesDirFixed: false));
        Assert.False(settings.WasDamaged);
        Assert.False(File.Exists(File_));
    }

    [Fact]
    public void ChosenFolder_IsUsedAfterARestart_AndNeverCreated()
    {
        new SettingsStore(_temp.Paths).Update(s => s with { FilesDir = @"D:\My PDFs" });

        var paths = new SettingsStore(_temp.Paths).Paths(filesDirFixed: false);

        Assert.Equal(@"D:\My PDFs", paths.FilesDir);
        Assert.False(paths.CreateFilesDir);
    }

    [Fact]
    public void FolderGivenAtTheStart_Wins()
    {
        new SettingsStore(_temp.Paths).Update(s => s with { FilesDir = @"D:\My PDFs" });

        Assert.Equal(_temp.Paths, new SettingsStore(_temp.Paths).Paths(filesDirFixed: true));
    }

    [Fact]
    public void OtherValues_AreKept()
    {
        var settings = new SettingsStore(_temp.Paths);
        settings.Update(s => s with { LastPhoneAddress = "192.168.1.5:53317" });
        settings.Update(s => s with { WindowWidth = 700, WindowHeight = 800 });

        var again = new SettingsStore(_temp.Paths).Current;

        Assert.Equal(("192.168.1.5:53317", 700, 800), (again.LastPhoneAddress, again.WindowWidth, again.WindowHeight));
    }

    [Theory]
    [InlineData("{half")]
    [InlineData("null")]
    [InlineData("[]")]
    [InlineData("""{"FilesDir":"relative\\folder"}""")]
    [InlineData("""{"FilesDir":""}""")]
    public void DamagedFile_IsSetAside_AndNoFolderIsMade(string content)
    {
        Write(content);

        var settings = new SettingsStore(_temp.Paths);

        Assert.True(settings.WasDamaged);
        Assert.Equal(content, File.ReadAllText(File_ + ".corrupt"));
        Assert.Null(settings.Current.FilesDir);
        // The chosen folder is unknown now, so the default one is not made as if this were a first start.
        Assert.False(settings.Paths(filesDirFixed: false).CreateFilesDir);
    }

    [Fact]
    public void FailedSave_ChangesNothing()
    {
        var settings = new SettingsStore(_temp.Paths);
        settings.Update(s => s with { FilesDir = @"D:\One" });
        using (new FileStream(File_, FileMode.Open, FileAccess.Read, FileShare.Read))
            Assert.ThrowsAny<Exception>(() => settings.Update(s => s with { FilesDir = @"D:\Two" }));

        Assert.Equal(@"D:\One", settings.Current.FilesDir);
        Assert.Equal(@"D:\One", new SettingsStore(_temp.Paths).Current.FilesDir);
    }
}
