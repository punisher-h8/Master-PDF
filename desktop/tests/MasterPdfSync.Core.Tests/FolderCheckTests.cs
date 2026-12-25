namespace MasterPdfSync.Core.Tests;

public sealed class FolderCheckTests : IDisposable
{
    private readonly TempState _temp = new();
    private readonly string _root;
    private readonly FakeVolumes _volumes = new();

    public FolderCheckTests()
    {
        _root = Path.GetDirectoryName(_temp.Paths.StateDir)!;
        Directory.CreateDirectory(_temp.Paths.ImagesDir);
        Directory.CreateDirectory(_temp.Paths.StateDir);
        File.WriteAllText(Path.Combine(_temp.Paths.FilesDir, "a.pdf"), "12345");
        File.WriteAllText(Path.Combine(_temp.Paths.FilesDir, "notes.txt"), "stays");
        File.WriteAllText(Path.Combine(_temp.Paths.ImagesDir, "scan.jpg"), "123");
    }

    public void Dispose() => _temp.Dispose();

    private string Folder(params string[] parts)
    {
        var path = Path.Combine([_root, .. parts]);
        Directory.CreateDirectory(path);
        return path;
    }

    private FolderCheck Check(string target, bool move = true) =>
        new FolderRules(_volumes).Check(_temp.Paths, target, move);

    [Fact]
    public void EmptyFolder_IsFine_AndNothingIsLeftInIt()
    {
        var target = Folder("new");

        var check = Check(target);

        Assert.Equal((null, FolderWarning.None, 2, 8L), (check.Problem, check.Warnings, check.FileCount, check.Bytes));
        Assert.Empty(Directory.GetFileSystemEntries(target));
    }

    [Fact]
    public void FolderThatDoesNotExist_IsFine_AndNotMadeYet()
    {
        var target = Path.Combine(_root, "new", "deeper");

        Assert.Null(Check(target).Problem);

        Assert.False(Directory.Exists(Path.Combine(_root, "new")));
    }

