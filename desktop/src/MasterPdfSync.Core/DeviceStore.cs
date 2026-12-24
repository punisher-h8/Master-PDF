using System.Buffers.Text;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace MasterPdfSync.Core;

/// <summary>A phone that has paired. Only the hash of its token is kept.</summary>
public record PairedDevice(string DeviceId, string Name, string TokenSha256, DateTimeOffset PairedAt, DateTimeOffset? LastSeen);

/// <summary>The paired phones, saved in devices.json. Safe to use from several threads.</summary>
public class DeviceStore
{
    private readonly string _path;
    private readonly Lock _gate = new();
    private List<PairedDevice> _devices;

    public DeviceStore(SyncPaths paths)
    {
        _path = Path.Combine(paths.StateDir, "devices.json");
        var json = ProtectedFile.Read(_path);
        _devices = json is null ? [] : JsonSerializer.Deserialize<List<PairedDevice>>(json)!;
    }

    public event Action? Changed;

    public IReadOnlyList<PairedDevice> All()
    {
        lock (_gate) return _devices.ToArray();
    }

    public bool IsPaired(string deviceId)
    {
        lock (_gate) return _devices.Exists(d => d.DeviceId == deviceId);
    }

    public PairedDevice? FindByToken(string token)
    {
        var hash = SHA256.HashData(Encoding.UTF8.GetBytes(token));
        lock (_gate)
            return _devices.Find(d => CryptographicOperations.FixedTimeEquals(hash, Convert.FromHexString(d.TokenSha256)));
    }

    public (PairedDevice device, string token) Add(string name)
    {
        var token = Base64Url.EncodeToString(RandomNumberGenerator.GetBytes(32));
        var hash = Convert.ToHexStringLower(SHA256.HashData(Encoding.UTF8.GetBytes(token)));
        var device = new PairedDevice(Guid.NewGuid().ToString("N"), name, hash, DateTimeOffset.UtcNow, null);
        lock (_gate) Save([.. _devices, device]);
        Changed?.Invoke();
        return (device, token);
    }

    public void Touch(string deviceId)
    {
        lock (_gate)
        {
            var index = _devices.FindIndex(d => d.DeviceId == deviceId);
            if (index < 0) return;
            var next = _devices.ToList();
            next[index] = next[index] with { LastSeen = DateTimeOffset.UtcNow };
            Save(next);
        }
        Changed?.Invoke();
    }

    public bool Remove(string deviceId)
    {
        lock (_gate)
        {
            var next = _devices.Where(d => d.DeviceId != deviceId).ToList();
            if (next.Count == _devices.Count) return false;
            Save(next);
        }
        Changed?.Invoke();
        return true;
    }

    internal string ReadRawJson()
    {
        lock (_gate) return Encoding.UTF8.GetString(ProtectedFile.Read(_path) ?? []);
    }

    // Memory changes only after the file is written, so the two never disagree.
    private void Save(List<PairedDevice> devices)
    {
        ProtectedFile.Write(_path, JsonSerializer.SerializeToUtf8Bytes(devices));
        _devices = devices;
    }
}
