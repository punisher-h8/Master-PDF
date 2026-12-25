using System.Net.NetworkInformation;
using MasterPdfSync.Core;
using Microsoft.Win32;
using Timer = System.Windows.Forms.Timer;

namespace MasterPdfSync.App;

/// <summary>The tray icon, and the program's life from start to exit.</summary>
internal sealed class TrayContext : ApplicationContext
{
    private static readonly TimeSpan SessionEndBound = TimeSpan.FromSeconds(4);

    private readonly SyncHost _host;
    private readonly WindowPresenter _window;
    private readonly SynchronizationContext _ui;
    private readonly NotifyIcon _tray;
    private readonly ToolStripMenuItem _pauseItem;
    private readonly RegisteredWaitHandle _showWait;
    private readonly Timer _networkTimer = new() { Interval = 2000 };
    private readonly Timer _arrivalTimer = new() { Interval = 3000 };
    private readonly DriveWatch _drive;
    private readonly Dictionary<string, int> _arrived = []; // Files per device since the last balloon.
    private readonly MissingFolderNotice _missing = new();
    private bool _exiting;

    public TrayContext(SyncHost host, WindowPresenter window, EventWaitHandle show)
    {
        _host = host;
        _window = window;
        _ui = SynchronizationContext.Current!; // Installed by the window.
        _window.Form.FormClosing += OnFormClosing;

        var menu = new ContextMenuStrip { RightToLeft = UiText.Arabic ? RightToLeft.Yes : RightToLeft.No };
        menu.Items.Add(UiText.OpenWindow, null, (_, _) => _window.ShowWindow());
        menu.Items.Add(UiText.OpenFilesFolder, null, (_, _) => _window.OpenFolder());
        _pauseItem = new ToolStripMenuItem(UiText.Pause, null, (_, _) => Handler.Run(TogglePauseAsync));
        menu.Items.Add(_pauseItem);
        menu.Items.Add(new ToolStripSeparator());
        menu.Items.Add(UiText.Exit, null, (_, _) => Handler.Run(ExitAsync));
        _tray = new NotifyIcon
        {
            Icon = App.MainForm.AppIcon(SystemInformation.SmallIconSize), Text = UiText.AppName,
            ContextMenuStrip = menu, Visible = true,
        };
        _tray.DoubleClick += (_, _) => _window.ShowWindow();
        _tray.BalloonTipClicked += (_, _) => _window.OpenFolder();

        _networkTimer.Tick += (_, _) => Handler.Run(async () =>
        {
            _networkTimer.Stop();
            await _host.ReadvertiseAsync();
            if (!_exiting) _window.NetworkChanged(); // The addresses in the code may have changed.
        });
        _arrivalTimer.Tick += (_, _) => ShowArrivals();

        _drive = new DriveWatch(_host.ReleaseFolder, _host.TakeFolderBack, _host.DriveRemoved);
        _host.StateChanged += OnStateChanged;
        _host.Arrived += OnArrived;
        NetworkChange.NetworkAddressChanged += OnNetworkChanged;
        SystemEvents.SessionEnded += OnSessionEnded; // Raised even if the window was never created.
        _showWait = ThreadPool.RegisterWaitForSingleObject(show, (_, _) => Post(_window.ShowWindow), null,
            Timeout.Infinite, executeOnlyOnce: false);

        Post(() => Handler.Run(async () =>
        {
            if (_host.Damaged.Count > 0 || _host.Devices.All().Count == 0) _window.ShowWindow();
            await _host.StartAsync();
        }));
    }

    // Core and system events arrive on background threads.
    private void Post(Action action) => _ui.Post(_ =>
    {
        if (!_exiting) action();
    }, null);

    private void OnStateChanged() => Post(() =>
    {
        var state = _host.State;
        // Only while the folder is held anyway. On a removable drive it never is.
        if (state != SyncState.Running) _drive.Watch(null);
        else if (_host.IsWatching) _drive.Watch(_host.Paths.FilesDir);
        _pauseItem.Enabled = state is not (SyncState.Starting or SyncState.ChangingFolder);
        _pauseItem.Text = CanResume(state) ? UiText.Resume : UiText.Pause;
        // The window may be closed, and nothing arrives until the folder is back.
        _tray.Text = state == SyncState.FolderMissing ? UiText.FolderMissingStatus : UiText.AppName;
        if (_missing.IsDue(state))
            _tray.ShowBalloonTip(5000, UiText.FolderMissingStatus, UiText.Ltr(_host.Paths.FilesDir), ToolTipIcon.Warning);
    });

    private static bool CanResume(SyncState state) => state is SyncState.Paused or SyncState.Failed;

    private void OnArrived(string deviceId) => Post(() =>
    {
        _arrived[deviceId] = _arrived.GetValueOrDefault(deviceId) + 1;
        _arrivalTimer.Stop();
        _arrivalTimer.Start();
    });

    private void OnNetworkChanged(object? sender, EventArgs e) => Post(() =>
    {
        _networkTimer.Stop();
        _networkTimer.Start();
    });

    private void ShowArrivals()
    {
        _arrivalTimer.Stop();
        var count = _arrived.Values.Sum();
        if (count == 0) return;
        var devices = _host.Devices.All();
        var names = _arrived.Keys
            .Select(id => devices.FirstOrDefault(d => d.DeviceId == id)?.Name ?? UiText.UnknownPhone).ToList();
        _arrived.Clear();
        _tray.ShowBalloonTip(5000, UiText.AppName, UiText.Arrived(count, names), ToolTipIcon.Info);
    }

    private async Task TogglePauseAsync()
    {
        _pauseItem.Enabled = false;
        try
        {
            await (CanResume(_host.State) ? _host.StartAsync() : _host.PauseAsync());
        }
        catch (Exception e)
        {
            if (!_exiting) _window.ShowError(e);
        }
        if (!_exiting) OnStateChanged();
    }

    private void OnFormClosing(object? sender, FormClosingEventArgs e)
    {
        if (e.CloseReason == CloseReason.UserClosing)
        {
            e.Cancel = true;
            _window.Form.Hide(); // Closing only hides to the tray.
        }
        else if (e.CloseReason == CloseReason.TaskManagerClosing && !_exiting)
        {
            e.Cancel = true;
            Post(() => Handler.Run(ExitAsync));
        }
    }

    private async Task ExitAsync()
    {
        if (_exiting) return;
        Detach();
        try
        {
            await _host.ShutDownAsync();
        }
        catch (Exception)
        {
            // The process is ending, which closes whatever did not stop.
        }
        finally
        {
            _tray.Dispose();
            _window.Dispose();
            ExitThread();
        }
    }

    // Windows ends the process soon after this returns, so here, and only here, the UI thread waits.
    private void OnSessionEnded(object sender, SessionEndedEventArgs e)
    {
        if (_exiting) return;
        Detach();
        try
        {
            _host.ShutDownAsync().Wait(SessionEndBound);
        }
        catch (AggregateException)
        {
            // As above, nothing is left to do.
        }
        _tray.Dispose();
        ExitThread();
    }

    // Stops reacting to anything.
    private void Detach()
    {
        _exiting = true;
        _host.StateChanged -= OnStateChanged;
        _host.Arrived -= OnArrived;
        NetworkChange.NetworkAddressChanged -= OnNetworkChanged;
        SystemEvents.SessionEnded -= OnSessionEnded;
        _showWait.Unregister(null);
        _networkTimer.Dispose();
        _arrivalTimer.Dispose();
        _drive.Dispose();
        _tray.Visible = false;
        _window.Form.Hide();
    }
}
