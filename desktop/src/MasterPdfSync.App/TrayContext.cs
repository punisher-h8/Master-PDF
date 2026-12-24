using System.Diagnostics;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using MasterPdfSync.Core;
using Timer = System.Windows.Forms.Timer;

namespace MasterPdfSync.App;

/// <summary>Runs the server behind the tray icon and keeps the window up to date.</summary>
internal sealed class TrayContext : ApplicationContext
{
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
    private HashSet<string> _knownDevices;

    public TrayContext(SyncPaths paths, bool canAutostart, bool recovered, EventWaitHandle show)
    {
        _paths = paths;
        _certificates = new CertificateStore(paths);
        _certificates.LoadOrCreate();
        _devices = new DeviceStore(paths);
        _pairing = new PairingService(_devices, TimeProvider.System);
        _files = new FileStore(paths, new FileRegistry(paths));
        _server = new SyncServer(new SyncServices(_devices, _pairing, _files, Environment.MachineName), _certificates);
        _knownDevices = DeviceIds(_devices.All());

        _form = new MainForm();
        _ui = SynchronizationContext.Current!; // Installed by the first control.
        _form.ShowAutostart(canAutostart && Autostart.IsEnabled, canAutostart);
        if (recovered) _form.ShowNotice(UiText.Recovered);
        _form.NewCodeRequested += () => { _code = null; RefreshQr(); };
        _form.OpenFolderRequested += OpenFolder;
        _form.AutostartChanged += enabled => Guard(() => Autostart.Set(enabled));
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
            if (_port is not null && DateTimeOffset.UtcNow >= _pairing.CodeExpiresAt) RefreshQr();
        };
        _networkTimer.Tick += async (_, _) => await ReadvertiseAsync();
        _arrivalTimer.Tick += (_, _) => ShowArrivals();
        _expiryTimer.Start();

        _devices.Changed += OnDevicesChanged;
        _files.Received += OnReceived;
        NetworkChange.NetworkAddressChanged += OnNetworkChanged;
        _showWait = ThreadPool.RegisterWaitForSingleObject(show, (_, _) => Post(ShowWindow), null,
            Timeout.Infinite, executeOnlyOnce: false);

        _form.ShowDevices(_devices.All());
        Post(async () =>
        {
            if (recovered || _devices.All().Count == 0) ShowWindow();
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
            _arrived.Keys.Select(id => devices.FirstOrDefault(d => d.DeviceId == id)?.Name ?? "Phone"));
        _arrived.Clear();
        _tray.ShowBalloonTip(5000, UiText.AppName, count == 1
            ? string.Format(UiText.OneFileArrived, names)
            : string.Format(UiText.FilesArrived, count, names), ToolTipIcon.Info);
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
        var hosts = SyncServer.LocalIPv4();
        if (hosts.Count == 0)
        {
            _form.ShowNoQr(UiText.NoNetwork);
            return;
        }
        if (_code is null || DateTimeOffset.UtcNow >= _pairing.CodeExpiresAt) _code = _pairing.NewCode();
        var payload = new QrPayload(1, Environment.MachineName, [.. hosts], port, _certificates.FingerprintHex, _code);
        _form.ShowQr(payload.ToJson(), _pairing.CodeExpiresAt);
    }

    private async Task StartSyncAsync()
    {
        await _lifecycle.WaitAsync();
        try
        {
            if (_port is not null || _exiting) return;
            SetBusy(true);
            _form.ShowError(null);
            var port = await Task.Run(() => _server.StartAsync(CancellationToken.None));
            await Task.Run(() => _mdns.Start(port, _certificates.FingerprintHex));
            _port = port;
            _paused = false;
        }
        catch (Exception e)
        {
            _paused = true; // "Resume sync" tries again.
            _form.ShowError(e is IOException or SocketException ? UiText.PortsBusy : $"{UiText.SyncFailed} {e.Message}");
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
        _exiting = true;
        NetworkChange.NetworkAddressChanged -= OnNetworkChanged;
        _showWait.Unregister(null);
        _expiryTimer.Dispose();
        _networkTimer.Dispose();
        _arrivalTimer.Dispose();
        _tray.Visible = false;
        _form.Hide();
        try
        {
            await StopSyncAsync(); // mDNS first, then the server.
            _certificates.Dispose();
        }
        finally
        {
            _tray.Dispose();
            _form.Dispose();
            ExitThread();
        }
    }

    private void OpenFolder() => Guard(() =>
    {
        Directory.CreateDirectory(_paths.FilesDir);
        using var process = Process.Start(new ProcessStartInfo(_paths.FilesDir) { UseShellExecute = true });
    });

    private void Guard(Action action)
    {
        try
        {
            action();
        }
        catch (Exception e)
        {
            _form.ShowError($"{UiText.ActionFailed} {e.Message}");
            ShowWindow();
        }
    }

    private static HashSet<string> DeviceIds(IEnumerable<PairedDevice> devices) =>
        devices.Select(d => d.DeviceId).ToHashSet();
}
