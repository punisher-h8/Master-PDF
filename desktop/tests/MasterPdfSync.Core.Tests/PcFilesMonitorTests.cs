using System.Diagnostics;
using System.Security.Cryptography;
using System.Text;
using Microsoft.Extensions.Time.Testing;

namespace MasterPdfSync.Core.Tests;

/// <summary>The real file watcher on a real folder. Only the waiting is simulated.</summary>
public sealed class PcFilesMonitorTests : IDisposable
{
    private readonly TempState _temp = new();
    private readonly FakeTimeProvider _clock = new();
    private readonly FileStore _store;
    private readonly PcFilesMonitor _monitor;
    private readonly ChangeFeed _feed;
    private readonly long _first;

    public PcFilesMonitorTests()
    {
        Directory.CreateDirectory(_temp.Paths.FilesDir);
        _store = new FileStore(_temp.Paths, new FileRegistry(_temp.Paths), _ => true);
        _feed = new ChangeFeed(_clock);
        _first = _feed.Version;
        _store.PcFilesChanged += _feed.Bump;
        _monitor = new PcFilesMonitor(_store, _temp.Paths.FilesDir, _clock, new FakeVolumes());
    }

    public void Dispose()
    {
        _monitor.Dispose();
        _temp.Dispose();
    }

    private long Changes => _feed.Version - _first;

    private string InFiles(string name) => Path.Combine(_temp.Paths.FilesDir, name);

    private static void WaitUntil(Func<bool> condition, string what)
    {
        var watch = Stopwatch.StartNew();
        while (!condition())
        {
            Assert.True(watch.Elapsed < TimeSpan.FromSeconds(10), $"Never happened: {what}");
            Thread.Sleep(10);
        }
    }

    private void Start()
    {
        _monitor.Start();
        WaitUntil(() => _monitor.Scans == 1, "the first scan");
    }

    // Lets the watcher report, then the quiet second pass.
    private void Settle(string name)
    {
        WaitUntil(() => _monitor.HasSeen(name), $"the event for {name}");
        Thread.Sleep(100); // Any further events of the same write.
        var scans = _monitor.Scans;
        _clock.Advance(TimeSpan.FromSeconds(1));
        WaitUntil(() => _monitor.Scans > scans, "a scan");
        WaitUntil(() => !_monitor.IsScanning, "the end of the scan");
    }

    private async Task Send(string content, string title)
    {
        var data = Encoding.UTF8.GetBytes(content);
        await _store.ReceiveAsync("phone-a", ItemKind.Pdf, "item", title,
            Convert.ToHexStringLower(SHA256.HashData(data)), new MemoryStream(data), data.Length, CancellationToken.None);
    }

    [Fact]
    public void NewRenamedAndDeletedPcFiles_AreAnnouncedAfterAQuietSecond()
    {
        Start();
        Assert.Equal(0, Changes);

        File.WriteAllText(InFiles("a.pdf"), "one");
        WaitUntil(() => _monitor.HasSeen("a.pdf"), "the event");
        Assert.Equal(0, Changes);
        Settle("a.pdf");
        Assert.Equal(1, Changes);

        File.Move(InFiles("a.pdf"), InFiles("b.pdf"));
        Settle("b.pdf");
        Assert.Equal(2, Changes);

        File.Delete(InFiles("b.pdf"));
        Settle("b.pdf");
        Assert.Equal(3, Changes);
    }

    [Fact]
    public async Task FilesFromPhones_AreNotAnnounced()
    {
        Start();

        await Send("one", "a");
        Settle("a.pdf");

        Assert.Equal(0, Changes);
    }

    [Fact]
    public void FileOpenForWriting_IsAnnouncedOnceItIsClosed()
    {
        Start();
        using (var writer = new FileStream(InFiles("a.pdf"), FileMode.Create, FileAccess.Write, FileShare.Read))
        {
            writer.Write("half"u8);
            writer.Flush();
            Settle("a.pdf");
            Assert.Equal(0, Changes);
        }

        // Without counting on another event.
        WaitUntil(() =>
        {
            _clock.Advance(TimeSpan.FromSeconds(2));
            Thread.Sleep(20);
            return Changes == 1;
        }, "the announcement");
    }

    [Fact]
    public void FileThatKeepsChanging_IsLeftOut_ButHoldsUpNothing()
    {
        Start();
        File.WriteAllText(InFiles("growing.pdf"), "1");
        File.WriteAllText(InFiles("done.pdf"), "done");
        WaitUntil(() => _monitor.HasSeen("growing.pdf") && _monitor.HasSeen("done.pdf"), "the events");
        Thread.Sleep(100);
        _clock.Advance(TimeSpan.FromSeconds(0.5));
        _monitor.Touched("growing.pdf");

        _clock.Advance(TimeSpan.FromSeconds(0.5));
        WaitUntil(() => Changes == 1, "the finished file");
        Assert.Equal("done.pdf", Assert.Single(_store.Scan(new HashSet<string> { "growing.pdf" }).Listed).RelativePath);

        _clock.Advance(TimeSpan.FromSeconds(1));
        WaitUntil(() => _store.ListPcFiles().Count == 2, "the other file");
        Assert.Equal(2, Changes);
    }

    [Fact]
    public void AfterAWatcherError_TheFolderIsScannedEvery30Seconds()
    {
        _monitor.WatchWith(() => throw new IOException("This folder cannot be watched."));
        Start();
        File.WriteAllText(InFiles("a.pdf"), "one");

        _clock.Advance(TimeSpan.FromSeconds(29));
        Thread.Sleep(100);
        Assert.Equal(0, Changes);
        _clock.Advance(TimeSpan.FromSeconds(1));
        WaitUntil(() => Changes == 1, "the change");

        File.WriteAllText(InFiles("b.pdf"), "two");
        WaitUntil(() => !_monitor.IsScanning, "the end of the scan");
        _clock.Advance(TimeSpan.FromSeconds(30));
        WaitUntil(() => Changes == 2, "the second change");
    }

    [Fact]
    public void AfterAnOverflow_NothingIsMissed()
    {
        Start();
        _monitor.WatcherFailed(new InternalBufferOverflowException());
        File.WriteAllText(InFiles("a.pdf"), "one");

        _clock.Advance(TimeSpan.FromSeconds(30));

        WaitUntil(() => Changes == 1, "the change");
    }

    [Fact]
    public void FolderThatDisappears_IsReported()
    {
        var lost = 0;
        File.WriteAllText(InFiles("a.pdf"), "one"); // With nothing registered, the folder would just be made.
        _store.ListPcFiles();
        _monitor.FolderLost += () => lost++;
        Start();
        Directory.Move(_temp.Paths.FilesDir, _temp.Paths.FilesDir + "-away");

        _monitor.Touched("a.pdf");
        _clock.Advance(TimeSpan.FromSeconds(1));

        WaitUntil(() => lost > 0, "the report");
        Assert.Equal(1, Changes); // Only the first listing.
        Assert.False(Directory.Exists(_temp.Paths.FilesDir));
    }

    [Fact]
    public void Dispose_EndsTheWatching_AndItCanStartAgain()
    {
        Start();
        _monitor.Stop();
        File.WriteAllText(InFiles("a.pdf"), "one");
        Thread.Sleep(100);
        _clock.Advance(TimeSpan.FromMinutes(1));
        Thread.Sleep(100);
        Assert.Equal(0, Changes);

        _monitor.Start();

        WaitUntil(() => Changes == 1, "the change made meanwhile");
    }
}
