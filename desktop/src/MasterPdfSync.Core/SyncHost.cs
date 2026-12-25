using System.Net;

namespace MasterPdfSync.Core;

public enum SyncState { Starting, Running, Paused, FolderMissing, Failed, ChangingFolder }

/// <summary>A transfer for display. FullPath is null if the file is gone.</summary>
public record RecentItem(string Name, bool Arrived, string PhoneName, DateTimeOffset When, string? FullPath)
{
    internal RecentTransfer? Transfer { get; init; }
}

/// <summary>The folder cannot be used, for the reason in the check.</summary>
public class FolderRefusedException(FolderCheck check) : IOException($"Refused: {check.Problem}")
{
    public FolderCheck Check => check;
}

/// <summary>
/// The program without its window: runs the server on the files folder, stops it while the folder is missing
/// and moves to another folder. Everything can be called from any thread, and events come on any thread.
/// </summary>
public sealed class SyncHost
{
    private static readonly TimeSpan FolderCheckInterval = TimeSpan.FromSeconds(3);

    // What belongs to one files folder. A change of folder starts a new one.
    private sealed record Session(SyncPaths Paths, FileRegistry Registry, FileStore Store, SyncServer Server,
        PcFilesMonitor Monitor);

    private readonly HostOptions _options;
    private readonly RecentFiles _recent;
    private readonly List<string> _damaged = [];
    private readonly SemaphoreSlim _gate = new(1, 1); // Starting, stopping and changing the folder take turns.
    private readonly SemaphoreSlim _copying = new(1, 1); // Files are not added while the folder changes. Taken first.
    private readonly CancellationTokenSource _closing = new();
    private readonly ITimer _folderTimer;

    private volatile Session? _session; // Null until the folder was there once.
    private volatile SyncPaths _paths;
    private volatile bool _wanted; // Whether sync should run whenever it can.
    private volatile int _port; // 0 while the server is not running.
    private int _checkingFolder;

    public SyncHost(HostOptions options)
    {
        _options = options;
        _damaged.AddRange(StateRecovery.RecoverLink(options.Defaults));
        Settings = new SettingsStore(options.Defaults);
        if (Settings.WasDamaged) _damaged.Add("settings.json");
        _paths = Settings.Paths(options.FilesDirFixed);
        Certificates = new CertificateStore(options.Defaults);
        Certificates.LoadOrCreate();
        Devices = new DeviceStore(options.Defaults);
        Pairing = new PairingService(Devices, options.Clock);
        Changes = new ChangeFeed(options.Clock);
        _recent = new RecentFiles(options.Defaults);
        _folderTimer = options.Clock.CreateTimer(_ => CheckFolder(), null, FolderCheckInterval, FolderCheckInterval);
    }

    public SettingsStore Settings { get; }
    public CertificateStore Certificates { get; }
    public DeviceStore Devices { get; }
    public PairingService Pairing { get; }
    internal ChangeFeed Changes { get; }

    public SyncPaths Paths => _paths;
    public SyncState State { get; private set; } = SyncState.Starting;
    public int? Port => _port is > 0 and var port ? port : null;

    /// <summary>Why the last start failed.</summary>
    public Exception? StartError { get; private set; }

    /// <summary>The state files that could not be read and were set aside.</summary>
    public IReadOnlyList<string> Damaged
    {
        get
        {
            lock (_damaged) return _damaged.ToArray();
        }
    }

    public event Action? StateChanged;

    /// <summary>A file arrived: the deviceId it came from.</summary>
    public event Action<string>? Arrived;

    /// <summary>There may be something new in <see cref="RecentItems"/>.</summary>
    public event Action? RecentChanged;

    /// <summary>A phone used another address of this computer than before.</summary>
    public event Action? AddressUsed;

    /// <summary>Starts syncing, now or as soon as the folder is there.</summary>
    public Task StartAsync() => ExclusiveAsync(() =>
    {
        _wanted = true;
        return RunAsync();
    });

    public Task PauseAsync() => ExclusiveAsync(async () =>
    {
        _wanted = false;
        await HaltAsync().ConfigureAwait(false);
        Enter(SyncState.Paused);
    });

    /// <summary>Stops everything for good. A folder change in progress is undone.</summary>
    public async Task ShutDownAsync()
    {
        await _closing.CancelAsync().ConfigureAwait(false);
        await _folderTimer.DisposeAsync().ConfigureAwait(false);
        await ExclusiveAsync(async () =>
        {
            _wanted = false;
            await HaltAsync().ConfigureAwait(false);
            _session?.Store.Close();
            Certificates.Dispose(); // Last, as the server was using it.
        }).ConfigureAwait(false);
    }

    /// <summary>The network changed: the addresses phones are told may be others now.</summary>
    public Task ReadvertiseAsync() => ExclusiveAsync(() =>
    {
        if (_port is > 0 and var port) _options.Advertiser.Start(port, Certificates.FingerprintHex);
        return Task.CompletedTask;
    });

