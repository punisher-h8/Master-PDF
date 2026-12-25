using System.Buffers.Text;
using System.Globalization;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Security.Cryptography.X509Certificates;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;
using Microsoft.AspNetCore.Builder;
using Microsoft.AspNetCore.Hosting;
using Microsoft.AspNetCore.Http;
using Microsoft.AspNetCore.Http.Features;
using Microsoft.Extensions.DependencyInjection;

namespace MasterPdfSync.Core;

/// <summary>What the endpoints work with.</summary>
public record SyncServices(DeviceStore Devices, PairingService Pairing, FileStore Files, string PcName)
{
    public ChangeFeed Changes { get; init; } = new(TimeProvider.System);

    /// <summary>Told when a phone has taken a PC file completely.</summary>
    public Action<PairedDevice, RegistryEntry>? Sent { get; init; }

    /// <summary>Told the address of this PC that a paired phone used.</summary>
    public Action<IPEndPoint>? Reached { get; init; }
}

/// <summary>None of the ports the server may use could be bound.</summary>
public class NoFreePortException(Exception cause) : IOException(cause.Message, cause);

/// <summary>The HTTPS API the phones talk to. Nothing about a request is logged.</summary>
public partial class SyncServer
{
    private const int FirstPort = 53317;
    private const int LastPort = 53327;
    private const long MaxPairBytes = 16 * 1024;
    private const int MaxDeviceNameLength = 64;
    private const int MaxItemKeyLength = 200;
    private const int MaxConnections = 64;
    private static readonly TimeSpan StopTimeout = TimeSpan.FromSeconds(3);

    private static readonly UTF8Encoding StrictUtf8 = new(false, throwOnInvalidBytes: true);

    private readonly SyncServices _services;
    private readonly CertificateStore _certificates;
    private readonly IPAddress _address;
    private readonly SemaphoreSlim _gate = new(1, 1); // Starting and stopping take turns.
    private WebApplication? _app;

    public SyncServer(SyncServices services, CertificateStore certificates)
        : this(services, certificates, IPAddress.Any)
    {
    }

    internal SyncServer(SyncServices services, CertificateStore certificates, IPAddress address)
    {
        _services = services;
        _certificates = certificates;
        _address = address;
    }

    /// <summary>Starts on the first port from 53317 to 53327 that can be bound, and returns it.</summary>
    public async Task<int> StartAsync(CancellationToken ct)
    {
        await _gate.WaitAsync(ct).ConfigureAwait(false);
        try
        {
            return await BindAsync(ct).ConfigureAwait(false);
        }
        finally
        {
            _gate.Release();
        }
    }

    // The caller holds the gate.
    private async Task<int> BindAsync(CancellationToken ct)
    {
        if (_app is not null) throw new InvalidOperationException("The server is already running.");
        var certificate = _certificates.LoadOrCreate();
        for (var port = FirstPort; ; port++)
        {
            var app = Build(port, certificate);
            try
            {
                await app.StartAsync(ct).ConfigureAwait(false);
                _app = app;
                return port;
            }
            catch (Exception e)
            {
                await app.DisposeAsync().ConfigureAwait(false);
                if (e is not (IOException or SocketException)) throw;
                if (port == LastPort) throw new NoFreePortException(e);
            }
        }
    }

    /// <summary>Stops the server, cutting off requests still running after a few seconds.</summary>
    public async Task StopAsync()
    {
        await _gate.WaitAsync().ConfigureAwait(false);
        try
        {
            if (_app is not { } app) return;
            _app = null;
            try
            {
                using var timeout = new CancellationTokenSource(StopTimeout);
                await app.StopAsync(timeout.Token).ConfigureAwait(false);
            }
            finally
            {
                await app.DisposeAsync().ConfigureAwait(false);
            }
        }
        finally
        {
            _gate.Release();
        }
    }

