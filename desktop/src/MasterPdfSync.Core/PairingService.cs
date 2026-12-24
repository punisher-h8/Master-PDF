using System.Buffers.Text;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace MasterPdfSync.Core;

/// <summary>What the pairing QR code contains. The property names are the JSON keys.</summary>
public record QrPayload(int v, string name, string[] hosts, int port, string fp, string code)
{
    public string ToJson() => JsonSerializer.Serialize(this);
}

/// <summary>Issues the one-time pairing code and exchanges it for a device token.</summary>
public class PairingService(DeviceStore devices, TimeProvider clock)
{
    private static readonly TimeSpan CodeLifetime = TimeSpan.FromMinutes(10);

    private readonly Lock _gate = new();
    private string? _code;

    public DateTimeOffset CodeExpiresAt { get; private set; }

    public string NewCode()
    {
        lock (_gate)
        {
            _code = Base64Url.EncodeToString(RandomNumberGenerator.GetBytes(16));
            CodeExpiresAt = clock.GetUtcNow() + CodeLifetime;
            return _code;
        }
    }

    /// <summary>Returns null if the code is wrong, expired, replaced or already used.</summary>
    public (PairedDevice, string token)? Redeem(string code, string deviceName)
    {
        lock (_gate)
        {
            if (_code is null || clock.GetUtcNow() >= CodeExpiresAt) return null;
            if (!CryptographicOperations.FixedTimeEquals(Encoding.UTF8.GetBytes(code), Encoding.UTF8.GetBytes(_code))) return null;
            _code = null;
        }
        return devices.Add(deviceName);
    }
}
