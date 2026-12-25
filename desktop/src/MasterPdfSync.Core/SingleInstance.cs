using System.IO.MemoryMappedFiles;
using System.Security.Cryptography;
using System.Text;

namespace MasterPdfSync.Core;

/// <summary>How the copy that is already running compares to this one.</summary>
public enum RunningCopy { Same, Older, Newer }

/// <summary>
/// Lets only one copy of the program run for a state folder. A second one can call the first one's window and
/// learn its version.
/// </summary>
public sealed class SingleInstance : IDisposable
{
    private const string BaseName = @"Local\MasterPdfSync"; // Local: each Windows user can run their own.
    private const int MaxVersionBytes = 64;

    private readonly Mutex _mutex;
    private readonly MemoryMappedFile? _version;

    private SingleInstance(string name, string version)
    {
        if (!OperatingSystem.IsWindows()) throw new PlatformNotSupportedException();
        _mutex = new Mutex(false, name, out var first);
        IsFirst = first;
        if (first) _version = Publish(name + ".Version", version);
        else RunningVersion = Read(name + ".Version");
        // Opens or creates, so a second launch is not lost while the first one is still starting.
        Show = new EventWaitHandle(false, EventResetMode.AutoReset, name + ".Show");
    }

    public bool IsFirst { get; }

    /// <summary>The version of the copy that was there first. Null for 1.1.0 and before, which do not tell.</summary>
    public string? RunningVersion { get; }

    /// <summary>Set to have the first copy show its window.</summary>
    public EventWaitHandle Show { get; }

    /// <param name="stateDir">The state folder if it was given at the start, so that each has its own copy.</param>
    public static SingleInstance Claim(string? stateDir, string version) => new(NameFor(stateDir), version);

    public static RunningCopy Compare(string? running, string mine)
    {
        if (running == mine) return RunningCopy.Same;
        return Version.TryParse(running, out var other) && other > Version.Parse(mine)
            ? RunningCopy.Newer
            : RunningCopy.Older;
    }

    public void Dispose()
    {
        Show.Dispose();
        _version?.Dispose();
        _mutex.Dispose();
    }

    internal static string NameFor(string? stateDir)
    {
        if (stateDir is null) return BaseName;
        var folder = Path.TrimEndingDirectorySeparator(Path.GetFullPath(stateDir)).ToUpperInvariant();
        return $"{BaseName}.{Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(folder)))[..16]}";
    }

    private static MemoryMappedFile? Publish(string name, string version)
    {
        if (!OperatingSystem.IsWindows()) return null;
        var file = MemoryMappedFile.CreateOrOpen(name, MaxVersionBytes);
        using var view = file.CreateViewAccessor();
        var bytes = Encoding.ASCII.GetBytes(version);
        view.WriteArray(1, bytes, 0, bytes.Length);
        view.Write(0, (byte)bytes.Length); // Last, as it says that the rest is there.
        return file;
    }

    private static string? Read(string name)
    {
        if (!OperatingSystem.IsWindows()) return null;
        // The first copy may have started only this moment.
        for (var attempt = 0; attempt < 10; attempt++)
        {
            try
            {
                using var file = MemoryMappedFile.OpenExisting(name, MemoryMappedFileRights.Read);
                using var view = file.CreateViewAccessor(0, MaxVersionBytes, MemoryMappedFileAccess.Read);
                var bytes = new byte[Math.Min(view.ReadByte(0), (byte)(MaxVersionBytes - 1))];
                view.ReadArray(1, bytes, 0, bytes.Length);
                if (bytes.Length > 0) return Encoding.ASCII.GetString(bytes);
            }
            catch (FileNotFoundException)
            {
                // Not there yet, or never.
            }
            Thread.Sleep(50);
        }
        return null;
    }
}
