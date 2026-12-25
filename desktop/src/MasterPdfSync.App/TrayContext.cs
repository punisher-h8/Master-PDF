using System.Diagnostics;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using MasterPdfSync.Core;
using Microsoft.Win32;
using Timer = System.Windows.Forms.Timer;

namespace MasterPdfSync.App;

/// <summary>Runs the server behind the tray icon and keeps the window up to date.</summary>
internal sealed class TrayContext : ApplicationContext
{
    private static readonly TimeSpan SessionEndBound = TimeSpan.FromSeconds(4);
    private static readonly TimeSpan NetworkRetry = TimeSpan.FromSeconds(10);

    private readonly SyncPaths _paths;
    private readonly CertificateStore _certificates;
    private readonly DeviceStore _devices;
    private readonly PairingService _pairing;
    private readonly FileStore _files;
    private readonly SyncServer _server;
    private readonly MdnsAdvertiser _mdns = new();

    private readonly MainForm _form;
    private readonly SynchronizationContext _ui;
    private readonly NotifyIcon _tray;
    private readonly ToolStripMenuItem _pauseItem;
    private readonly RegisteredWaitHandle _showWait;
    private readonly Timer _expiryTimer = new() { Interval = 1000 };
    private readonly Timer _networkTimer = new() { Interval = 2000 };
    private readonly Timer _arrivalTimer = new() { Interval = 3000 };
    private readonly Dictionary<string, int> _arrived = []; // Files per device since the last balloon.

    private readonly SemaphoreSlim _lifecycle = new(1, 1); // Starting, stopping and advertising take turns.
    private int? _port; // Null while the server is not running.
    private bool _paused;
    private bool _exiting;
    private string? _code;
    private string? _startError; // Stays on screen for as long as sync could not start.
    private DateTimeOffset? _retryNetworkAt; // Set while no network is found.
    private HashSet<string> _knownDevices;

    public TrayContext(SyncPaths paths, bool canAutostart, IReadOnlyList<string> damaged,
        EventWaitHandle show)
    {
        _paths = paths;
        _certificates = new CertificateStore(paths);
        _certificates.LoadOrCreate();
        _devices = new DeviceStore(paths);
        _pairing = new PairingService(_devices, TimeProvider.System);
        _files = new FileStore(paths, new FileRegistry(paths), _devices.IsPaired);
        _server = new SyncServer(new SyncServices(_devices, _pairing, _files, Environment.MachineName), _certificates);
        _knownDevices = DeviceIds(_devices.All());

        _form = new MainForm();
        _ui = SynchronizationContext.Current!; // Installed by the first control.
        _form.ShowAutostart(canAutostart && new Autostart(Environment.ProcessPath!).IsEnabled, canAutostart);
        if (damaged.Count > 0) _form.ShowNotice(UiText.RecoveryNotice(damaged));
        _form.NewCodeRequested += () =>
        {
            _code = null;
            RefreshQr();
            _form.ShowError(_startError);
        };
        _form.OpenFolderRequested += OpenFolder;
        _form.AutostartChanged += enabled =>
        {
            if (!Guard(() => new Autostart(Environment.ProcessPath!).Set(enabled))) _form.ShowAutostart(!enabled, changeable: true);
        };
        _form.UnlinkRequested += id => Guard(() => _devices.Remove(id));
        _form.VisibleChanged += (_, _) => RefreshQr();
        _form.Resize += (_, _) => RefreshQr(); // Restoring a minimized window.
        _form.FormClosing += OnFormClosing;

        var menu = new ContextMenuStrip { RightToLeft = UiText.Arabic ? RightToLeft.Yes : RightToLeft.No };
        menu.Items.Add(UiText.OpenWindow, null, (_, _) => ShowWindow());
        menu.Items.Add(UiText.OpenFilesFolder, null, (_, _) => OpenFolder());
        _pauseItem = new ToolStripMenuItem(UiText.Pause, null, async (_, _) => await TogglePauseAsync());
        menu.Items.Add(_pauseItem);
        menu.Items.Add(new ToolStripSeparator());
        menu.Items.Add(UiText.Exit, null, async (_, _) => await ExitAsync());
        _tray = new NotifyIcon
        {
            Icon = App.MainForm.AppIcon(SystemInformation.SmallIconSize), Text = UiText.AppName,
            ContextMenuStrip = menu, Visible = true,
        };
        _tray.DoubleClick += (_, _) => ShowWindow();
        _tray.BalloonTipClicked += (_, _) => OpenFolder();

        _expiryTimer.Tick += (_, _) =>
        {
            // Without a network, looking again every second would be wasted; a network change also refreshes.
            if (_port is not null && DateTimeOffset.UtcNow >= (_retryNetworkAt ?? _pairing.CodeExpiresAt)) RefreshQr();
        };
        _networkTimer.Tick += async (_, _) => await ReadvertiseAsync();
        _arrivalTimer.Tick += (_, _) => ShowArrivals();
        _expiryTimer.Start();

        _devices.Changed += OnDevicesChanged;
        _files.Received += OnReceived;
        NetworkChange.NetworkAddressChanged += OnNetworkChanged;
        SystemEvents.SessionEnded += OnSessionEnded; // Raised even if the window was never created.
        _showWait = ThreadPool.RegisterWaitForSingleObject(show, (_, _) => Post(ShowWindow), null,
            Timeout.Infinite, executeOnlyOnce: false);

        _form.ShowDevices(_devices.All());
        Post(async () =>
        {
            if (damaged.Count > 0 || _devices.All().Count == 0) ShowWindow();
            await StartSyncAsync();
        });
    }