    public static void MapEndpoints(WebApplication app, SyncServices s)
    {
        // Comes before the endpoints, so nothing at all is read or done for a request from outside the LAN.
        app.Use((context, next) =>
        {
            if (IsLocal(context.Connection.RemoteIpAddress)) return next(context);
            context.Response.StatusCode = StatusCodes.Status403Forbidden;
            return Task.CompletedTask;
        });
        app.MapPost("/v1/pair", Handle(context => PairAsync(context, s)));
        app.MapGet("/v1/status", Authorized(s, (_, _) =>
            Task.FromResult(Results.Json(new { pcName = s.PcName, version = ProductVersion.Current }))));
        var stopping = app.Lifetime.ApplicationStopping;
        app.MapPut("/v1/files/{kind}/{itemKey}", Authorized(s, (context, device) =>
            UploadAsync(context, device, s.Files, stopping)));
        app.MapGet("/v1/files", Authorized(s, (context, _) => Task.FromResult(List(context, s.Files, stopping))));
        app.MapGet("/v1/files/{fileId}/content", Authorized(s, (context, device) =>
            Task.FromResult(Content((string)context.Request.RouteValues["fileId"]!, device, s))));
        app.MapGet("/v1/changes", Authorized(s, (context, device) => ChangesAsync(context, device, s, stopping),
            isSync: false));
        app.MapDelete("/v1/pair", Authorized(s, (_, device) =>
        {
            s.Devices.Remove(device.DeviceId);
            return Task.FromResult(Results.NoContent());
        }));
    }

    /// <summary>The LAN addresses a phone could reach this PC on.</summary>
    public static IReadOnlyList<string> LocalIPv4() => NetworkInterface.GetAllNetworkInterfaces()
        .Where(n => n.OperationalStatus == OperationalStatus.Up && !IsVirtualAdapter(n.Description))
        .SelectMany(n => n.GetIPProperties().UnicastAddresses)
        .Select(a => a.Address)
        .Where(IsPrivate)
        .Select(a => a.ToString())
        .Distinct()
        .ToList();

    /// <summary>Every address of this PC, also those of virtual adapters, as its own hotspot has one.</summary>
    internal static IReadOnlyCollection<IPAddress> AllAddresses() => NetworkInterface.GetAllNetworkInterfaces()
        .Where(n => n.OperationalStatus == OperationalStatus.Up)
        .SelectMany(n => n.GetIPProperties().UnicastAddresses)
        .Select(a => a.Address)
        .ToHashSet();

    // No address at all means the request did not come over a network.
    private static bool IsLocal(IPAddress? address)
    {
        if (address is null) return true;
        if (address.IsIPv4MappedToIPv6) address = address.MapToIPv4();
        return IPAddress.IsLoopback(address) || IsPrivate(address) || address.IsIPv6LinkLocal
            || address.IsIPv6UniqueLocal
            || (address.AddressFamily == AddressFamily.InterNetwork && address.GetAddressBytes() is [169, 254, ..]);
    }

    internal static bool IsPrivate(IPAddress address)
    {
        if (address.AddressFamily != AddressFamily.InterNetwork) return false;
        var b = address.GetAddressBytes();
        return b[0] == 10 || (b[0] == 172 && b[1] is >= 16 and <= 31) || (b[0] == 192 && b[1] == 168);
    }

    internal static bool IsVirtualAdapter(string description) => VirtualAdapter().IsMatch(description);

    [GeneratedRegex("Virtual|Hyper-V|VMware|VirtualBox|vEthernet", RegexOptions.IgnoreCase)]
    private static partial Regex VirtualAdapter();

    private WebApplication Build(int port, X509Certificate2 certificate)
    {
        // The empty builder adds no logging and reads no configuration that could open other endpoints.
        var builder = WebApplication.CreateEmptyBuilder(new WebApplicationOptions());
        builder.WebHost.UseKestrelCore()
            .ConfigureKestrel(kestrel =>
            {
                kestrel.Limits.MaxConcurrentConnections = MaxConnections;
                kestrel.Listen(_address, port, listen => listen.UseHttps(certificate));
            });
        builder.Services.AddRoutingCore();
        var app = builder.Build();
        MapEndpoints(app, _services);
        return app;
    }

