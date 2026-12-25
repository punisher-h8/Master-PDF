using System.Buffers.Text;
using System.Net;
using System.Net.Http.Headers;
using System.Net.Http.Json;
using System.Security.Cryptography;
using System.Text.Json;
using MasterPdfSync.Core;

namespace MasterPdfSync.Core.Tests;

/// <summary>The real server, over TLS on the loopback address.</summary>
public sealed class SyncServerTests : IAsyncLifetime
{
    private readonly TempState _temp = new();
    private readonly CertificateStore _certificates;
    private readonly PairingService _pairing;
    private readonly SyncServices _services;
    private readonly SyncServer _server;
    private readonly System.Collections.Concurrent.ConcurrentQueue<(string, string)> _sent = [];
    private readonly System.Collections.Concurrent.ConcurrentQueue<string> _reached = [];
    private HttpClient _client = null!;

    public SyncServerTests()
    {
        _certificates = new CertificateStore(_temp.Paths);
        var devices = new DeviceStore(_temp.Paths);
        _pairing = new PairingService(devices, TimeProvider.System);
        _services = new SyncServices(devices, _pairing, new FileStore(_temp.Paths, new FileRegistry(_temp.Paths), devices.IsPaired), "TEST-PC")
        {
            Sent = (device, entry) => _sent.Enqueue((device.Name, entry.RelativePath)),
            Reached = address => _reached.Enqueue(address.ToString()),
        };
        _server = new SyncServer(_services, _certificates, IPAddress.Loopback);
    }

    public async Task InitializeAsync() => _client = Client(await _server.StartAsync(CancellationToken.None));

    public async Task DisposeAsync()
    {
        _client.Dispose();
        await _server.StopAsync();
        _certificates.Dispose();
        _temp.Dispose();
    }

    // Trusts nothing but the pinned certificate, as the phone does.
    private HttpClient Client(int port)
    {
        var fingerprint = _certificates.FingerprintHex;
        var handler = new HttpClientHandler
        {
            ServerCertificateCustomValidationCallback = (_, certificate, _, _) =>
                certificate is not null && Convert.ToHexStringLower(SHA256.HashData(certificate.RawData)) == fingerprint,
        };
        return new HttpClient(handler) { BaseAddress = new Uri($"https://127.0.0.1:{port}") };
    }

    private async Task SignIn()
    {
        var response = await _client.PostAsJsonAsync("/v1/pair", new { code = _pairing.NewCode(), deviceName = "Pixel" });
        var token = (await response.Content.ReadFromJsonAsync<JsonElement>()).GetProperty("token").GetString();
        _client.DefaultRequestHeaders.Authorization = new AuthenticationHeaderValue("Bearer", token);
    }

    private static HttpRequestMessage Put(HttpContent content, string sha)
    {
        var request = new HttpRequestMessage(HttpMethod.Put, "/v1/files/pdf/item-1") { Content = content };
        request.Headers.Add("X-Title", Base64Url.EncodeToString("big"u8));
        request.Headers.Add("X-Sha256", sha);
        return request;
    }

    [Fact]
    public async Task Status_WithoutToken_401()
    {
        Assert.Equal(HttpStatusCode.Unauthorized, (await _client.GetAsync("/v1/status")).StatusCode);
    }

    [Theory]
    [InlineData(false)]
    [InlineData(true)]
    public async Task Put_LargerThanKestrelDefault_Saved(bool chunked)
    {
        await SignIn();
        var bytes = RandomNumberGenerator.GetBytes(31 * 1024 * 1024);
        var request = Put(new ByteArrayContent(bytes), Convert.ToHexStringLower(SHA256.HashData(bytes)));
        request.Headers.TransferEncodingChunked = chunked;

        var response = await _client.SendAsync(request);

        Assert.Equal(HttpStatusCode.OK, response.StatusCode);
        Assert.Equal(bytes, File.ReadAllBytes(Path.Combine(_temp.Paths.FilesDir, "big.pdf")));
    }

    [Fact]
    public async Task Put_DeclaredOver500MB_413()
    {
        await SignIn();
        var request = Put(new ByteArrayContent([1]), new string('0', 64));
        request.Content!.Headers.ContentLength = 500L * 1024 * 1024 + 1;
        request.Headers.ExpectContinue = true; // The answer comes before any of the body is sent.

        var response = await _client.SendAsync(request);

        Assert.Equal(HttpStatusCode.RequestEntityTooLarge, response.StatusCode);
    }

