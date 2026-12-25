using System.Buffers.Text;
using System.Net;
using System.Net.Http.Headers;
using System.Net.Http.Json;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using MasterPdfSync.Core;
using Microsoft.AspNetCore.Builder;
using Microsoft.AspNetCore.Http;
using Microsoft.AspNetCore.TestHost;

namespace MasterPdfSync.Core.Tests;

public sealed class SyncApiTests : IAsyncLifetime
{
    private const string Title = "تقرير";
    private static readonly byte[] Content = Encoding.UTF8.GetBytes("%PDF-1.7 from the phone");

    private readonly TempState _temp = new();
    private readonly DeviceStore _devices;
    private readonly PairingService _pairing;
    private readonly SyncServices _services;
    private WebApplication _app = null!;
    private HttpClient _client = null!;

    // Lets a test stand in for a request body that the real server cuts off.
    private Stream? _requestBody;

    // Where the requests come from. The test server itself gives none.
    private IPAddress? _remoteAddress;

    public SyncApiTests()
    {
        _devices = new DeviceStore(_temp.Paths);
        _pairing = new PairingService(_devices, TimeProvider.System);
        var files = new FileStore(_temp.Paths, new FileRegistry(_temp.Paths), _devices.IsPaired);
        _services = new SyncServices(_devices, _pairing, files, "TEST-PC");
    }

    public async Task InitializeAsync()
    {
        var builder = WebApplication.CreateSlimBuilder();
        builder.WebHost.UseTestServer();
        _app = builder.Build();
        _app.Use((context, next) =>
        {
            if (_requestBody is not null) context.Request.Body = _requestBody;
            if (_remoteAddress is not null) context.Connection.RemoteIpAddress = _remoteAddress;
            return next(context);
        });
        SyncServer.MapEndpoints(_app, _services);
        await _app.StartAsync();
        _client = _app.GetTestClient();
    }

    public async Task DisposeAsync()
    {
        await _app.DisposeAsync();
        _temp.Dispose();
    }

    private static string Sha(byte[] data) => Convert.ToHexStringLower(SHA256.HashData(data));

    private static string Encoded(string text) => Base64Url.EncodeToString(Encoding.UTF8.GetBytes(text));

    private static HttpRequestMessage Put(string path = "/v1/files/pdf/item-1", string? title = null,
        string? sha = null, byte[]? body = null)
    {
        var request = new HttpRequestMessage(HttpMethod.Put, path) { Content = new ByteArrayContent(body ?? Content) };
        title ??= Encoded(Title);
        sha ??= Sha(body ?? Content);
        if (title.Length > 0) request.Headers.Add("X-Title", title);
        if (sha.Length > 0) request.Headers.Add("X-Sha256", sha);
        return request;
    }

    private async Task<JsonElement> Pair(string deviceName = "Pixel")
    {
        var response = await _client.PostAsJsonAsync("/v1/pair", new { code = _pairing.NewCode(), deviceName });
        Assert.Equal(HttpStatusCode.OK, response.StatusCode);
        return await response.Content.ReadFromJsonAsync<JsonElement>();
    }

    private async Task SignIn()
    {
        var token = (await Pair()).GetProperty("token").GetString();
        _client.DefaultRequestHeaders.Authorization = new AuthenticationHeaderValue("Bearer", token);
    }

    private static async Task AssertResult(HttpStatusCode status, string result, HttpResponseMessage response)
    {
        Assert.Equal(status, response.StatusCode);
        var json = await response.Content.ReadFromJsonAsync<JsonElement>();
        Assert.Equal(result, json.GetProperty("result").GetString());
    }

    private string WritePcFile(string name, string content)
    {
        Directory.CreateDirectory(_temp.Paths.FilesDir);
        var path = Path.Combine(_temp.Paths.FilesDir, name);
        File.WriteAllText(path, content);
        return path;
    }

    private async Task<JsonElement> ListPcFiles() =>
        await _client.GetFromJsonAsync<JsonElement>("/v1/files?origin=pc");

