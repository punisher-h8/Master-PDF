using System.Net;

namespace MasterPdfSync.Core;

/// <summary>What a <see cref="SyncHost"/> works with.</summary>
/// <param name="Defaults">The state folder, and the files folder to use unless the user chose another.</param>
public record HostOptions(SyncPaths Defaults)
{
    /// <summary>The files folder was given at the start, so the user's choice does not count.</summary>
    public bool FilesDirFixed { get; init; }

    public string PcName { get; init; } = Environment.MachineName;

    // For tests.
    internal TimeProvider Clock { get; init; } = TimeProvider.System;
    internal IPAddress Address { get; init; } = IPAddress.Any;
    internal IVolumeInfo Volumes { get; init; } = new WindowsVolumeInfo();
    internal Action? HashStep { get; init; }
    internal Func<IReadOnlyCollection<IPAddress>> OwnAddresses { get; init; } = SyncServer.AllAddresses;
    internal IAdvertiser Advertiser { get; init; } = new MdnsAdvertiser();
}

/// <summary>Makes the server known on the LAN.</summary>
internal interface IAdvertiser
{
    bool Start(int port, string fingerprintHex);
    void Stop();
}
