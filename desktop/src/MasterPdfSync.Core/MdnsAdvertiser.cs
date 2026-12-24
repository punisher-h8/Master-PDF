using System.Net;
using Makaretu.Dns;

namespace MasterPdfSync.Core;

/// <summary>Lets phones find the server on the LAN when the PC's address has changed.</summary>
public sealed class MdnsAdvertiser : IDisposable
{
    private const string ServiceType = "_masterpdfsync._tcp";

    private ServiceDiscovery? _discovery;

    /// <summary>Returns false if advertising could not start. The server works without it.</summary>
    public bool Start(int port, string fingerprintHex)
    {
        Stop();
        try
        {
            _discovery = new ServiceDiscovery();
            _discovery.Advertise(CreateProfile(port, fingerprintHex));
            return true;
        }
        catch (Exception)
        {
            // Whatever the network stack throws here, phones can still use the addresses in the QR code.
            Stop();
            return false;
        }
    }

    public void Stop()
    {
        if (_discovery is not { } discovery) return;
        _discovery = null;
        try
        {
            discovery.Unadvertise(); // Tells the phones the service is gone.
            discovery.Dispose();
        }
        catch (Exception)
        {
            // The network may already be gone; there is nothing left to tell.
        }
    }

    public void Dispose() => Stop();

    internal static ServiceProfile CreateProfile(int port, string fingerprintHex)
    {
        var profile = new ServiceProfile(Environment.MachineName, ServiceType, checked((ushort)port),
            SyncServer.LocalIPv4().Select(IPAddress.Parse));
        profile.AddProperty("fp", fingerprintHex[..16]);
        return profile;
    }
}