    // The server reports a body it cuts off, or cannot parse, by throwing while it is read.
    private static RequestDelegate Handle(Func<HttpContext, Task<IResult>> handler) => async context =>
    {
        IResult result;
        try
        {
            result = await handler(context).ConfigureAwait(false);
        }
        catch (BadHttpRequestException e)
        {
            result = Results.StatusCode(e.StatusCode);
        }
        catch (Exception e) when (e is SyncFolderMissingException
            || (e is OperationCanceledException && !context.RequestAborted.IsCancellationRequested))
        {
            // The folder is away, or the server stops while files are being read. The phone tries again later.
            result = Results.StatusCode(StatusCodes.Status503ServiceUnavailable);
        }
        await result.ExecuteAsync(context).ConfigureAwait(false);
    };

    private static RequestDelegate Authorized(SyncServices s,
        Func<HttpContext, PairedDevice, Task<IResult>> handler, bool isSync = true) => Handle(context =>
    {
        const string scheme = "Bearer ";
        var header = context.Request.Headers.Authorization.ToString();
        var device = header.StartsWith(scheme, StringComparison.OrdinalIgnoreCase)
            ? s.Devices.FindByToken(header[scheme.Length..])
            : null;
        if (device is null) return Task.FromResult(Results.Unauthorized());
        if (isSync) s.Devices.Touch(device.DeviceId);
        if (context.Connection.LocalIpAddress is { } address)
            s.Reached?.Invoke(new IPEndPoint(address.IsIPv4MappedToIPv6 ? address.MapToIPv4() : address,
                context.Connection.LocalPort));
        return handler(context, device);
    });

    private record PairRequest(string? Code, string? DeviceName);

    private static async Task<IResult> PairAsync(HttpContext context, SyncServices s)
    {
        LimitBody(context, MaxPairBytes);
        PairRequest? request;
        try
        {
            request = await JsonSerializer.DeserializeAsync<PairRequest>(context.Request.Body,
                JsonSerializerOptions.Web, context.RequestAborted).ConfigureAwait(false);
        }
        catch (JsonException)
        {
            return Results.BadRequest();
        }
        if (string.IsNullOrEmpty(request?.Code)) return Results.BadRequest();

        if (s.Pairing.Redeem(request.Code, DeviceName(request.DeviceName)) is not var (device, token))
            return Results.StatusCode(StatusCodes.Status403Forbidden);
        return Results.Json(new { deviceId = device.DeviceId, token, pcName = s.PcName });
    }

    private static string DeviceName(string? sent)
    {
        var name = sent?.Trim() ?? "";
        if (name.Length > MaxDeviceNameLength)
        {
            // Never cut a surrogate pair in half.
            var length = char.IsHighSurrogate(name[MaxDeviceNameLength - 1])
                ? MaxDeviceNameLength - 1
                : MaxDeviceNameLength;
            name = name[..length].TrimEnd();
        }
        return name.Length == 0 ? "Phone" : name;
    }

    private static async Task<IResult> UploadAsync(HttpContext context, PairedDevice device, FileStore files,
        CancellationToken stopping)
    {
        var request = context.Request;
        ItemKind? kind = request.RouteValues["kind"] switch
        {
            "pdf" => ItemKind.Pdf,
            "image" => ItemKind.Image,
            _ => null,
        };
        var title = DecodeTitle(request.Headers["X-Title"].ToString());
        var sha = request.Headers["X-Sha256"].ToString();
        var itemKey = (string)request.RouteValues["itemKey"]!;
        if (kind is null || itemKey.Length > MaxItemKeyLength || title is null || sha.Length != 64
            || !sha.All(char.IsAsciiHexDigit))
            return Results.BadRequest();

        LimitBody(context, FileStore.MaxBytes);
        var result = await files.ReceiveAsync(device.DeviceId, kind.Value, itemKey, title, sha, request.Body,
            request.ContentLength, context.RequestAborted, stopping).ConfigureAwait(false);
        return result switch
        {
            ReceiveResult.Saved => Results.Json(new { result = "saved" }),
            ReceiveResult.Unchanged => Results.Json(new { result = "unchanged" }),
            ReceiveResult.HashMismatch => Results.UnprocessableEntity(),
            ReceiveResult.TooLarge => Results.StatusCode(StatusCodes.Status413PayloadTooLarge),
            _ => Busy(),
        };
    }