    [Theory]
    [InlineData("8.8.8.8")]
    [InlineData("172.32.0.1")]
    [InlineData("100.64.0.1")]
    [InlineData("::ffff:8.8.8.8")]
    [InlineData("2001:4860:4860::8888")]
    public async Task RequestFromOutsideTheLan_403_BeforeAnythingElse(string address)
    {
        await SignIn();
        _remoteAddress = IPAddress.Parse(address);
        var code = _pairing.NewCode();

        Assert.Equal(HttpStatusCode.Forbidden, (await _client.GetAsync("/v1/status")).StatusCode);
        Assert.Equal(HttpStatusCode.Forbidden, (await _client.SendAsync(Put())).StatusCode);
        Assert.Equal(HttpStatusCode.Forbidden, (await _client.GetAsync("/no-such-path")).StatusCode);
        Assert.Equal(HttpStatusCode.Forbidden,
            (await _client.PostAsJsonAsync("/v1/pair", new { code, deviceName = "Pixel" })).StatusCode);

        Assert.Single(_devices.All());
        Assert.False(Directory.Exists(_temp.Paths.FilesDir));
        // The code was not used up.
        _remoteAddress = IPAddress.Parse("192.168.1.20");
        Assert.Equal(HttpStatusCode.OK,
            (await _client.PostAsJsonAsync("/v1/pair", new { code, deviceName = "Pixel" })).StatusCode);
    }

    [Theory]
    [InlineData("127.0.0.1")]
    [InlineData("::1")]
    [InlineData("10.1.2.3")]
    [InlineData("172.16.0.1")]
    [InlineData("192.168.1.20")]
    [InlineData("169.254.7.7")]
    [InlineData("::ffff:192.168.1.20")]
    [InlineData("fe80::1")]
    [InlineData("fd12:3456::1")]
    public async Task RequestFromTheLan_IsAnswered(string address)
    {
        await SignIn();
        _remoteAddress = IPAddress.Parse(address);

        Assert.Equal(HttpStatusCode.OK, (await _client.GetAsync("/v1/status")).StatusCode);
    }

    [Theory]
    [InlineData(null)]
    [InlineData("Bearer wrong-token")]
    [InlineData("Bearer ")]
    [InlineData("Basic wrong-token")]
    [InlineData("Bearer " + "very-long-very-long-very-long-very-long-very-long-very-long-very-long-very-long-very-long-very-long-very-long-very-long-very-long")]
    public async Task AllEndpoints_WithoutToken_401(string? authorization)
    {
        await Pair();
        if (authorization is not null) _client.DefaultRequestHeaders.TryAddWithoutValidation("Authorization", authorization);

        HttpRequestMessage[] requests =
        [
            new(HttpMethod.Get, "/v1/status"),
            new(HttpMethod.Get, "/v1/files?origin=pc"),
            new(HttpMethod.Get, "/v1/changes"),
            Put(),
            new(HttpMethod.Get, "/v1/files/abc/content"),
            new(HttpMethod.Delete, "/v1/pair"),
        ];
        foreach (var request in requests)
            Assert.Equal(HttpStatusCode.Unauthorized, (await _client.SendAsync(request)).StatusCode);

        Assert.False(Directory.Exists(_temp.Paths.FilesDir));
        Assert.Single(_devices.All());
    }

    [Fact]
    public async Task Pair_ThenStatus_200()
    {
        var paired = await Pair();
        var device = Assert.Single(_devices.All());
        Assert.Equal(device.DeviceId, paired.GetProperty("deviceId").GetString());
        Assert.Equal("TEST-PC", paired.GetProperty("pcName").GetString());
        Assert.Null(device.LastSeen);
        _client.DefaultRequestHeaders.Authorization =
            new AuthenticationHeaderValue("Bearer", paired.GetProperty("token").GetString());

        var status = await _client.GetFromJsonAsync<JsonElement>("/v1/status");

        Assert.Equal("TEST-PC", status.GetProperty("pcName").GetString());
        Assert.Equal("1.2.0", status.GetProperty("version").GetString());
        Assert.NotNull(Assert.Single(_devices.All()).LastSeen);
    }

    [Theory]
    [InlineData("wrong")]
    [InlineData("oversized")]
    public async Task Pair_BadCode_403(string code)
    {
        _pairing.NewCode();
        if (code == "oversized") code = new string('a', 10_000);

        var response = await _client.PostAsJsonAsync("/v1/pair", new { code, deviceName = "Pixel" });

        Assert.Equal(HttpStatusCode.Forbidden, response.StatusCode);
        Assert.Empty(_devices.All());
    }

