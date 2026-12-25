using System.Diagnostics;
using System.Net;
using System.Reflection;
using System.Windows.Forms;
using MasterPdfSync.Core;

namespace MasterPdfSync.App.Tests;

/// <summary>The window together with the real host, on folders of its own.</summary>
public sealed class PresenterTests : IDisposable
{
    private readonly string _root = Directory.CreateTempSubdirectory("mps-app-test-").FullName;

    public void Dispose() => Directory.Delete(_root, recursive: true);

    private SyncPaths Paths => new(Path.Combine(_root, "state"), Path.Combine(_root, "files"));

    private sealed class NoAdvertiser : IAdvertiser
    {
        public bool Start(int port, string fingerprintHex) => true;
        public void Stop()
        {
        }
    }

    private void WithWindow(Action<SyncHost, WindowPresenter> test) => WindowTests.In(arabic: false, 100, () =>
    {
        var host = new SyncHost(new HostOptions(Paths) { Address = IPAddress.Loopback, Advertiser = new NoAdvertiser() });
        host.Devices.Add("Pixel");
        using var window = new WindowPresenter(host, autostart: null, canChangeFolder: true);
        try
        {
            host.StartAsync().Wait();
            test(host, window);
        }
        finally
        {
            host.ShutDownAsync().Wait();
        }
    });

    private static void PumpUntil(Func<bool> condition, string what)
    {
        var watch = Stopwatch.StartNew();
        while (!condition())
        {
            Assert.True(watch.Elapsed < TimeSpan.FromSeconds(10), $"Never happened: {what}");
            Application.DoEvents();
            Thread.Sleep(10);
        }
    }

    // As Windows tells the window about files that are dragged over it and dropped.
    private static DragDropEffects Drop(MainForm form, DragDropEffects allowed, params string[] files)
    {
        var data = new DataObject();
        data.SetData(DataFormats.FileDrop, files);
        var e = new DragEventArgs(data, 0, 0, 0, allowed, DragDropEffects.None);
        void Tell(string method) => typeof(MainForm)
            .GetMethod(method, BindingFlags.Instance | BindingFlags.NonPublic)!.Invoke(form, [e]);
        Tell("OnDragEnter");
        if (e.Effect != DragDropEffects.None) Tell("OnDragDrop");
        return e.Effect;
    }

    [Fact]
    public void DroppedFiles_AreCopiedAndTheResultIsShown() => WithWindow((_, window) =>
    {
        var pdf = Path.Combine(_root, "a.pdf");
        var other = Path.Combine(_root, "b.txt");
        File.WriteAllText(pdf, "1");
        File.WriteAllText(other, "2");
        PumpUntil(() => WindowTests.Find<DropStrip>(window.Form).Controls.OfType<Button>().Single().Enabled, "ready");

        var effect = Drop(window.Form, DragDropEffects.Copy | DragDropEffects.Move, pdf, other);

        Assert.Equal(DragDropEffects.Copy, effect);
        PumpUntil(() => WindowTests.All(window.Form).Any(c => c.Text.StartsWith("1 file copied. Not copied: b.txt")), "the result");
        Assert.True(File.Exists(Path.Combine(Paths.FilesDir, "a.pdf")));
        Assert.True(File.Exists(pdf) && File.Exists(other));
        Assert.False(File.Exists(Path.Combine(Paths.FilesDir, "b.txt")));
    });

    [Fact]
    public void FilesThatMayOnlyBeMoved_AreNotAccepted() => WithWindow((_, window) =>
    {
        PumpUntil(() => WindowTests.Find<DropStrip>(window.Form).Controls.OfType<Button>().Single().Enabled, "ready");

        Assert.Equal(DragDropEffects.None, Drop(window.Form, DragDropEffects.Move, Path.Combine(_root, "a.pdf")));
    });

    [Fact]
    public void MissingFolder_IsShown_AndSyncGoesOnWhenItIsBack() => WithWindow((host, window) =>
    {
        bool Shows(string text) => WindowTests.All(window.Form).Any(c => c.Text.Contains(text));
        host.ImportAsync([Write("a.pdf")], _ => { }).Wait();
        PumpUntil(() => new FileRegistry(Paths).All().Count == 1, "the registration");
        Directory.Move(Paths.FilesDir, Paths.FilesDir + "-away");

        PumpUntil(() => Shows("The folder is missing: " + Paths.FilesDir), "the message");
        Directory.Move(Paths.FilesDir + "-away", Paths.FilesDir);
        PumpUntil(() => host.State == SyncState.Running && !Shows("The folder is missing"), "the return");
    });

    private string Write(string name)
    {
        var path = Path.Combine(_root, name);
        File.WriteAllText(path, "1");
        return path;
    }
}