    [Theory]
    [InlineData(false)]
    [InlineData(true)]
    public async Task Pair_OversizedBody_413(bool chunked)
    {
        var request = new HttpRequestMessage(HttpMethod.Post, "/v1/pair")
        {
            Content = JsonContent.Create(new { code = "abc", deviceName = new string('a', 17 * 1024) }),
        };
        request.Headers.TransferEncodingChunked = chunked;

        var response = await _client.SendAsync(request);

        Assert.Equal(HttpStatusCode.RequestEntityTooLarge, response.StatusCode);
    }

    [Fact]
    public async Task Start_WhenThePortIsTaken_UsesAnotherInRange()
    {
        var second = new SyncServer(_services, _certificates, IPAddress.Loopback);
        try
        {
            var port = await second.StartAsync(CancellationToken.None);

            Assert.InRange(port, 53317, 53327);
            Assert.NotEqual(_client.BaseAddress!.Port, port);
            using var client = Client(port);
            Assert.Equal(HttpStatusCode.Unauthorized, (await client.GetAsync("/v1/status")).StatusCode);
        }
        finally
        {
            await second.StopAsync();
        }
    }

    [Fact]
    public async Task Stop_ClosesThePort_AndCanStartAgain()
    {
        await _server.StopAsync();
        await Assert.ThrowsAsync<HttpRequestException>(() => _client.GetAsync("/v1/status"));

        using var client = Client(await _server.StartAsync(CancellationToken.None));

        Assert.Equal(HttpStatusCode.Unauthorized, (await client.GetAsync("/v1/status")).StatusCode);
    }

    [Fact]
    public async Task PcFile_IsListedAndDownloaded()
    {
        await SignIn();
        var bytes = RandomNumberGenerator.GetBytes(200_000);
        Directory.CreateDirectory(_temp.Paths.FilesDir);
        File.WriteAllBytes(Path.Combine(_temp.Paths.FilesDir, "from pc.pdf"), bytes);

        var listed = Assert.Single((await _client.GetFromJsonAsync<JsonElement>("/v1/files?origin=pc")).EnumerateArray());
        var downloaded = await _client.GetByteArrayAsync($"/v1/files/{listed.GetProperty("fileId").GetString()}/content");

        Assert.Equal("from pc.pdf", listed.GetProperty("name").GetString());
        Assert.Equal(Convert.ToHexStringLower(SHA256.HashData(bytes)), listed.GetProperty("sha256").GetString());
        Assert.Equal(bytes, downloaded);
    }

    [Fact]
    public async Task CompletedDownload_IsReportedAsSent_AndAnAbandonedOneIsNot()
    {
        await SignIn();
        Directory.CreateDirectory(_temp.Paths.FilesDir);
        File.WriteAllBytes(Path.Combine(_temp.Paths.FilesDir, "big.pdf"), RandomNumberGenerator.GetBytes(60_000_000));
        var listed = Assert.Single((await _client.GetFromJsonAsync<JsonElement>("/v1/files?origin=pc")).EnumerateArray());
        var path = $"/v1/files/{listed.GetProperty("fileId").GetString()}/content";

        using (var abandoned = await _client.GetAsync(path, HttpCompletionOption.ResponseHeadersRead))
        {
            Assert.Equal(60_000_000, abandoned.Content.Headers.ContentLength);
            await (await abandoned.Content.ReadAsStreamAsync()).ReadExactlyAsync(new byte[1000]);
        }
        await Task.Delay(300);
        Assert.Empty(_sent);

        Assert.Equal(60_000_000, (await _client.GetByteArrayAsync(path)).Length);
        for (var i = 0; i < 100 && _sent.IsEmpty; i++) await Task.Delay(20);
        Assert.Equal([("Pixel", "big.pdf")], _sent);
        await _client.GetAsync("/v1/files/nope/content");
        Assert.Single(_sent);
    }

    [Fact]
    public async Task AddressAPairedPhoneUsed_IsReported()
    {
        await _client.GetAsync("/v1/status"); // Without a token, anyone could be asking.
        Assert.Empty(_reached);

        await SignIn();
        await _client.GetAsync("/v1/status");

        Assert.Equal($"127.0.0.1:{_client.BaseAddress!.Port}", Assert.Single(_reached));
    }

    [Fact]
    public async Task StartAndStop_FromManyThreadsAtOnce_RunOneServer()
    {
        const int Callers = 8;
        await _server.StopAsync();
        using var barrier = new Barrier(Callers);
        Task[] AtOnce(Func<Task> call) => Enumerable.Range(0, Callers).Select(_ => Task.Factory.StartNew(() =>
        {
            barrier.SignalAndWait();
            return call();
        }, TaskCreationOptions.LongRunning).Unwrap()).ToArray();
        var ports = new System.Collections.Concurrent.ConcurrentBag<int>();

        var starts = AtOnce(async () => ports.Add(await _server.StartAsync(CancellationToken.None)));
        await Task.WhenAll(starts).ContinueWith(_ => { });

        var port = Assert.Single(ports);
        Assert.All(starts.Where(t => t.IsFaulted), t => Assert.IsType<InvalidOperationException>(t.Exception!.InnerException));
        await Task.WhenAll(AtOnce(_server.StopAsync));
        using var client = Client(port);
        await Assert.ThrowsAsync<HttpRequestException>(() => client.GetAsync("/v1/status"));
    }