    /// <summary>The last transfers, newest first. Looks at the files, so not for the UI thread.</summary>
    public IReadOnlyList<RecentItem> RecentItems() => _recent.All().Select(t =>
    {
        var path = Locate(t);
        return new RecentItem(Path.GetFileName(path ?? t.RelativePath), t.Arrived, t.PhoneName, t.When, path)
        {
            Transfer = t,
        };
    }).ToList();

    /// <summary>
    /// Where the file is at this moment, for opening it. Null if it is gone or is not one that may be opened.
    /// </summary>
    public string? Locate(RecentItem item) => item.Transfer is { } transfer ? Locate(transfer) : null;

    private string? Locate(RecentTransfer transfer) =>
        _session is { } session ? RecentFiles.Locate(transfer, session.Registry, session.Paths) : null;

    /// <summary>Copies PDFs into the files folder.</summary>
    /// <param name="progress">Told how much is done, from 0 to 1.</param>
    public async Task<ImportResult> ImportAsync(IReadOnlyList<string> files, Action<double> progress)
    {
        await _copying.WaitAsync(_closing.Token).ConfigureAwait(false);
        try
        {
            return await Task.Run(() => _session is { } session && Directory.Exists(session.Paths.FilesDir)
                ? new PdfImporter(session.Store, session.Paths).ImportAsync(files, progress, _closing.Token)
                : throw new SyncFolderMissingException(_paths.FilesDir)).ConfigureAwait(false);
        }
        finally
        {
            _copying.Release();
        }
    }

    public Task<FolderCheck> CheckFolderAsync(string target, bool move) =>
        Task.Run(() => Check(target, move));

    /// <summary>
    /// Goes on in another folder, with the files or without them. Returns how many files could not be taken out
    /// of the old folder. After an exception, everything is as it was.
    /// </summary>
    public async Task<int> ChangeFolderAsync(string target, bool move, Action<double> progress)
    {
        if (_options.FilesDirFixed) throw new InvalidOperationException("The folder was given at the start.");
        await _copying.WaitAsync(_closing.Token).ConfigureAwait(false);
        try
        {
            var left = 0;
            await ExclusiveAsync(async () =>
            {
                _closing.Token.ThrowIfCancellationRequested();
                var check = Check(target, move);
                if (check.Problem is not null) throw new FolderRefusedException(check);
                var before = State;
                await HaltAsync().ConfigureAwait(false);
                Enter(SyncState.ChangingFolder);
                try
                {
                    left = SwitchTo(check.Folder, move, progress);
                }
                finally
                {
                    _session = null; // Read again, from whichever folder it is now.
                    if (_wanted) await RunAsync().ConfigureAwait(false);
                    else
                    {
                        TryOpen();
                        Enter(before);
                    }
                }
            }).ConfigureAwait(false);
            RecentChanged?.Invoke();
            return left;
        }
        finally
        {
            _copying.Release();
        }
    }

    /// <summary>
    /// Whether the phones know this computer under an address that it does not have any more.
    /// </summary>
    /// <param name="current">The addresses it has now, with the port.</param>
    public bool AddressChanged(IReadOnlyList<string> current) =>
        Settings.Current.LastPhoneAddress is { } last && current.Count > 0 && !current.Contains(last)
        && Devices.All().Count > 0;

    /// <summary>A paired phone has connected to this address.</summary>
    internal void Reached(IPEndPoint address)
    {
        var used = address.ToString();
        if (!SyncServer.IsPrivate(address.Address) || used == Settings.Current.LastPhoneAddress) return;
        try
        {
            Settings.Update(s => s with { LastPhoneAddress = used });
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            return; // The next request tries again.
        }
        AddressUsed?.Invoke();
    }

    private FolderCheck Check(string target, bool move) => new FolderRules(_options.Volumes).Check(_paths, target, move,
        _session?.Registry.For(target).Select(e => e.RelativePath));

    // Off the calling thread, which may be the UI's.
    private Task ExclusiveAsync(Func<Task> work) => Task.Run(async () =>
    {
        await _gate.WaitAsync().ConfigureAwait(false);
        try
        {
            await work().ConfigureAwait(false);
        }
        finally
        {
            _gate.Release();
        }
    });

    private void Enter(SyncState state)
    {
        State = state;
        StateChanged?.Invoke();
    }

    // The caller of this and the following holds the gate.
    private async Task RunAsync()
    {
        if (_port > 0 || _closing.IsCancellationRequested) return;
        StartError = null;
        Enter(SyncState.Starting);
        try
        {
            if (Open() is not { } session)
            {
                Enter(SyncState.FolderMissing);
                return;
            }
            var port = await session.Server.StartAsync(CancellationToken.None).ConfigureAwait(false);
            _options.Advertiser.Start(port, Certificates.FingerprintHex);
            session.Monitor.Start();
            _port = port;
            Enter(SyncState.Running);
            RecentChanged?.Invoke();
        }
        catch (Exception e)
        {
            _wanted = false; // The user can try again.
            StartError = e;
            Enter(SyncState.Failed);
        }
    }

