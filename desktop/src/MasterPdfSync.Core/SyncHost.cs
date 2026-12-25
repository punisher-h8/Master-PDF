using System.Net;
using System.Net.NetworkInformation;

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
    private static readonly TimeSpan LongestShutDown = TimeSpan.FromSeconds(4);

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
    private readonly HashSet<IPEndPoint> _usedNow = []; // Addresses phones used since the network last changed.

    private volatile Session? _session; // Null until the folder was there once.
    private volatile SyncPaths _paths;
    private volatile bool _wanted; // Whether sync should run whenever it can.
    private volatile CancellationTokenSource _starting = new();
    private volatile bool _released; // Windows was allowed to remove the drive.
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

    /// <summary>
    /// While the folder is missing: whether there is another drive or folder at its path.
    /// </summary>
    public bool IsOtherFolderThere { get; private set; }

    /// <summary>
    /// While the folder is missing: whether it is there but cannot be read yet, so that nobody knows if it is the
    /// right one.
    /// </summary>
    public bool IsFolderNotReady { get; private set; }

    /// <summary>How many PDFs of the other folder phones would be sent if it were used.</summary>
    public int OtherFolderPdfs { get; private set; }

    /// <summary>Whether a handle of the folder is held, to hear of changes in it.</summary>
    public bool IsWatching => _session?.Monitor.IsWatching == true;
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
        _released = false;
        return RunAsync();
    });

    public Task PauseAsync()
    {
        _starting.Cancel(); // A start that is still reading files.
        return ExclusiveAsync(async () =>
        {
            _wanted = false;
            await HaltAsync().ConfigureAwait(false);
            Enter(SyncState.Paused);
        });
    }

    /// <summary>
    /// Takes the folder that is there although it is not the one that was used. What was known about that one is
    /// kept, so that files copied from it are recognised.
    /// </summary>
    public Task UseFolderAnywayAsync() => ExclusiveAsync(async () =>
    {
        if (State != SyncState.FolderMissing || !IsOtherFolderThere) return;
        if (!StateRecovery.IsRegistryDamaged(_paths)) new FileRegistry(_paths).SaveForFolder();
        var folder = new SyncFolder(_paths);
        folder.Accept();
        folder.Remember();
        _wanted = true;
        _released = false;
        await RunAsync().ConfigureAwait(false);
    });

    /// <summary>
    /// Lets go of the folder at once, so that Windows can remove its drive. Phones can still sync until then.
    /// </summary>
    public void ReleaseFolder()
    {
        _released = true;
        _session?.Monitor.Stop();
    }

    /// <summary>The drive stays after all.</summary>
    public void TakeFolderBack()
    {
        _released = false;
        if (_port > 0) _session?.Monitor.Start();
    }

    /// <summary>
    /// The drive was removed. It may be back before that was noticed, and then it has to be watched again.
    /// </summary>
    public void DriveRemoved()
    {
        _released = false;
        CheckFolder();
    }

    /// <summary>
    /// Stops everything for good. A folder change in progress is undone. Gives up after a few seconds, if a drive
    /// does not answer for example; what is half done then is cleaned up at the next start.
    /// </summary>
    public async Task ShutDownAsync()
    {
        var ending = EndAsync();
        if (await Task.WhenAny(ending, Task.Delay(LongestShutDown)).ConfigureAwait(false) == ending)
            await ending.ConfigureAwait(false);
    }

    private async Task EndAsync()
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
        try
        {
            var own = _options.OwnAddresses();
            lock (_usedNow) _usedNow.RemoveWhere(a => !own.Contains(a.Address));
        }
        catch (NetworkInformationException)
        {
            // The adapters are changing. Another change is reported when they are done.
        }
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
            return await Task.Run(() => _session is { } session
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
    /// Whether the phones know this computer under an address that it does not have any more. One that a phone
    /// just used is not such an address, even if it is not shown, being that of this computer's hotspot.
    /// </summary>
    /// <param name="current">The addresses it has now, with the port.</param>
    public bool AddressChanged(IReadOnlyList<string> current) =>
        Settings.Current.LastPhoneAddress is { } last && current.Count > 0 && !current.Contains(last)
        && Devices.All().Count > 0 && !WasUsedNow(last);

    private bool WasUsedNow(string address)
    {
        lock (_usedNow) return _usedNow.Any(a => a.ToString() == address);
    }

    /// <summary>A paired phone has connected to this address.</summary>
    internal void Reached(IPEndPoint address)
    {
        if (!SyncServer.IsPrivate(address.Address)) return;
        var used = address.ToString();
        bool isNew;
        lock (_usedNow) isNew = _usedNow.Add(address);
        if (used == Settings.Current.LastPhoneAddress)
        {
            if (isNew) AddressUsed?.Invoke();
            return;
        }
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
        _session?.Registry.For(new SyncFolder(_paths with { FilesDir = target, IsDefault = IsDefault(target) })).Select(e => e.RelativePath));

    private bool IsDefault(string folder) => SyncPaths.SameFolder(folder, _options.Defaults.FilesDir);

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

    // The caller of this and the following holds the gate. A folder that has just come back may not be quite
    // ready, so a failure then is not final.
    private async Task RunAsync(bool folderIsBack = false)
    {
        if (_port > 0 || _closing.IsCancellationRequested) return;
        StartError = null;
        _starting = CancellationTokenSource.CreateLinkedTokenSource(_closing.Token);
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
            if (_released) session.Monitor.Stop();
            _port = port;
            Enter(SyncState.Running);
            RecentChanged?.Invoke();
        }
        catch (OperationCanceledException)
        {
            Enter(SyncState.Paused);
        }
        catch (Exception e) when (e is SyncFolderNotReadyException
            || (folderIsBack && e is IOException or UnauthorizedAccessException && e is not NoFreePortException))
        {
            await HaltAsync().ConfigureAwait(false);
            (IsOtherFolderThere, IsFolderNotReady) = (false, true);
            Enter(SyncState.FolderMissing);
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
        _options.Advertiser.Stop();
        await session.Server.StopAsync().ConfigureAwait(false);
        session.Monitor.Stop();
    }

    // Returns null if the folder is missing.
    private Session? Open()
    {
        var paths = _paths;
        var status = LookAtFolder();
        if (status == FolderStatus.Missing && MayCreate(paths)) Directory.CreateDirectory(paths.FilesDir);
        else if (status != FolderStatus.Ready)
        {
            IsOtherFolderThere = status == FolderStatus.Different;
            IsFolderNotReady = status == FolderStatus.NotReady;
            OtherFolderPdfs = IsOtherFolderThere ? CountPdfsToSend() : 0;
            _session?.Store.Close();
            _session = null; // Everything is read again when the folder is back.
            return null;
        }
        IsOtherFolderThere = IsFolderNotReady = false;
        if (_session is { } open) return open;

        if (StateRecovery.RecoverRegistry(paths, _starting.Token))
            lock (_damaged) _damaged.Add("registry.json");
        var registry = new FileRegistry(paths);
        var store = new FileStore(paths, registry, Devices.IsPaired) { HashStep = _options.HashStep };
        var services = new SyncServices(Devices, Pairing, store, _options.PcName)
        {
            Changes = Changes,
            Reached = Reached,
            Sent = (device, entry) => Remember(registry.Folder.Id, entry, device.Name, arrived: false),
        };
        var monitor = new PcFilesMonitor(store, paths.FilesDir, _options.Clock, _options.Volumes);
        store.PcFilesChanged += Changes.Bump;
        store.Received += (deviceId, path) =>
        {
            if (registry.All().FirstOrDefault(e => e.RelativePath == path) is { } entry)
                Remember(registry.Folder.Id, entry, Devices.All().FirstOrDefault(d => d.DeviceId == deviceId)?.Name ?? "",
                    arrived: true);
            Arrived?.Invoke(deviceId);
        };
        monitor.Scanned += () => RecentChanged?.Invoke();
        monitor.FolderLost += CheckFolder;
        return _session = new Session(paths, registry, store, new SyncServer(services, Certificates, _options.Address),
            monitor);
    }

    private FolderStatus LookAtFolder()
    {
        var paths = _paths;
        if (_session?.Registry is { } open) return open.Folder.Look(open.All());
        if (!Directory.Exists(paths.FilesDir)) return FolderStatus.Missing;
        try
        {
            if (StateRecovery.IsRegistryDamaged(paths))
            {
                // Only the marker can tell. 1.1.0 left none.
                var folder = new SyncFolder(paths);
                var status = folder.Look([]);
                return status == FolderStatus.Ready && folder.IsKnown && !folder.IsMarked ? FolderStatus.Different : status;
            }
            var registry = new FileRegistry(paths);
            return registry.Folder.Look(registry.All());
        }
        catch (SyncFolderNotReadyException)
        {
            return FolderStatus.NotReady;
        }
    }

    // Without those named like a phone file, which are not offered.
    private int CountPdfsToSend()
    {
        if (StateRecovery.IsRegistryDamaged(_paths)) return 0; // Then all of them count as phone files.
        var registry = new FileRegistry(_paths);
        var ofPhones = registry.All().Concat(registry.Elsewhere()).Where(e => e.Origin != "pc").Select(e => e.RelativePath);
        return new DirectoryInfo(_paths.FilesDir).EnumerateFiles("*.pdf")
            .Where(f => f.Length <= FileStore.MaxBytes).Select(f => f.Name)
            .Except(ofPhones, StringComparer.OrdinalIgnoreCase).Count();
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
        catch (Exception e) when (e is IOException or UnauthorizedAccessException or OperationCanceledException)
        {
            // The next start shows what is wrong.
        }
    }

    private void Remember(string folderId, RegistryEntry entry, string phoneName, bool arrived)
    {
        _recent.Add(new RecentTransfer(folderId, entry.RelativePath, entry.FileId, entry.Sha256, arrived,
            phoneName, _options.Clock.GetUtcNow()));
        RecentChanged?.Invoke();
    }

    private int SwitchTo(string folder, bool move, Action<double> progress)
    {
        var old = _paths;
        var chosen = IsDefault(folder) ? null : folder;
        var next = old with { FilesDir = folder, IsDefault = IsDefault(folder) };
        void Save() => Settings.Update(s => s with { FilesDir = chosen });

        var left = 0;
        var session = _session ?? Open();
        session?.Monitor.Dispose();
        var oldId = session?.Registry.Folder.Id;
        try
        {
            left = SwitchTo(old, next, session, move, Save, progress);
        }
        finally
        {
            _paths = Settings.Paths(filesDirFixed: false); // Whatever happened, this is what counts now.
            if (move && oldId is not null && SyncPaths.SameFolder(_paths.FilesDir, folder))
                _recent.FolderMoved(oldId, new SyncFolder(_paths).Id);
        }
        return left;
    }

    private int SwitchTo(SyncPaths old, SyncPaths next, Session? session, bool move, Action save, Action<double> progress)
    {
        // The user has just chosen it, so it is the right one whatever was at that path before.
        var target = new SyncFolder(next);
        var remembered = session?.Registry.For(target) ?? [];
        if (target.Look(remembered) != FolderStatus.Ready) target.Accept();
        if (move)
        {
            session!.Store.Close(); // A request the server cut off may still be running.
            return new FolderMove(old, next, session.Registry, save, target).Run(progress, _closing.Token);
        }
        if (session is not null)
        {
            session.Store.PrepareToLeave(_closing.Token);
            session.Store.Close();
        }
        else if (!StateRecovery.IsRegistryDamaged(old)) new FileRegistry(old).SaveForFolder();
        var made = NewFolders.Create(next.FilesDir, out var error);
        try
        {
            if (error is not null) throw new IOException(error.Message, error);
            save();
            target.Mark(); // From now on another folder at this path is noticed.
        }
        catch (Exception)
        {
            made.RemoveEmpty();
            throw;
        }
        Changes.Bump(); // Other files are offered from now on.
        return 0;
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
            catch (Exception e) when (e is IOException or UnauthorizedAccessException)
            {
                // Looked at again in a moment.
            }
            finally
            {
                Volatile.Write(ref _checkingFolder, 0);
            }
        });
    }

    // Asking a network folder that is gone can take long, so the gate is not held for it.
    private bool NeedsAttention()
    {
        if (State == SyncState.Running)
            // A marker that somebody holds for a moment is no reason to stop.
            return LookAtFolder() is FolderStatus.Missing or FolderStatus.Different || ShouldWatchAgain;
        if (State != SyncState.FolderMissing || !_wanted) return false;
        var status = LookAtFolder();
        return status == FolderStatus.Ready || (status == FolderStatus.Different) != IsOtherFolderThere
            || (status == FolderStatus.NotReady) != IsFolderNotReady
            || (status == FolderStatus.Different && CountPdfsToSend() != OtherFolderPdfs)
            || (status == FolderStatus.Missing && MayCreate(_paths));
    }

    private bool ShouldWatchAgain => !_released && _session?.Monitor.IsRunning == false;

    private async Task FollowFolderAsync()
    {
        if (!NeedsAttention()) return;
        var wasRunning = State == SyncState.Running;
        if (wasRunning && ShouldWatchAgain && LookAtFolder() == FolderStatus.Ready)
        {
            _session!.Monitor.Start();
            Enter(SyncState.Running);
            return;
        }
        if (wasRunning) await HaltAsync().ConfigureAwait(false);
        _released = false;
        await RunAsync(folderIsBack: true).ConfigureAwait(false);
        if (wasRunning) RecentChanged?.Invoke();
    }
}