    [Fact]
    public void SameFolder_IsRefused()
    {
        Assert.Equal(FolderProblem.Same, Check(_temp.Paths.FilesDir).Problem);
        Assert.Equal(FolderProblem.Same, Check(_temp.Paths.FilesDir.ToUpperInvariant() + @"\").Problem);
        Assert.Equal(FolderProblem.Same, Check(_temp.Paths.FilesDir, move: false).Problem);
    }

    [Theory]
    [InlineData(true)]
    [InlineData(false)]
    public void FolderInsideTheOldOneOrTheStateFolder_IsRefused(bool move)
    {
        Assert.Equal(FolderProblem.InsideCurrent, Check(Folder("files", "sub"), move).Problem);
        Assert.Equal(FolderProblem.InsideCurrent, Check(_temp.Paths.ImagesDir, move).Problem);
        Assert.Equal(FolderProblem.InsideCurrent, Check(Path.Combine(_temp.Paths.FilesDir, "not", "there"), move).Problem);
        Assert.Equal(FolderProblem.InsideState, Check(_temp.Paths.StateDir, move).Problem);
        Assert.Equal(FolderProblem.InsideState, Check(Folder("state", "sub"), move).Problem);
    }

    [Fact]
    public void FolderWithASimilarName_IsNotInside() => Assert.Null(Check(Folder("files 2")).Problem);

    [Fact]
    public void LinkIntoTheOldFolder_IsRefused()
    {
        var link = Path.Combine(_root, "link");
        using (var mklink = System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo("cmd.exe",
            ["/c", "mklink", "/J", link, _temp.Paths.FilesDir]) { RedirectStandardOutput = true })!)
            mklink.WaitForExit();
        Assert.True(Directory.Exists(link));

        try
        {
            Assert.Equal(FolderProblem.Same, Check(link).Problem);
            Assert.Equal(FolderProblem.InsideCurrent, Check(Path.Combine(link, "Images")).Problem);
            Assert.Equal(FolderProblem.InsideCurrent, Check(Path.Combine(link, "not there")).Problem);
        }
        finally
        {
            Directory.Delete(link);
        }
    }

    [Fact]
    public void FolderThatCannotBeWritten_IsRefused()
    {
        // A file is in the way; a folder without rights fails in the same place.
        File.WriteAllText(Path.Combine(_root, "file"), "");

        Assert.Equal(FolderProblem.NotWritable, Check(Path.Combine(_root, "file")).Problem);
        Assert.Equal(FolderProblem.NotWritable, Check(Path.Combine(_root, "file", "sub")).Problem);
        Assert.Equal(FolderProblem.NotWritable, Check(@"relative\folder").Problem);
    }

    [Fact]
    public void TooLittleSpace_IsRefused_OnlyWhenMoving()
    {
        _volumes.Free = 7;

        Assert.Equal(FolderProblem.NoSpace, Check(Folder("new")).Problem);
        Assert.Null(Check(Folder("new"), move: false).Problem);

        _volumes.Free = null; // Windows does not say: the copying will tell.
        Assert.Null(Check(Folder("new")).Problem);
    }

    [Fact]
    public void ClashingNames_AreRefusedByName_OnlyWhenMoving()
    {
        File.WriteAllText(Path.Combine(Folder("new"), "A.PDF"), "");
        File.WriteAllText(Path.Combine(Folder("new", "Images"), "scan.jpg"), "");
        File.WriteAllText(Path.Combine(Folder("new"), "notes.txt"), ""); // Not moved, so no clash.

        var check = Check(Folder("new"));

        Assert.Equal(FolderProblem.NameClash, check.Problem);
        Assert.Equal(["a.pdf", @"Images\scan.jpg"], check.Clashes);
        Assert.Null(Check(Folder("new"), move: false).Problem);
        Assert.Equal(1, Check(Folder("new"), move: false).PdfsAlreadyThere);
    }

    [Theory]
    [InlineData("OneDrive")]
    [InlineData("OneDrive - Company")]
    [InlineData("Dropbox")]
    [InlineData("Dropbox (Personal)")]
    [InlineData("Google Drive")]
    [InlineData("GoogleDrive")]
    [InlineData("My Drive")]
    public void CloudFolder_IsWarnedAbout(string name)
    {
        var check = Check(Folder(name, "PDFs"));

        Assert.Equal((null, FolderWarning.Cloud), (check.Problem, check.Warnings));
    }

    [Fact]
    public void CloudFolderWithAnotherName_IsWarnedAbout()
    {
        _volumes.CloudRoots = [Folder("my files")];
        Assert.Equal(FolderWarning.Cloud, Check(Folder("my files", "PDFs")).Warnings);
        Assert.Equal(FolderWarning.Cloud, Check(Folder("my files")).Warnings);
        _volumes.CloudRoots = [];
        _volumes.Label = "Google Drive";
        Assert.Equal(FolderWarning.Cloud, Check(Folder("new")).Warnings);
    }

    [Fact]
    public void RemovableAndNetworkDrives_AreWarnedAbout()
    {
        _volumes.Removable = true;
        Assert.Equal((null, FolderWarning.Removable), (Check(Folder("new")).Problem, Check(Folder("new")).Warnings));
        _volumes.Removable = false;
        _volumes.Network = true;
        Assert.Equal((null, FolderWarning.Network), (Check(Folder("new")).Problem, Check(Folder("new")).Warnings));
    }

    [Fact]
    public void MissingOldFolder_CanBeLeftButNotMoved()
    {
        Directory.Move(_temp.Paths.FilesDir, _temp.Paths.FilesDir + "-away");

        Assert.Equal(FolderProblem.CurrentMissing, Check(Folder("new")).Problem);
        Assert.Null(Check(Folder("new"), move: false).Problem);
    }

    [Fact]
    public void PdfsKnownFromBefore_AreNotCountedAsNew()
    {
        var target = Folder("used before");
        File.WriteAllText(Path.Combine(target, "known.pdf"), "");
        File.WriteAllText(Path.Combine(target, "new.pdf"), "");

        var check = new FolderRules(_volumes).Check(_temp.Paths, target, move: false, known: ["Known.pdf"]);

        Assert.Equal(1, check.PdfsAlreadyThere);
    }

    [Theory]
    [InlineData(@"E:\a.pdf", @"E:\", true)] // The whole drive as the folder.
    [InlineData(@"E:\Images\a.jpg", @"E:\", true)]
    [InlineData(@"E:\x\a.pdf", @"E:\x", true)]
    [InlineData(@"E:\x\a.pdf", @"E:\x\", true)]
    [InlineData(@"E:\x2\a.pdf", @"E:\x", false)]
    [InlineData(@"E:\x", @"E:\x", false)]
    [InlineData(@"D:\a.pdf", @"E:\", false)]
    public void IsInside(string path, string folder, bool expected) =>
        Assert.Equal(expected, WindowsVolumes.IsInside(path, folder));

    [Fact]
    public void RealVolumes_AnswerForThisComputer()
    {
        var volumes = new WindowsVolumeInfo();

        Assert.True(volumes.FreeBytes(_root) > 0);
        Assert.False(volumes.IsNetwork(Path.GetPathRoot(Environment.SystemDirectory)!));
        Assert.True(volumes.IsNetwork(@"\\server\share\folder"));
        Assert.Null(volumes.FreeBytes(Path.Combine(_root, "not there")));
    }
}

internal sealed class FakeVolumes : IVolumeInfo
{
    public long? Free { get; set; } = 1_000_000_000;
    public bool Removable { get; set; }
    public bool Network { get; set; }
    public string Label { get; set; } = "";
    public IReadOnlyList<string> CloudRoots { get; set; } = [];

    public long? FreeBytes(string folder) => Free;
    public bool IsRemovable(string folder) => Removable;
    public bool IsNetwork(string folder) => Network;
    public string LabelOf(string folder) => Label;
}