    private async Task HaltAsync()
    {
        _port = 0;
        if (_session is not { } session) return;
        session.Monitor.Stop();
        _options.Advertiser.Stop();
        await session.Server.StopAsync().ConfigureAwait(false);
    }

    // Returns null if the folder is missing.
    private Session? Open()
    {
        var paths = _paths;
        if (!Directory.Exists(paths.FilesDir))
        {
            if (!MayCreate(paths)) return null;
            Directory.CreateDirectory(paths.FilesDir);
        }
        if (_session is { } open) return open;

        if (StateRecovery.RecoverRegistry(paths))
            lock (_damaged) _damaged.Add("registry.json");
        var registry = new FileRegistry(paths);
        var store = new FileStore(paths, registry, Devices.IsPaired);
        var services = new SyncServices(Devices, Pairing, store, _options.PcName)
        {
            Changes = Changes,
            Reached = Reached,
            Sent = (device, entry) => Remember(paths, entry, device.Name, arrived: false),
        };
        var monitor = new PcFilesMonitor(store, paths.FilesDir, _options.Clock);
        store.PcFilesChanged += Changes.Bump;
        store.Received += (deviceId, path) =>
        {
            if (registry.All().FirstOrDefault(e => e.RelativePath == path) is { } entry)
                Remember(paths, entry, Devices.All().FirstOrDefault(d => d.DeviceId == deviceId)?.Name ?? "",
                    arrived: true);
            Arrived?.Invoke(deviceId);
        };
        monitor.Scanned += () => RecentChanged?.Invoke();
        monitor.FolderLost += CheckFolder;
        return _session = new Session(paths, registry, store, new SyncServer(services, Certificates, _options.Address),
            monitor);
    }

    // Only a first start makes the folder: with files registered, one that is not there is missing.
    private static bool MayCreate(SyncPaths paths) =>
        paths.CreateFilesDir && !StateRecovery.IsRegistryDamaged(paths) && new FileRegistry(paths).IsEmpty;

    private void TryOpen()
    {
        try
        {
            Open();
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            // The next start shows what is wrong.
        }
    }

    private void Remember(SyncPaths paths, RegistryEntry entry, string phoneName, bool arrived)
    {
        _recent.Add(new RecentTransfer(paths.FilesDir, entry.RelativePath, entry.FileId, entry.Sha256, arrived,
            phoneName, _options.Clock.GetUtcNow()));
        RecentChanged?.Invoke();
    }

    private int SwitchTo(string folder, bool move, Action<double> progress)
    {
        var old = _paths;
        var chosen = SyncPaths.SameFolder(folder, _options.Defaults.FilesDir) ? null : folder;
        var next = old with { FilesDir = folder };
        void Save() => Settings.Update(s => s with { FilesDir = chosen });

        var left = 0;
        var session = _session ?? Open();
        session?.Monitor.Dispose();
        if (move)
        {
            session!.Store.Close(); // A request the server cut off may still be running.
            left = new FolderMove(old, next, session.Registry, Save).Run(progress, _closing.Token);
            _recent.FolderMoved(old.FilesDir, folder);
        }
        else
        {
            if (session is not null)
            {
                session.Store.PrepareToLeave();
                session.Store.Close();
            }
            else if (!StateRecovery.IsRegistryDamaged(old)) new FileRegistry(old).SaveForFolder();
            var made = NewFolders.Create(folder, out var error);
            try
            {
                if (error is not null) throw new IOException(error.Message, error);
                Save();
            }
            catch (Exception)
            {
                made.RemoveEmpty();
                throw;
            }
            Changes.Bump(); // Other files are offered from now on.
        }
        _paths = Settings.Paths(filesDirFixed: false);
        return left;
    }

    // Stops syncing when the folder goes away and starts again when it is back.
    private void CheckFolder()
    {
        if (Interlocked.Exchange(ref _checkingFolder, 1) == 1) return;
        _ = Task.Run(async () =>
        {
            try
            {
                if (NeedsAttention()) await ExclusiveAsync(FollowFolderAsync).ConfigureAwait(false);
            }
            finally
            {
                Volatile.Write(ref _checkingFolder, 0);
            }
        });
    }

    // Asking a network folder that is gone can take long, so the gate is not held for it.
    private bool NeedsAttention() => State switch
    {
        SyncState.Running => !Directory.Exists(_paths.FilesDir),
        SyncState.FolderMissing => _wanted && (Directory.Exists(_paths.FilesDir) || MayCreate(_paths)),
        _ => false,
    };

    private async Task FollowFolderAsync()
    {
        if (!NeedsAttention()) return;
        if (State == SyncState.Running)
        {
            await HaltAsync().ConfigureAwait(false);
            Enter(SyncState.FolderMissing);
            RecentChanged?.Invoke();
        }
        else await RunAsync().ConfigureAwait(false);
    }
}
