using System.Text.Json;
using MasterPdfSync.Core;
using Microsoft.Extensions.Time.Testing;

namespace MasterPdfSync.Core.Tests;

public sealed class PairingServiceTests : IDisposable
{
    private readonly TempState _temp = new();

    public void Dispose() => _temp.Dispose();

    private (PairingService, FakeTimeProvider) Make()
    {
        var clock = new FakeTimeProvider();
        return (new PairingService(new DeviceStore(_temp.Paths), clock), clock);
    }

    [Fact] public void Redeem_ValidCode_ReturnsTokenOnce() { var (svc, _) = Make(); var c = svc.NewCode(); Assert.NotNull(svc.Redeem(c, "Xiaomi")); Assert.Null(svc.Redeem(c, "Xiaomi")); }
    [Fact] public void Redeem_ExpiredAfter10Minutes() { var (svc, clock) = Make(); var c = svc.NewCode(); clock.Advance(TimeSpan.FromMinutes(10.1)); Assert.Null(svc.Redeem(c, "x")); }
    [Fact] public void NewCode_InvalidatesOld() { var (svc, _) = Make(); var a = svc.NewCode(); svc.NewCode(); Assert.Null(svc.Redeem(a, "x")); }

    [Fact]
    public void NewCode_Is16Base64UrlBytesValidFor10Minutes()
    {
        var (svc, clock) = Make();
        var code = svc.NewCode();
        Assert.Matches("^[A-Za-z0-9_-]{22}$", code);
        Assert.Equal(clock.GetUtcNow().AddMinutes(10), svc.CodeExpiresAt);
    }

    [Fact]
    public void Redeem_WrongCode_KeepsCurrentCodeUsable()
    {
        var (svc, _) = Make();
        Assert.Null(svc.Redeem("", "x"));
        var code = svc.NewCode();
        Assert.Null(svc.Redeem("wrong", "x"));
        Assert.NotNull(svc.Redeem(code, "x"));
    }

    [Fact]
    public void Redeem_RegistersTheDeviceWithItsToken()
    {
        var store = new DeviceStore(_temp.Paths);
        var svc = new PairingService(store, new FakeTimeProvider());
        var (device, token) = svc.Redeem(svc.NewCode(), "Xiaomi")!.Value;
        Assert.Equal("Xiaomi", device.Name);
        Assert.Equal(device, store.FindByToken(token));
    }

    [Fact]
    public void QrPayload_ToJson_UsesExactLowercaseKeys()
    {
        var json = new QrPayload(1, "PC", ["192.168.1.5"], 53317, "ab12", "code").ToJson();
        Assert.Equal("""{"v":1,"name":"PC","hosts":["192.168.1.5"],"port":53317,"fp":"ab12","code":"code"}""", json);
    }
}
