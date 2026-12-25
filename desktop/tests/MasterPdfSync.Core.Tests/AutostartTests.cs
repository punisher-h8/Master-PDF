using Microsoft.Win32;

namespace MasterPdfSync.Core.Tests;

/// <summary>On a registry key of its own, never the one Windows starts programs from.</summary>
public sealed class AutostartTests : IDisposable
{
    private readonly string _key = $@"Software\MasterPdfSync-Test-{Guid.NewGuid():N}";

    public void Dispose()
    {
        if (OperatingSystem.IsWindows()) Registry.CurrentUser.DeleteSubKeyTree(_key, throwOnMissingSubKey: false);
    }

    private string? Value()
    {
        if (!OperatingSystem.IsWindows()) return null;
        using var key = Registry.CurrentUser.OpenSubKey(_key);
        return key?.GetValue("MasterPdfSync") as string;
    }

    private Autostart At(string program) => new(program, _key);

    [Fact]
    public void SetAndUnset()
    {
        var autostart = At(@"C:\Programs\Master-PDF-Sync.exe");
        Assert.False(autostart.IsEnabled);

        autostart.Set(true);
        Assert.True(autostart.IsEnabled);
        Assert.Equal(@"""C:\Programs\Master-PDF-Sync.exe""", Value());

        autostart.Set(false);
        Assert.False(autostart.IsEnabled);
    }

    [Fact]
    public void AtStart_AnEntryThatIsOn_FollowsTheProgramFile()
    {
        At(@"C:\Old\Master-PDF-Sync.exe").Set(true);

        At(@"D:\New\Master-PDF-Sync-1.2.0.exe").Refresh(firstRun: false);

        Assert.Equal(@"""D:\New\Master-PDF-Sync-1.2.0.exe""", Value());
    }

    [Fact]
    public void AtStart_AnEntryThatIsOff_StaysOff()
    {
        At(@"C:\New\Master-PDF-Sync.exe").Refresh(firstRun: false);

        Assert.Null(Value());
    }

    [Fact]
    public void OnTheFirstRun_ItIsSwitchedOn()
    {
        At(@"C:\New\Master-PDF-Sync.exe").Refresh(firstRun: true);

        Assert.NotNull(Value());
    }
}