    [Theory]
    [InlineData("")]
    [InlineData("not json")]
    [InlineData("null")]
    [InlineData("[]")]
    [InlineData("{}")]
    [InlineData("""{"code":""}""")]
    [InlineData("""{"code":5}""")]
    [InlineData("""{"code":"\ud800"}""")]
    [InlineData("""{"code":"abc","deviceName":"\ud800"}""")]
    public async Task Pair_MalformedBody_400(string body)
    {
        _pairing.NewCode();

        var response = await _client.PostAsync("/v1/pair", new StringContent(body, Encoding.UTF8, "application/json"));

        Assert.Equal(HttpStatusCode.BadRequest, response.StatusCode);
    }

    [Theory]
    [InlineData(null, "Phone")]
    [InlineData("   ", "Phone")]
    [InlineData("  My phone ", "My phone")]
    [InlineData("0123456789012345678901234567890123456789012345678901234567890123456789",
        "0123456789012345678901234567890123456789012345678901234567890123")]
    [InlineData("012345678901234567890123456789012345678901234567890123456789012\U0001F4F1",
        "012345678901234567890123456789012345678901234567890123456789012")]
    public async Task Pair_DeviceName_IsTrimmedCappedAndDefaulted(string? sent, string saved)
    {
        var response = await _client.PostAsJsonAsync("/v1/pair", new { code = _pairing.NewCode(), deviceName = sent });

        Assert.Equal(HttpStatusCode.OK, response.StatusCode);
        Assert.Equal(saved, Assert.Single(_devices.All()).Name);
    }

    [Fact]
    public async Task Put_ThenListDoesNotIncludeIt()
    {
        await SignIn();

        await AssertResult(HttpStatusCode.OK, "saved", await _client.SendAsync(Put()));
        await AssertResult(HttpStatusCode.OK, "unchanged", await _client.SendAsync(Put()));

        Assert.Equal(Content, File.ReadAllBytes(Path.Combine(_temp.Paths.FilesDir, "تقرير.pdf")));
        Assert.Empty((await ListPcFiles()).EnumerateArray());
    }

    [Fact]
    public async Task Put_Image_SavedUnderImages()
    {
        await SignIn();

        var response = await _client.SendAsync(Put("/v1/files/image/item-2", Encoded("photo.png")));

        await AssertResult(HttpStatusCode.OK, "saved", response);
        Assert.True(File.Exists(Path.Combine(_temp.Paths.ImagesDir, "photo.png")));
    }

    [Fact]
    public async Task Put_WrongHash_422()
    {
        await SignIn();

        var response = await _client.SendAsync(Put(sha: Sha([1, 2, 3])));

        Assert.Equal(HttpStatusCode.UnprocessableEntity, response.StatusCode);
        Assert.Empty(Directory.GetFiles(_temp.Paths.FilesDir));
    }

    [Theory]
    [InlineData("/v1/files/video/item-1", null, null)]
    [InlineData("/v1/files/0/item-1", null, null)]
    [InlineData("/v1/files/pdf/item-1", "", null)]
    [InlineData("/v1/files/pdf/item-1", "!!!", null)]
    [InlineData("/v1/files/pdf/item-1", "_w", null)] // The byte 0xFF, which is not UTF-8.
    [InlineData("/v1/files/pdf/item-1", null, "")]
    [InlineData("/v1/files/pdf/item-1", null, "abc123")]
    [InlineData("/v1/files/pdf/item-1", null, "zz00000000000000000000000000000000000000000000000000000000000000")]
    public async Task Put_InvalidRequest_400(string path, string? title, string? sha)
    {
        await SignIn();

        var response = await _client.SendAsync(Put(path, title, sha));

        Assert.Equal(HttpStatusCode.BadRequest, response.StatusCode);
        Assert.False(Directory.Exists(_temp.Paths.FilesDir));
    }

    [Theory]
    [InlineData(200, HttpStatusCode.OK)]
    [InlineData(201, HttpStatusCode.BadRequest)]
    public async Task Put_ItemKeyLength_IsLimited(int length, HttpStatusCode expected)
    {
        await SignIn();

        var response = await _client.SendAsync(Put("/v1/files/pdf/" + new string('k', length)));

        Assert.Equal(expected, response.StatusCode);
    }

