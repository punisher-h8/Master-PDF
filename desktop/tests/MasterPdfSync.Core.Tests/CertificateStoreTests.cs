using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using MasterPdfSync.Core;

namespace MasterPdfSync.Core.Tests;

public sealed class CertificateStoreTests : IDisposable
{
    private readonly TempState _temp = new();

    public void Dispose() => _temp.Dispose();

    [Fact]
    public void LoadOrCreate_MakesTheExpectedCertificate()
    {
        var cert = new CertificateStore(_temp.Paths).LoadOrCreate();
        Assert.Equal("CN=Master PDF Sync", cert.Subject);
        using var key = cert.GetRSAPrivateKey();
        Assert.Equal(2048, key!.KeySize);
        Assert.InRange(cert.NotAfter, DateTime.Now.AddYears(10).AddDays(-2), DateTime.Now.AddYears(10).AddDays(2));
    }

    [Fact]
    public void Fingerprint_IsLowercaseSha256OfDerAndSurvivesReload()
    {
        var store = new CertificateStore(_temp.Paths);
        var expected = Convert.ToHexStringLower(SHA256.HashData(store.LoadOrCreate().RawData));
        Assert.Equal(expected, store.FingerprintHex);
        Assert.Equal(expected, new CertificateStore(_temp.Paths).FingerprintHex);
    }

    [Fact]
    public void CertFile_IsNotAReadablePfx()
    {
        new CertificateStore(_temp.Paths).LoadOrCreate();
        var bytes = File.ReadAllBytes(Path.Combine(_temp.Paths.StateDir, "cert.bin"));
        Assert.ThrowsAny<CryptographicException>(() => X509CertificateLoader.LoadPkcs12(bytes, null));
    }

    [Fact]
    public void Dispose_AfterLoad_LeavesTheSavedCertificateLoadable()
    {
        var first = new CertificateStore(_temp.Paths);
        var fingerprint = first.FingerprintHex;
        first.Dispose();
        using var second = new CertificateStore(_temp.Paths);
        Assert.Equal(fingerprint, second.FingerprintHex);
    }
}