    private bool WindowShown => _form.Visible && _form.WindowState != FormWindowState.Minimized;

    // Core and system events arrive on background threads.
    private void Post(Action action) => _ui.Post(_ =>
    {
        if (!_exiting) action();
    }, null);

    private void OnDevicesChanged() => Post(() =>
    {
        var devices = _devices.All();
        var linked = devices.Any(d => !_knownDevices.Contains(d.DeviceId));
        _knownDevices = DeviceIds(devices);
        _form.ShowDevices(devices);
        if (!linked) return;
        _code = null; // Used up.
        RefreshQr();
    });

    private void OnReceived(string deviceId, string relativePath) => Post(() =>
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
        var devices = _devices.All();
        var names = string.Join(UiText.ListSeparator,
            _arrived.Keys.Select(id => devices.FirstOrDefault(d => d.DeviceId == id)?.Name ?? UiText.UnknownPhone));
        _arrived.Clear();
        _tray.ShowBalloonTip(5000, UiText.AppName, UiText.Arrived(count, names), ToolTipIcon.Info);
    }

    private void ShowWindow()
    {
        _form.Show();
        if (_form.WindowState == FormWindowState.Minimized) _form.WindowState = FormWindowState.Normal;
        _form.Activate();
    }

    // No code is made while nobody can see it.
    private void RefreshQr()
    {
        if (_exiting || !WindowShown) return;
        if (_port is not { } port)
        {
            _form.ShowNoQr(_paused ? UiText.Paused : UiText.Starting);
            return;
        }
        var hosts = Hosts();
        if (hosts.Count == 0)
        {
            _retryNetworkAt = DateTimeOffset.UtcNow + NetworkRetry;
            _form.ShowNoQr(UiText.NoNetwork);
            return;
        }
        _retryNetworkAt = null;
        if (_code is null || DateTimeOffset.UtcNow >= _pairing.CodeExpiresAt) _code = _pairing.NewCode();
        var payload = new QrPayload(1, Environment.MachineName, [.. hosts], port, _certificates.FingerprintHex, _code);
        _form.ShowQr(payload.ToJson(), _pairing.CodeExpiresAt);
    }

    private static IReadOnlyList<string> Hosts()
    {
        try
        {
            return SyncServer.LocalIPv4();
        }
        catch (NetworkInformationException)
        {
            return []; // The adapters are changing; treated as no network and looked up again later.
        }
    }