    [Fact]
    public async Task Put_TargetLocked_409()
    {
        await SignIn();
        await _client.SendAsync(Put());

        using var held = new FileStream(Path.Combine(_temp.Paths.FilesDir, "تقرير.pdf"), FileMode.Open,
            FileAccess.Read, FileShare.Read);

        await AssertResult(HttpStatusCode.Conflict, "busy", await _client.SendAsync(Put(body: [1, 2, 3])));
    }

    [Fact]
    public async Task Put_ServerCutsOffTheBody_413AndLeavesNothing()
    {
        await SignIn();
        _requestBody = new TooLargeStream();

        var response = await _client.SendAsync(Put());

        Assert.Equal(HttpStatusCode.RequestEntityTooLarge, response.StatusCode);
        Assert.Empty(Directory.GetFiles(_temp.Paths.FilesDir));
    }

    [Fact]
    public async Task Content_ReturnsPcFileBytes()
    {
        await SignIn();
        WritePcFile("from pc.pdf", "made on the pc");

        var listed = Assert.Single((await ListPcFiles()).EnumerateArray());
        Assert.Equal("from pc.pdf", listed.GetProperty("name").GetString());
        Assert.Equal(Sha(Encoding.UTF8.GetBytes("made on the pc")), listed.GetProperty("sha256").GetString());
        Assert.Equal(14, listed.GetProperty("size").GetInt64());
        var response = await _client.GetAsync($"/v1/files/{listed.GetProperty("fileId").GetString()}/content");

        Assert.Equal("application/pdf", response.Content.Headers.ContentType?.MediaType);
        Assert.Equal("made on the pc", await response.Content.ReadAsStringAsync());
    }

    [Fact]
    public async Task Content_UnknownId_404()
    {
        await SignIn();

        Assert.Equal(HttpStatusCode.NotFound, (await _client.GetAsync("/v1/files/nope/content")).StatusCode);
    }

    [Fact]
    public async Task Content_LockedFile_409()
    {
        await SignIn();
        var path = WritePcFile("from pc.pdf", "made on the pc");
        var id = (await ListPcFiles())[0].GetProperty("fileId").GetString();

        using var held = new FileStream(path, FileMode.Open, FileAccess.ReadWrite, FileShare.None);

        await AssertResult(HttpStatusCode.Conflict, "busy", await _client.GetAsync($"/v1/files/{id}/content"));
    }

    [Theory]
    [InlineData("/v1/files")]
    [InlineData("/v1/files?origin=phone")]
    public async Task List_WithoutPcOrigin_400(string path)
    {
        await SignIn();

        Assert.Equal(HttpStatusCode.BadRequest, (await _client.GetAsync(path)).StatusCode);
    }

    [Fact]
    public async Task FolderGone_503AndNoReplacement()
    {
        await SignIn();
        await _client.SendAsync(Put());
        Directory.Move(_temp.Paths.FilesDir, _temp.Paths.FilesDir + "-away");

        Assert.Equal(HttpStatusCode.ServiceUnavailable, (await _client.GetAsync("/v1/files?origin=pc")).StatusCode);
        Assert.Equal(HttpStatusCode.ServiceUnavailable, (await _client.SendAsync(Put(body: [1, 2]))).StatusCode);

        Assert.False(Directory.Exists(_temp.Paths.FilesDir));
    }

    [Fact]
    public async Task DeletePair_RevokesToken()
    {
        await Pair("other phone");
        await SignIn();

        Assert.Equal(HttpStatusCode.NoContent, (await _client.DeleteAsync("/v1/pair")).StatusCode);

        Assert.Equal(HttpStatusCode.Unauthorized, (await _client.GetAsync("/v1/status")).StatusCode);
        Assert.Equal("other phone", Assert.Single(_devices.All()).Name);
    }

    private sealed class TooLargeStream : MemoryStream
    {
        public override ValueTask<int> ReadAsync(Memory<byte> buffer, CancellationToken cancellationToken = default) =>
            throw new Microsoft.AspNetCore.Http.BadHttpRequestException("Request body too large.",
                StatusCodes.Status413PayloadTooLarge);
    }
}
