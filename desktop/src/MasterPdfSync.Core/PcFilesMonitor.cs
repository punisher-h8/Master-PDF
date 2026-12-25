namespace MasterPdfSync.Core;

/// <summary>
/// Watches the files folder and has the store list the PC files again after a change, once the changed files
/// have been left alone for a second. If watching fails, it looks every 30 seconds instead.
/// </summary>
internal sealed class PcFilesMonitor : IDisposable
{
    private static readonly TimeSpan Quiet = TimeSpan.FromSeconds(1);
    private static readonly TimeSpan FirstRetry = TimeSpan.FromSeconds(2);
    private static readonly TimeSpan Rescan = TimeSpan.FromSeconds(30);

    private readonly FileStore _store;
    private readonly string _folder;
    private readonly TimeProvider _clock;
    private readonly ITimer _timer;
    private readonly Lock _gate = new();
    private readonly Lock _scan = new(); // Held while looking through the folder. Taken before the gate.
    private readonly Dictionary<string, DateTimeOffset> _touched = new(StringComparer.OrdinalIgnoreCase);
    private Func<FileSystemWatcher> _createWatcher;

    private bool _running;
    private bool _watching; // False while it has to look by itself.
    private bool _scanning;
    private FileSystemWatcher? _watcher;
    private DateTimeOffset _dueAt = DateTimeOffset.MaxValue;
    private TimeSpan _retry = FirstRetry; // For files that cannot be read yet.

    public PcFilesMonitor(FileStore store, string folder, TimeProvider clock)
    {
        _store = store;
        _folder = folder;
        _clock = clock;
        _createWatcher = CreateWatcher;
        _timer = clock.CreateTimer(_ => Tick(), null, Timeout.InfiniteTimeSpan, Timeout.InfiniteTimeSpan);
    }

    /// <summary>The folder is not there any more.</summary>
    public event Action? FolderLost;

    /// <summary>The folder was looked through, so what the registry knows may have changed.</summary>
    public event Action? Scanned;

    internal int Scans { get; private set; }

    internal bool IsScanning
    {
        get
        {
            lock (_gate) return _scanning;
        }
    }

    private bool IsRunning
    {
        get
        {
            lock (_gate) return _running;
        }
    }

    /// <summary>Looks through the folder at once and then after every change.</summary>
    public void Start()
    {
        lock (_gate)
        {
            if (_running) return;
            _running = true;
            Watch();
            ScheduleIn(TimeSpan.Zero);
        }
    }

    /// <summary>Once this returns, the folder is not looked at any more.</summary>
    public void Stop()
    {
        lock (_gate)
        {
            _running = false;
            Unwatch();
            _touched.Clear();
            _dueAt = DateTimeOffset.MaxValue;
            _timer.Change(Timeout.InfiniteTimeSpan, Timeout.InfiniteTimeSpan);
        }
        lock (_scan)
        {
            // Nothing to do but wait for a scan to end.
        }
    }

    public void Dispose()
    {
        Stop();
        _timer.Dispose();
    }

    internal bool HasSeen(string name)
    {
        lock (_gate) return _touched.ContainsKey(name);
    }

    internal void WatchWith(Func<FileSystemWatcher> create) => _createWatcher = create;

    internal void Touched(string? name)
    {
        lock (_gate)
        {
            if (!_running || name is null) return;
            _touched[name] = _clock.GetUtcNow();
            _retry = FirstRetry;
            ScheduleIn(Quiet);
        }
    }

    internal void WatcherFailed(Exception error)
    {
        lock (_gate)
        {
            if (!_running) return;
            Unwatch();
            ScheduleIn(Rescan);
        }
        // An error is also how a removed drive shows.
        if (error is not InternalBufferOverflowException && !Directory.Exists(_folder)) FolderLost?.Invoke();
    }

    private void Tick()
    {
        HashSet<string> unsettled;
        lock (_gate)
        {
            if (!_running || _scanning) return;
            var now = _clock.GetUtcNow();
            if (now < _dueAt)
            {
                ScheduleAt(_dueAt);
                return;
            }
            _dueAt = DateTimeOffset.MaxValue;
            _scanning = true;
            // Before looking, so that nothing that happens from here on is missed.
            if (!_watching) Watch();
            foreach (var (name, _) in _touched.Where(t => now - t.Value >= Quiet).ToList()) _touched.Remove(name);
            unsettled = new HashSet<string>(_touched.Keys, StringComparer.OrdinalIgnoreCase);
        }

        var incomplete = false;
        var lost = false;
        try
        {
            lock (_scan)
                if (IsRunning) incomplete = _store.Scan(unsettled).Incomplete;
        }
        catch (SyncFolderMissingException)
        {
            lost = true;
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            incomplete = true; // The next look may work.
        }

        lock (_gate)
        {
            _scanning = false;
            Scans++;
            if (!_running) return;
            if (_touched.Count > 0) ScheduleIn(Quiet);
            if (incomplete)
            {
                ScheduleIn(_retry);
                _retry = TimeSpan.FromTicks(Math.Min(_retry.Ticks * 2, Rescan.Ticks));
            }
            if (!_watching) ScheduleIn(Rescan);
        }
        if (lost) FolderLost?.Invoke();
        else Scanned?.Invoke();
    }

    // The callers of these hold the gate. An earlier time that is already planned stays.
    private void ScheduleIn(TimeSpan delay)
    {
        var at = _clock.GetUtcNow() + delay;
        if (at < _dueAt) ScheduleAt(at);
    }

    private void ScheduleAt(DateTimeOffset at)
    {
        _dueAt = at;
        var delay = at - _clock.GetUtcNow();
        _timer.Change(delay < TimeSpan.Zero ? TimeSpan.Zero : delay, Timeout.InfiniteTimeSpan);
    }

    private void Watch()
    {
        Unwatch();
        try
        {
            var watcher = _createWatcher();
            _watcher = watcher;
            watcher.Created += (_, e) => Touched(e.Name);
            watcher.Changed += (_, e) => Touched(e.Name);
            watcher.Deleted += (_, e) => Touched(e.Name);
            watcher.Renamed += (_, e) =>
            {
                Touched(e.OldName);
                Touched(e.Name);
            };
            watcher.Error += (_, e) => WatcherFailed(e.GetException());
            watcher.EnableRaisingEvents = true;
            // Some network folders accept a watcher and then never report anything.
            _watching = !WindowsVolumes.IsNetwork(_folder);
        }
        catch (Exception e) when (e is IOException or ArgumentException or UnauthorizedAccessException
            or PlatformNotSupportedException)
        {
            Unwatch();
        }
    }

    private void Unwatch()
    {
        _watching = false;
        _watcher?.Dispose();
        _watcher = null;
    }

    private FileSystemWatcher CreateWatcher() => new(_folder, "*.pdf")
    {
        NotifyFilter = NotifyFilters.FileName | NotifyFilters.LastWrite | NotifyFilters.Size,
        InternalBufferSize = 64 * 1024,
    };
}