    // The title is base64url UTF-8, as headers cannot carry it as it is. Returns null if it is not.
    private static string? DecodeTitle(string header)
    {
        try
        {
            var title = StrictUtf8.GetString(Base64Url.DecodeFromChars(header));
            return title.Length == 0 ? null : title;
        }
        catch (Exception e) when (e is FormatException or DecoderFallbackException)
        {
            return null;
        }
    }

    // Answered at once when the server stops, so that waiting phones do not hold that up.
    private static async Task<IResult> ChangesAsync(HttpContext context, PairedDevice device, SyncServices s,
        CancellationToken stopping)
    {
        long? since = long.TryParse(context.Request.Query["since"], NumberStyles.None, CultureInfo.InvariantCulture,
            out var parsed) ? parsed : null;
        using var ended = CancellationTokenSource.CreateLinkedTokenSource(context.RequestAborted, stopping);
        void EndIfRevoked() => s.Changes.EndWaits(id => id == device.DeviceId && !s.Devices.IsPaired(id));
        s.Devices.Changed += EndIfRevoked;
        try
        {
            var waiting = s.Changes.WaitAsync(device.DeviceId, since, ended.Token);
            EndIfRevoked(); // It may have been removed just before.
            var version = await waiting.ConfigureAwait(false);
            return s.Devices.IsPaired(device.DeviceId) ? Results.Json(new { version }) : Results.Unauthorized();
        }
        finally
        {
            s.Devices.Changed -= EndIfRevoked;
        }
    }

    private static IResult List(HttpContext context, FileStore files, CancellationToken stopping)
    {
        if (context.Request.Query["origin"] != "pc") return Results.BadRequest();
        // New files are read for their hash first, which can take a while.
        using var ended = CancellationTokenSource.CreateLinkedTokenSource(context.RequestAborted, stopping);
        return Results.Json(files.ListPcFiles(ended.Token)
            .Select(e => new { fileId = e.FileId, name = e.RelativePath, sha256 = e.Sha256, size = e.Size }).ToList());
    }

    private static IResult Content(string fileId, PairedDevice device, SyncServices s)
    {
        try
        {
            return s.Files.FindPcFile(fileId) is { } entry && s.Files.OpenPcFile(fileId) is { } stream
                ? new PdfDownload(stream, () => s.Sent?.Invoke(device, entry))
                : Results.NotFound();
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            return Busy();
        }
    }

    private static IResult Busy() => Results.Json(new { result = "busy" }, statusCode: StatusCodes.Status409Conflict);

    // Unlike a stream result, it can tell whether the phone took everything.
    private sealed class PdfDownload(Stream content, Action completed) : IResult
    {
        public async Task ExecuteAsync(HttpContext context)
        {
            await using (content.ConfigureAwait(false))
            {
                var response = context.Response;
                response.ContentType = "application/pdf";
                response.ContentLength = content.Length;
                try
                {
                    await content.CopyToAsync(response.Body, context.RequestAborted).ConfigureAwait(false);
                    await response.CompleteAsync().ConfigureAwait(false);
                }
                catch (OperationCanceledException)
                {
                    return; // The phone hung up.
                }
            }
            if (!context.RequestAborted.IsCancellationRequested) completed();
        }
    }

    // Absent on the test server, which has no limit of its own.
    private static void LimitBody(HttpContext context, long bytes)
    {
        if (context.Features.Get<IHttpMaxRequestBodySizeFeature>() is { IsReadOnly: false } limit)
            limit.MaxRequestBodySize = bytes;
    }
}
