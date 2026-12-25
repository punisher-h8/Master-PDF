using System.Security.Cryptography;

namespace MasterPdfSync.Core;

/// <summary>
/// Counts the changes of the list of PC files and lets phones wait for the next one. Safe to use from
/// several threads.
/// </summary>
public sealed class ChangeFeed(TimeProvider clock)
{
    private const int MaxWaitsPerDevice = 2;
    private static readonly TimeSpan LongestWait = TimeSpan.FromSeconds(25);

    private readonly Lock _gate = new();
    private readonly List<Wait> _waits = []; // Oldest first.

    // Random, so that a value from an earlier run never matches. Half the range leaves room to count.
    private long _version = 1 + (long)(BitConverter.ToUInt64(RandomNumberGenerator.GetBytes(8)) >> 2);

    public long Version
    {
        get
        {
            lock (_gate) return _version;
        }
    }

    internal int Waiting
    {
        get
        {
            lock (_gate) return _waits.Count;
        }
    }

    /// <summary>The list of PC files has changed.</summary>
    public void Bump()
    {
        lock (_gate)
        {
            _version++;
            End(_ => true);
        }
    }

    /// <summary>Ends the waits of these devices without a change.</summary>
    public void EndWaits(Func<string, bool> device)
    {
        lock (_gate) End(w => device(w.DeviceId));
    }

    /// <summary>
    /// Returns the current version: at once unless it is <paramref name="since"/>, else when it changes,
    /// 25 seconds have passed, <paramref name="ct"/> is cancelled or newer requests of the device take over.
    /// </summary>
    public async Task<long> WaitAsync(string deviceId, long? since, CancellationToken ct)
    {
        var wait = new Wait(deviceId);
        lock (_gate)
        {
            if (since != _version) return _version;
            var earlier = _waits.Where(w => w.DeviceId == deviceId).ToList();
            var tooMany = earlier.Take(earlier.Count - MaxWaitsPerDevice + 1).ToHashSet();
            End(tooMany.Contains);
            _waits.Add(wait);
        }
        try
        {
            await wait.Ended.Task.WaitAsync(LongestWait, clock, ct).ConfigureAwait(false);
        }
        catch (Exception e) when (e is TimeoutException or OperationCanceledException)
        {
            // Answered with the version as it is.
        }
        lock (_gate)
        {
            _waits.Remove(wait);
            return _version;
        }
    }

    // The caller holds the gate.
    private void End(Predicate<Wait> which)
    {
        foreach (var wait in _waits.FindAll(which)) wait.Ended.TrySetResult();
        _waits.RemoveAll(which);
    }

    private sealed class Wait(string deviceId)
    {
        public string DeviceId => deviceId;

        // The waiting request goes on elsewhere, not inside the gate.
        public TaskCompletionSource Ended { get; } = new(TaskCreationOptions.RunContinuationsAsynchronously);
    }
}