    private async Task StartSyncAsync()
    {
        await _lifecycle.WaitAsync();
        try
        {
            if (_port is not null || _exiting) return;
            SetBusy(true);
            _form.ShowError(_startError = null);
            var port = await Task.Run(() => _server.StartAsync(CancellationToken.None));
            await Task.Run(() => _mdns.Start(port, _certificates.FingerprintHex));
            _port = port;
            _paused = false;
        }
        catch (Exception e)
        {
            _paused = true; // "Resume sync" tries again.
            _startError = e is IOException or SocketException ? UiText.PortsBusy : $"{UiText.SyncFailed} {e.Message}";
            _form.ShowError(_startError);
            ShowWindow();
        }
        finally
        {
            SetBusy(false);
            _lifecycle.Release();
        }
    }

    private async Task StopSyncAsync()
    {
        await _lifecycle.WaitAsync();
        try
        {
            if (_port is null) return;
            SetBusy(true);
            _port = null;
            await Task.Run(_mdns.Stop);
            await _server.StopAsync();
        }
        finally
        {
            SetBusy(false);
            _lifecycle.Release();
        }
    }

    private async Task TogglePauseAsync()
    {
        if (_paused)
        {
            await StartSyncAsync();
            return;
        }
        try
        {
            _paused = true;
            await StopSyncAsync();
            _form.ShowError(_startError = null);
        }
        catch (Exception e)
        {
            _form.ShowError($"{UiText.ActionFailed} {e.Message}");
            ShowWindow();
        }
    }

    private async Task ReadvertiseAsync()
    {
        _networkTimer.Stop();
        await _lifecycle.WaitAsync();
        try
        {
            if (_port is { } port) await Task.Run(() => _mdns.Start(port, _certificates.FingerprintHex));
        }
        finally
        {
            _lifecycle.Release();
        }
        RefreshQr(); // The addresses in the code may have changed.
    }

    private void SetBusy(bool busy)
    {
        _pauseItem.Enabled = !busy && !_exiting;
        _pauseItem.Text = _paused ? UiText.Resume : UiText.Pause;
        RefreshQr();
    }

    private void OnFormClosing(object? sender, FormClosingEventArgs e)
    {
        if (e.CloseReason == CloseReason.UserClosing)
        {
            e.Cancel = true;
            _form.Hide(); // Closing only hides to the tray.
        }
        else if (e.CloseReason == CloseReason.TaskManagerClosing && !_exiting)
        {
            e.Cancel = true;
            Post(async () => await ExitAsync());
        }
    }

    private async Task ExitAsync()
    {
        if (_exiting) return;
        Detach();
        await _lifecycle.WaitAsync(); // Lets a start or stop in progress finish.
        try
        {
            await Task.Run(ShutDownSyncAsync);
        }
        catch (Exception)
        {
            // The process is ending, which closes whatever did not stop.
        }
        finally
        {
            _lifecycle.Release();
            _tray.Dispose();
            _form.Dispose();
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
            // Without the lifecycle gate: a start in progress needs this thread to release it.
            Task.Run(ShutDownSyncAsync).Wait(SessionEndBound);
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
        NetworkChange.NetworkAddressChanged -= OnNetworkChanged;
        SystemEvents.SessionEnded -= OnSessionEnded;
        _showWait.Unregister(null);
        _expiryTimer.Dispose();
        _networkTimer.Dispose();
        _arrivalTimer.Dispose();
        _tray.Visible = false;
        _form.Hide();
    }

    // mDNS first, then the server, then the certificate it was using.
    private async Task ShutDownSyncAsync()
    {
        try
        {
            _mdns.Stop();
            await _server.StopAsync().ConfigureAwait(false);
        }
        finally
        {
            _certificates.Dispose();
        }
    }

    private void OpenFolder() => Guard(() =>
    {
        Directory.CreateDirectory(_paths.FilesDir);
        using var process = Process.Start(new ProcessStartInfo(_paths.FilesDir) { UseShellExecute = true });
    });

    // Runs something the user asked for and reports how it went in the window.
    private bool Guard(Action action)
    {
        try
        {
            action();
        }
        catch (Exception e)
        {
            _form.ShowError($"{UiText.ActionFailed} {e.Message}");
            ShowWindow();
            return false;
        }
        _form.ShowError(_startError);
        return true;
    }

    private static HashSet<string> DeviceIds(IEnumerable<PairedDevice> devices) =>
        devices.Select(d => d.DeviceId).ToHashSet();
}
