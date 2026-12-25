using System.Diagnostics;
using System.Net;
using System.Net.Http.Headers;
using System.Net.Http.Json;
using System.Security.Cryptography;
using System.Text.Json;
using Microsoft.Extensions.Time.Testing;

namespace MasterPdfSync.Core.Tests;

/// <summary>GET /v1/changes on the real server, over TLS on the loopback address.</summary>
public sealed class ChangesApiTests : IAsyncLifetime
{
    private static readonly TimeSpan Soon = TimeSpan.FromSeconds(5);

    private readonly TempState _temp = new();
    private readonly FakeTimeProvider _clock = new();
    private readonly CertificateStore _certificates;
    private readonly DeviceStore _devices;
    private readonly SyncServices _services;
    private readonly SyncServer _server;
    private readonly PairedDevice _device;
    private readonly string _token;
    private HttpClient _client = null!;

    public ChangesApiTests()
    {
        _certificates = new CertificateStore(_temp.Paths);
        _devices = new DeviceStore(_temp.Paths);
        (_device, _token) = _devices.Add("Pixel");
        _services = new SyncServices(_devices, new PairingService(_devices, TimeProvider.System),
            new FileStore(_temp.Paths, new FileRegistry(_temp.Paths), _devices.IsPaired), "TEST-PC")
        {
            Changes = new ChangeFeed(_clock),
        };
        _server = new SyncServer(_services, _certificates, IPAddress.Loopback);
    }

    private ChangeFeed Feed => _services.Changes;

    public async Task InitializeAsync()
    {
        var port = await _server.StartAsync(CancellationToken.None);
        var fingerprint = _certificates.FingerprintHex;
        _client = new HttpClient(new HttpClientHandler
        {
            ServerCertificateCustomValidationCallback = (_, certificate, _, _) =>
                Convert.ToHexStringLower(SHA256.HashData(certificate!.RawData)) == fingerprint,
        })
        {
            BaseAddress = new Uri($"https://127.0.0.1:{port}"),
        };
        _client.DefaultRequestHeaders.Authorization = new AuthenticationHeaderValue("Bearer", _token);
    }

    public async Task DisposeAsync()
    {
        _client.Dispose();
        await _server.StopAsync();
        _certificates.Dispose();
        _temp.Dispose();
    }

    private async Task<long> Ask(string query)
    {
        var response = await _client.GetAsync("/v1/changes" + query);
        Assert.Equal(HttpStatusCode.OK, response.StatusCode);
        return (await response.Content.ReadFromJsonAsync<JsonElement>()).GetProperty("version").GetInt64();
    }

    // Returns once the server holds the request.
    private async Task<Task<HttpResponseMessage>> StartWaiting()
    {
        var before = Feed.Waiting;
        var waiting = _client.GetAsync($"/v1/changes?since={Feed.Version}");
        var watch = Stopwatch.StartNew();
        while (Feed.Waiting == before)
        {
            Assert.True(watch.Elapsed < Soon, "The request never reached the server.");
            await Task.Delay(10);
        }
        return waiting;
    }

    [Theory]
    [InlineData("")]
    [InlineData("?since=")]
    [InlineData("?since=1")]
    [InlineData("?since=-5")]
    [InlineData("?since=abc")]
    [InlineData("?since=99999999999999999999999")]
    public async Task MissingOrOtherVersion_AnsweredAtOnce(string query) =>
        Assert.Equal(Feed.Version, await Ask(query).WaitAsync(Soon));

    [Fact]
    public async Task CurrentVersion_AnsweredWhenItChanges()
    {
        var waiting = await StartWaiting();
        Assert.False(waiting.IsCompleted);

        Feed.Bump();

        var response = await waiting.WaitAsync(Soon);
        Assert.Equal(HttpStatusCode.OK, response.StatusCode);
        Assert.Equal(Feed.Version,
            (await response.Content.ReadFromJsonAsync<JsonElement>()).GetProperty("version").GetInt64());
    }

    [Fact]
    public async Task CurrentVersion_AnsweredAfter25SecondsWithoutAChange()
    {
        var before = Feed.Version;
        var waiting = await StartWaiting();

        _clock.Advance(TimeSpan.FromSeconds(25));

        Assert.Equal(HttpStatusCode.OK, (await waiting.WaitAsync(Soon)).StatusCode);
        Assert.Equal(before, Feed.Version);
    }

    [Fact]
    public async Task BadToken_401()
    {
        _client.DefaultRequestHeaders.Authorization = new AuthenticationHeaderValue("Bearer", "wrong");

        Assert.Equal(HttpStatusCode.Unauthorized,
            (await _client.GetAsync($"/v1/changes?since={Feed.Version}").WaitAsync(Soon)).StatusCode);
    }

    [Fact]
    public async Task RevokedWhileWaiting_401WithinASecond()
    {
        var waiting = await StartWaiting();
        var watch = Stopwatch.StartNew();

        _devices.Remove(_device.DeviceId);

        Assert.Equal(HttpStatusCode.Unauthorized, (await waiting.WaitAsync(Soon)).StatusCode);
        Assert.InRange(watch.Elapsed, TimeSpan.Zero, TimeSpan.FromSeconds(1));
    }

    [Fact]
    public async Task Stop_EndsWaitingRequestsAtOnce()
    {
        var waiting = await StartWaiting();
        var watch = Stopwatch.StartNew();

        await _server.StopAsync();

        // Well before the three seconds after which the server cuts requests off.
        Assert.InRange(watch.Elapsed, TimeSpan.Zero, TimeSpan.FromSeconds(2));
        Assert.Equal(HttpStatusCode.OK, (await waiting.WaitAsync(Soon)).StatusCode);
    }

    [Fact]
    public async Task ThirdWaitingRequest_EndsTheOldest()
    {
        var first = await StartWaiting();
        var second = await StartWaiting();

        _ = _client.GetAsync($"/v1/changes?since={Feed.Version}");

        Assert.Equal(HttpStatusCode.OK, (await first.WaitAsync(Soon)).StatusCode);
        Assert.False(second.IsCompleted);
        Assert.Equal(2, Feed.Waiting);
    }

    [Fact]
    public async Task PhoneThatHangsUp_IsNoLongerWaiting()
    {
        using var hangUp = new CancellationTokenSource();
        var waiting = _client.GetAsync($"/v1/changes?since={Feed.Version}", hangUp.Token);
        while (Feed.Waiting == 0) await Task.Delay(10);

        await hangUp.CancelAsync();
        await Assert.ThrowsAnyAsync<OperationCanceledException>(() => waiting);

        var watch = Stopwatch.StartNew();
        while (Feed.Waiting > 0)
        {
            Assert.True(watch.Elapsed < Soon, "The server still holds the request.");
            await Task.Delay(10);
        }
    }

    [Fact]
    public async Task Waiting_IsNotASync()
    {
        await Ask("");

        Assert.Null(Assert.Single(_devices.All()).LastSeen);
    }
}
