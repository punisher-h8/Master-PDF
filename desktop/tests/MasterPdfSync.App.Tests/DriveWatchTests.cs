using System.Runtime.InteropServices;

namespace MasterPdfSync.App.Tests;

/// <summary>
/// Windows is asked to report on a real folder. The reports themselves are made up, as no drive can be removed here.
/// </summary>
public sealed class DriveWatchTests : IDisposable
{
    private const int QueryRemove = 0x8001, QueryRemoveFailed = 0x8002, RemoveComplete = 0x8004;

    private readonly string _folder = Directory.CreateTempSubdirectory("mps-drive-test-").FullName;
    private readonly List<string> _calls = [];

    public void Dispose() => Directory.Delete(_folder);

    private void With(Action<DriveWatch> test) => WindowTests.In(arabic: false, 100, () =>
    {
        using var watch = new DriveWatch(() => _calls.Add("release"), () => _calls.Add("take back"), () => _calls.Add("removed"));
        test(watch);
    });

    [StructLayout(LayoutKind.Sequential)]
    private struct Report
    {
        public int Size, Type, Reserved;
        public nint Handle, Registration;
        public Guid Event;
        public int NameOffset;
        public byte Data;
    }

    [DllImport("user32.dll")]
    private static extern nint SendMessageW(nint window, int message, nint what, ref Report report);

    private static nint Send(DriveWatch watch, int what, nint? registration = null)
    {
        var report = new Report { Size = Marshal.SizeOf<Report>(), Type = 6, Registration = registration ?? watch.Registration };
        return SendMessageW(watch.Handle, 0x0219, what, ref report);
    }

    [Fact]
    public void Removal_LetsGoOfTheFolder() => With(watch =>
    {
        watch.Watch(_folder);
        Assert.True(watch.IsHolding);
        Assert.NotEqual(0, watch.Registration);

        Assert.NotEqual(0, Send(watch, QueryRemove)); // Agreed.

        Assert.False(watch.IsHolding);
        Assert.Equal(["release"], _calls);
        Send(watch, RemoveComplete);
        Assert.Equal(["release", "removed"], _calls); // The drive may be back at once.
        Assert.Equal(0, watch.Registration);
    });

    [Fact]
    public void RemovalThatIsCancelled_TakesTheFolderBack() => With(watch =>
    {
        watch.Watch(_folder);
        Send(watch, QueryRemove);

        Send(watch, QueryRemoveFailed);

        Assert.Equal(["release", "take back"], _calls);
        Assert.True(watch.IsHolding);
        Send(watch, QueryRemove);
        Assert.Equal(3, _calls.Count);
    });

    [Fact]
    public void OtherDrivesAndNoFolder_AreNoneOfItsBusiness() => With(watch =>
    {
        watch.Watch(_folder);
        Send(watch, QueryRemove, registration: 12345);
        Assert.True(watch.IsHolding);

        watch.Watch(null);
        Assert.False(watch.IsHolding);
        watch.Watch(Path.Combine(_folder, "not there"));
        Assert.False(watch.IsHolding);
        Assert.Empty(_calls);
    });

    [Fact]
    public void WatchingTheSameFolderAgain_WhileItIsReleased_DoesNotHoldIt() => With(watch =>
    {
        watch.Watch(_folder);
        Send(watch, QueryRemove);

        watch.Watch(_folder); // The window was only refreshed.

        Assert.False(watch.IsHolding);
    });
}
