using System.Net.NetworkInformation;
using MasterPdfSync.Core;
using Timer = System.Windows.Forms.Timer;

namespace MasterPdfSync.App;

/// <summary>Keeps the window up to date with the host and does what the user asks for in it.</summary>
internal sealed class WindowPresenter : IDisposable
{
    private static readonly TimeSpan NetworkRetry = TimeSpan.FromSeconds(10);

    private readonly SyncHost _host;
    private readonly Autostart? _autostart; // Null when it is not to be touched.
    private readonly SynchronizationContext _ui;
    private readonly Timer _codeTimer = new() { Interval = 1000 };

    private IReadOnlyList<RecentItem> _recent = [];
    private IReadOnlyList<string> _hosts = [];
    private bool _loadingRecent;
    private bool _recentChanged; // While they were being loaded.
    private string? _code;
    private DateTimeOffset? _retryNetworkAt; // Set while no network is found.
    private HashSet<string> _knownDevices;
    private BusyModel? _busy;
    private string? _added;
    private string? _actionError;
    private string? _notice; // What became of a folder change.
    private bool _disposed;

    /// <param name="canChangeFolder">False when the folder was given at the start.</param>
    public WindowPresenter(SyncHost host, Autostart? autostart, bool canChangeFolder)
    {
        _host = host;
        _autostart = autostart;
        CanChangeFolder = canChangeFolder;
        _knownDevices = DeviceIds();
        var settings = host.Settings.Current;
        Form = new MainForm(settings is { WindowWidth: { } width, WindowHeight: { } height } ? new Size(width, height) : null);
        _ui = SynchronizationContext.Current!; // Installed by the first control.

        Form.NewCodeRequested += () =>
        {
            _code = null;
            _actionError = null;
            Refresh();
        };
        Form.OpenFolderRequested += OpenFolder;
        Form.OpenRequested += item => Handler.Run(() => WithFileAsync(item, FileLauncher.Open));
        Form.ShowInFolderRequested += item => Handler.Run(() => WithFileAsync(item, FileLauncher.ShowInFolder));
        Form.AddRequested += AskForFiles;
        Form.FilesDropped += files => Handler.Run(() => AddAsync(files));
        Form.ChangeFolderRequested += () => Handler.Run(ChangeFolderAsync);
        Form.UseAnywayRequested += () => Handler.Run(UseAnywayAsync);
        Form.AutostartChanged += enabled => Guard(() => _autostart?.Set(enabled));
        Form.UnlinkRequested += id => Guard(() => _host.Devices.Remove(id));
        Form.LinkingChanged += Refresh;
        Form.SizeChosen += SaveSize;
        Form.VisibleChanged += (_, _) => Refresh();
        Form.Resize += (_, _) => RefreshIfRestored();
        Form.Activated += (_, _) => LoadRecent(); // Files may have been deleted meanwhile.

        _host.StateChanged += OnStateChanged;
        _host.Devices.Changed += OnDevicesChanged;
        _host.RecentChanged += OnRecentChanged;
        _host.AddressUsed += OnAddressUsed;
        _codeTimer.Tick += (_, _) =>
        {
            // Without a network, looking again every second would be wasted; a network change also refreshes.
            if (_host.Port is not null && Shown
                && DateTimeOffset.UtcNow >= (_retryNetworkAt ?? (Form.WantsQr ? _host.Pairing.CodeExpiresAt : DateTimeOffset.MaxValue)))
                NetworkChanged();
        };
        _codeTimer.Start();
        LoadRecent();
        Refresh();
    }

    public MainForm Form { get; }

    public bool CanChangeFolder { get; }

    private bool Shown => Form.Visible && Form.WindowState != FormWindowState.Minimized;

    public void ShowWindow()
    {
        Form.Show();
        if (Form.WindowState == FormWindowState.Minimized) Form.WindowState = FormWindowState.Normal;
        Form.Activate();
    }

    public void OpenFolder() => Guard(() =>
    {
        if (!Directory.Exists(_host.Paths.FilesDir)) throw new SyncFolderMissingException(_host.Paths.FilesDir);
        FileLauncher.Open(_host.Paths.FilesDir);
    });

    public void NetworkChanged()
    {
        _hosts = Hosts();
        _retryNetworkAt = _hosts.Count == 0 ? DateTimeOffset.UtcNow + NetworkRetry : null;
        Refresh();
    }

