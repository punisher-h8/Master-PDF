using System.Security.Cryptography;

namespace MasterPdfSync.Core;

/// <summary>A hash has to be computed first, which is done without holding the store's lock.</summary>
internal sealed class HashNeededException : Exception;

/// <summary>
/// The content of files as far as one operation needs it. While the store's lock is held, only what is known
/// is used, and what is missing is noted. It is computed after that, and the operation starts over.
/// </summary>
internal sealed class FileHashes(Action? step = null)
{
    private const int BufferSize = 1024 * 1024;
    private const int MaxAttempts = 3; // For a file that is another one each time.

    private sealed record Known(long Size, DateTime WriteUtc, string? Sha256, int Attempt);

    private readonly Dictionary<string, Known> _known = new(StringComparer.OrdinalIgnoreCase);
    private readonly HashSet<string> _needed = new(StringComparer.OrdinalIgnoreCase);

    /// <summary>Whether an answer of <see cref="Of"/> was missing.</summary>
    public bool AreNeeded => _needed.Count > 0;

    /// <summary>
    /// The hash of the file. Null if it cannot be read now or is larger than what is synced, and also if it is
    /// not known yet, which is noted.
    /// </summary>
    public string? Of(FileInfo file)
    {
        if (!file.Exists || file.Length > FileStore.MaxBytes) return null;
        if (_known.TryGetValue(file.FullName, out var known) && (known.Sha256 is null || known.Attempt >= MaxAttempts
            || (known.Size == file.Length && known.WriteUtc == file.LastWriteTimeUtc)))
            return known.Attempt >= MaxAttempts ? null : known.Sha256;
        _needed.Add(file.FullName);
        return null;
    }

    /// <summary>As <see cref="Of"/>, but nothing is done before the hash is known.</summary>
    public string? Require(FileInfo file)
    {
        var sha = Of(file);
        ThrowIfNeeded();
        return sha;
    }

    public void ThrowIfNeeded()
    {
        if (AreNeeded) throw new HashNeededException();
    }

    public void ComputeNeeded(CancellationToken ct)
    {
        foreach (var path in _needed)
        {
            var attempt = _known.TryGetValue(path, out var before) ? before.Attempt + 1 : 1;
            _known[path] = Compute(path, attempt, step, ct);
        }
        _needed.Clear();
    }

    private static Known Compute(string path, int attempt, Action? step, CancellationToken ct)
    {
        try
        {
            // Not sharing write access makes a file that is still being written fail here.
            using var stream = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.Read | FileShare.Delete, 1);
            using var hash = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
            var (size, written) = (stream.Length, File.GetLastWriteTimeUtc(stream.SafeFileHandle));
            var buffer = new byte[(int)Math.Clamp(size, 1, BufferSize)];
            int read;
            do
            {
                ct.ThrowIfCancellationRequested();
                step?.Invoke();
                read = stream.Read(buffer);
                hash.AppendData(buffer, 0, read);
            }
            while (read > 0);
            return new Known(size, written, Convert.ToHexStringLower(hash.GetHashAndReset()), attempt);
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            return new Known(0, default, null, attempt);
        }
    }

    /// <summary>The hash of one file, now. Null if it cannot be read or is larger than what is synced.</summary>
    public static string? TryCompute(string path, CancellationToken ct = default)
    {
        var file = new FileInfo(path);
        return file.Exists && file.Length <= FileStore.MaxBytes
            ? Compute(path, 1, null, ct).Sha256
            : null;
    }
}
