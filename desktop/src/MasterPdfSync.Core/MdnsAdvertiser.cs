using System.Net;
using Makaretu.Dns;

namespace MasterPdfSync.Core;

/// <summary>Lets phones find the server on the LAN when the PC's address has changed.</summary>
public sealed class MdnsAdvertiser : IAdvertiser, IDisposable
{
    private const string ServiceType = "_masterpdfsync._tcp";

    private readonly Lock _gate = new();
    private ServiceDiscovery? _discovery;

    /// <summary>
    /// Starts advertising, replacing what was advertised before. Returns false if it could not start;
    /// the server works without it.
    /// </summary>
    public bool Start(int port, string fingerprintHex)
    {
        lock (_gate)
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
    }

    public void Stop()
    {
        lock (_gate)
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