    public void ShowError(Exception error)
    {
        _actionError = error is SyncFolderMissingException ? null : $"{UiText.ActionFailed} {error.Message}";
        Refresh();
        ShowWindow();
    }

    public void Dispose()
    {
        _disposed = true;
        _host.StateChanged -= OnStateChanged;
        _host.Devices.Changed -= OnDevicesChanged;
        _host.RecentChanged -= OnRecentChanged;
        _host.AddressUsed -= OnAddressUsed;
        _codeTimer.Dispose();
        Form.Dispose();
    }

    // The host's events arrive on background threads.
    private void Post(Action action) => _ui.Post(_ =>
    {
        if (!_disposed) action();
    }, null);

    private void OnStateChanged() => Post(() =>
    {
        if (_host.State == SyncState.Failed) ShowWindow();
        NetworkChanged();
    });

    private void OnRecentChanged() => Post(LoadRecent);

    private void OnAddressUsed() => Post(Refresh);

    private void OnDevicesChanged() => Post(() =>
    {
        var devices = DeviceIds();
        if (devices.Except(_knownDevices).Any())
        {
            _code = null; // Used up.
            Form.Linking = false;
        }
        _knownDevices = devices;
        Refresh();
    });

    private HashSet<string> DeviceIds() => _host.Devices.All().Select(d => d.DeviceId).ToHashSet();

    private void RefreshIfRestored()
    {
        if (Form.WindowState != FormWindowState.Minimized && Form.WantsQr) Refresh();
    }

    // Looking at the files can take a while on a network drive.
    private void LoadRecent()
    {
        _recentChanged = true;
        if (!_loadingRecent) Handler.Run(LoadRecentAsync);
    }

    private async Task LoadRecentAsync()
    {
        _loadingRecent = true;
        try
        {
            while (_recentChanged && !_disposed)
            {
                _recentChanged = false;
                _recent = await Task.Run(_host.RecentItems);
            }
        }
        finally
        {
            _loadingRecent = false;
        }
        if (!_disposed) Refresh();
    }

    private void Refresh()
    {
        if (_disposed) return;
        var addresses = _host.Port is { } port ? _hosts.Select(h => $"{h}:{port}").ToList() : [];
        Form.Display(new WindowModel
        {
            Status = StatusText(),
            Error = ErrorText(),
            Notice = _notice ?? (_host.Damaged is { Count: > 0 } damaged ? UiText.RecoveryNotice(damaged) : null),
            AddressChanged = _host.AddressChanged(addresses),
            Qr = Qr(),
            Devices = _host.Devices.All(),
            Recent = _recent,
            Addresses = addresses,
            Folder = _host.Paths.FilesDir,
            FolderMissing = _host.State == SyncState.FolderMissing,
            OtherFolderPdfs = _host.State == SyncState.FolderMissing && _host.IsOtherFolderThere ? _host.OtherFolderPdfs : null,
            CanChangeFolder = CanChangeFolder,
            CanAdd = _host.State is SyncState.Running or SyncState.Paused,
            Busy = _busy,
            Added = _added,
            Autostart = _autostart?.IsEnabled == true,
            CanAutostart = _autostart is not null,
        });
    }

    private string StatusText()
    {
        switch (_host.State)
        {
            case SyncState.Starting: return UiText.Starting;
            case SyncState.Paused or SyncState.Failed: return UiText.Paused;
            case SyncState.FolderMissing: return UiText.FolderMissingStatus;
            case SyncState.ChangingFolder: return UiText.Switching;
        }
        if (_hosts.Count == 0) return UiText.NoNetwork;
        var last = _host.Devices.All().Where(d => d.LastSeen is not null).MaxBy(d => d.LastSeen);
        return last is null
            ? UiText.Waiting
            : string.Format(UiText.LastSync, UiText.DateAndTime(last.LastSeen!.Value), UiText.InText(last.Name));
    }

    private string? ErrorText()
    {
        if (_actionError is not null) return _actionError;
        if (_host.State == SyncState.FolderMissing) return MissingText();
        if (_host.State != SyncState.Failed) return null;
        return _host.StartError is NoFreePortException ? UiText.PortsBusy : $"{UiText.SyncFailed} {_host.StartError?.Message}";
    }

    private string MissingText() => _host.IsOtherFolderThere
        ? UiText.OtherFolder(_host.Paths.FilesDir)
        : _host.IsFolderNotReady ? UiText.FolderNotReady(_host.Paths.FilesDir)
        : UiText.FolderMissing(_host.Paths.FilesDir);

