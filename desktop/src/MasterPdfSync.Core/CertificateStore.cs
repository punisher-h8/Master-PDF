using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;

namespace MasterPdfSync.Core;

/// <summary>The PC's self-signed TLS certificate. The phone pins its fingerprint.</summary>
public class CertificateStore(SyncPaths paths) : IDisposable
{
    private readonly string _path = Path.Combine(paths.StateDir, "cert.bin");
    private readonly Lock _gate = new();
    private X509Certificate2? _certificate;

    /// <summary>Lowercase SHA-256 of the DER-encoded certificate.</summary>
    public string FingerprintHex => Convert.ToHexStringLower(SHA256.HashData(LoadOrCreate().RawData));

    public X509Certificate2 LoadOrCreate()
    {
        lock (_gate)
        {
            if (_certificate is not null) return _certificate;

            var pfx = ProtectedFile.Read(_path);
            if (pfx is null)
            {
                pfx = CreatePfx();
                ProtectedFile.Write(_path, pfx);
            }
            // Default key storage on purpose: Windows TLS cannot serve with an ephemeral key.
            return _certificate = X509CertificateLoader.LoadPkcs12(pfx, null);
        }
    }

    public void Dispose()
    {
        lock (_gate)
        {
            _certificate?.Dispose();
            _certificate = null;
        }
    }

    private static byte[] CreatePfx()
    {
        using var key = RSA.Create(2048);
        var request = new CertificateRequest("CN=Master PDF Sync", key, HashAlgorithmName.SHA256, RSASignaturePadding.Pkcs1);
        var now = DateTimeOffset.UtcNow;
        // Backdated a day so a phone with a slightly slow clock still accepts it.
        using var certificate = request.CreateSelfSigned(now.AddDays(-1), now.AddYears(10));
        return certificate.Export(X509ContentType.Pfx);
    }
}