    [Fact]
    public async Task Stop_DuringAStalledUpload_ReturnsQuicklyAndLeavesNothing()
    {
        await SignIn();
        var stopped = new TaskCompletionSource();
        var request = Put(new StalledContent(stopped.Task), new string('0', 64));
        var upload = _client.SendAsync(request);
        var arriving = System.Diagnostics.Stopwatch.StartNew();
        while (!Directory.Exists(_temp.Paths.FilesDir) || Directory.GetFiles(_temp.Paths.FilesDir).Length == 0)
        {
            Assert.True(arriving.Elapsed < TimeSpan.FromSeconds(10), "The upload never reached the server.");
            await Task.Delay(20);
        }
        var watch = System.Diagnostics.Stopwatch.StartNew();

        await _server.StopAsync();
        stopped.SetResult();

        Assert.InRange(watch.Elapsed, TimeSpan.Zero, TimeSpan.FromSeconds(10));
        await Assert.ThrowsAnyAsync<Exception>(() => upload);
        // The request handler may still be unwinding when the server has stopped.
        for (var i = 0; i < 100 && Directory.GetFiles(_temp.Paths.FilesDir).Length > 0; i++) await Task.Delay(20);
        Assert.Empty(Directory.GetFiles(_temp.Paths.FilesDir));
    }

    // Sends a little and then nothing until released, by when the connection should be gone.
    private sealed class StalledContent(Task release) : HttpContent
    {
        protected override Task SerializeToStreamAsync(Stream stream, TransportContext? context) =>
            SerializeToStreamAsync(stream, context, CancellationToken.None);

        protected override async Task SerializeToStreamAsync(Stream stream, TransportContext? context,
            CancellationToken cancellationToken)
        {
            await stream.WriteAsync(new byte[1000], cancellationToken);
            await stream.FlushAsync(cancellationToken);
            await release.WaitAsync(cancellationToken);
            throw new IOException("The rest of the body never comes.");
        }

        protected override bool TryComputeLength(out long length)
        {
            length = 100_000;
            return true;
        }
    }

    [Theory]
    [InlineData("10.1.2.3", true)]
    [InlineData("172.16.0.1", true)]
    [InlineData("172.31.255.255", true)]
    [InlineData("192.168.1.5", true)]
    [InlineData("172.15.0.1", false)]
    [InlineData("172.32.0.1", false)]
    [InlineData("169.254.1.1", false)]
    [InlineData("127.0.0.1", false)]
    [InlineData("8.8.8.8", false)]
    public void IsPrivate(string address, bool expected) =>
        Assert.Equal(expected, SyncServer.IsPrivate(IPAddress.Parse(address)));

    [Theory]
    [InlineData("Hyper-V Virtual Ethernet Adapter", true)]
    [InlineData("VMware Network Adapter VMnet8", true)]
    [InlineData("VirtualBox Host-Only Ethernet Adapter", true)]
    [InlineData("vEthernet (WSL)", true)]
    [InlineData("Intel(R) Wi-Fi 6 AX201 160MHz", false)]
    public void IsVirtualAdapter(string description, bool expected) =>
        Assert.Equal(expected, SyncServer.IsVirtualAdapter(description));

    [Fact]
    public void LocalIPv4_ReturnsOnlyPrivateAddresses() =>
        Assert.All(SyncServer.LocalIPv4(), a => Assert.True(SyncServer.IsPrivate(IPAddress.Parse(a))));

    [Fact]
    public void MdnsProfile_NamesTheMachineAndCarriesTheShortFingerprint()
    {
        var profile = MdnsAdvertiser.CreateProfile(53318, "0123456789abcdef0123456789abcdef");

        Assert.Equal(Environment.MachineName, profile.InstanceName.ToString());
        Assert.Equal("_masterpdfsync._tcp", profile.ServiceName.ToString());
        var text = profile.Resources.OfType<Makaretu.Dns.TXTRecord>().Single().Strings;
        Assert.Contains("fp=0123456789abcdef", text);
        Assert.Equal(53318, profile.Resources.OfType<Makaretu.Dns.SRVRecord>().Single().Port);
    }
}