    // No code is made while nobody can see it.
    private QrModel Qr()
    {
        if (_host.Port is not { } port)
            return new QrModel(null, default, _host.State == SyncState.Starting ? UiText.Starting : UiText.Paused);
        if (_hosts.Count == 0) return new QrModel(null, default, UiText.NoNetwork);
        if (!Shown || !Form.WantsQr) return new QrModel(null, default, null);
        if (_code is null || DateTimeOffset.UtcNow >= _host.Pairing.CodeExpiresAt) _code = _host.Pairing.NewCode();
        var payload = new QrPayload(1, Environment.MachineName, [.. _hosts], port, _host.Certificates.FingerprintHex, _code);
        return new QrModel(payload.ToJson(), _host.Pairing.CodeExpiresAt, null);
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

    // Where the file is now, or a word that it is gone.
    private async Task WithFileAsync(RecentItem item, Action<string> action)
    {
        var path = await Task.Run(() => _host.Locate(item));
        if (_disposed) return;
        if (path is null)
        {
            LoadRecent();
            Dialogs.Tell(Form, _host.State == SyncState.FolderMissing ? MissingText()
                : $"{UiText.GoneMessage}\n{UiText.InText(item.Name)}", MessageBoxIcon.Information);
            return;
        }
        Guard(() => action(path));
    }

    private void AskForFiles()
    {
        using var dialog = new OpenFileDialog
        {
            Title = UiText.AddPdf.TrimEnd('…'), Filter = UiText.PdfFilter, Multiselect = true,
            // The folder itself is the last place to add files from.
            InitialDirectory = Environment.GetFolderPath(Environment.SpecialFolder.UserProfile) + @"\Downloads",
            RestoreDirectory = true,
        };
        if (dialog.ShowDialog(Form) == DialogResult.OK) Handler.Run(() => AddAsync(dialog.FileNames));
    }

    private async Task AddAsync(IReadOnlyList<string> files)
    {
        if (_busy is not null) return;
        _added = null;
        _actionError = null;
        await WhileBusyAsync(UiText.Copying,
            async progress => _added = UiText.Imported(await _host.ImportAsync(files, progress)));
    }

    private async Task ChangeFolderAsync()
    {
        if (_busy is not null) return;
        _notice = _actionError = null;
        try
        {
            if (await FolderChangeFlow.AskAsync(Form, _host) is not var (folder, move) || _disposed || _busy is not null)
                return;
            await WhileBusyAsync(move ? UiText.Moving : UiText.Switching, async progress =>
            {
                var left = await _host.ChangeFolderAsync(folder, move, progress);
                if (left > 0) _notice = UiText.LeftBehind(left);
            });
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            ShowError(e);
        }
    }

    private async Task UseAnywayAsync()
    {
        try
        {
            await _host.UseFolderAnywayAsync();
            _actionError = null;
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            if (!_disposed) ShowError(e);
        }
    }

    // Shows how far the work is, but not more often than anyone can see.
    private async Task WhileBusyAsync(string text, Func<Action<double>, Task> work)
    {
        _busy = new BusyModel(text, 0);
        Refresh();
        var shown = 0;
        try
        {
            await work(done =>
            {
                var percent = (int)(done * 100);
                if (Interlocked.Exchange(ref shown, percent) == percent) return;
                Post(() =>
                {
                    if (_busy is null) return;
                    _busy = new BusyModel(text, percent / 100.0);
                    Refresh();
                });
            });
        }
        catch (OperationCanceledException)
        {
            // The program is closing.
        }
        catch (FolderMoveException e)
        {
            _actionError = UiText.MoveFailed(e);
        }
        catch (FileUnreadableException e)
        {
            _actionError = UiText.Unreadable(e);
        }
        catch (FolderRefusedException e)
        {
            _actionError = UiText.Problem(e.Check); // It was fine when the user was asked.
        }
        catch (Exception e)
        {
            _actionError = $"{UiText.ActionFailed} {e.Message}";
        }
        finally
        {
            _busy = null;
        }
        Refresh();
    }

    private void SaveSize(Size size)
    {
        try
        {
            _host.Settings.Update(s => s with { WindowWidth = size.Width, WindowHeight = size.Height });
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            // It is only a size.
        }
    }

    // Runs something the user asked for and reports how it went in the window.
    private void Guard(Action action)
    {
        try
        {
            action();
        }
        catch (Exception e)
        {
            ShowError(e);
            return;
        }
        _actionError = null;
        Refresh();
    }
}
