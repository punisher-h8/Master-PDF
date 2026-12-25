using System.Buffers.Text;
using System.Diagnostics;
using System.Net;
using System.Net.Http.Headers;
using System.Net.Http.Json;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using Microsoft.Extensions.Time.Testing;

namespace MasterPdfSync.Core.Tests;

/// <summary>The whole program without its window: the real server and watcher on real folders.</summary>
public sealed class SyncHostTests : IAsyncLifetime
{
    private readonly TempState _temp = new();
    private readonly FakeTimeProvider _clock = new(DateTimeOffset.UtcNow);
    private readonly FakeVolumes _volumes = new();
    private readonly List<SyncHost> _hosts = [];
    private readonly List<HttpClient> _clients = [];
    private SyncHost _host = null!;

    public Task InitializeAsync()
    {
        _host = NewHost();
        return Task.CompletedTask;
    }

    public async Task DisposeAsync()
    {
        foreach (var client in _clients) client.Dispose();
        foreach (var host in _hosts) await host.ShutDownAsync();
        _temp.Dispose();
    }

    private SyncPaths Paths => _temp.Paths;
    private string Other => Paths.FilesDir + "-other";
    private string InFiles(string name) => Path.Combine(Paths.FilesDir, name);

    private SyncHost NewHost(bool filesDirFixed = false)
    {
        var host = new SyncHost(new HostOptions(Paths)
        {
            FilesDirFixed = filesDirFixed, Clock = _clock, Address = IPAddress.Loopback, Volumes = _volumes,
            Advertiser = new NoAdvertiser(),
        });
        _hosts.Add(host);
        return host;
    }

    private async Task<SyncHost> Restart()
    {
        await _host.ShutDownAsync();
        _host = NewHost();
        await _host.StartAsync();
        return _host;
    }

    private sealed class NoAdvertiser : IAdvertiser
    {
        public bool Start(int port, string fingerprintHex) => true;
        public void Stop()
        {
        }
    }

    private static string Sha(byte[] data) => Convert.ToHexStringLower(SHA256.HashData(data));

    /// <summary>A phone as the PC sees it. It keeps what it took from the PC by id and hash, as the app does.</summary>
    private sealed class Phone(SyncHost host, HttpClient client)
    {
        public Dictionary<string, string> Taken { get; } = [];
        public int Downloads { get; private set; }

        public async Task<string> Send(string content, string title)
        {
            var data = Encoding.UTF8.GetBytes(content);
            var request = new HttpRequestMessage(HttpMethod.Put, Url("/v1/files/pdf/item-" + title))
            {
                Content = new ByteArrayContent(data),
            };
            request.Headers.Add("X-Title", Base64Url.EncodeToString(Encoding.UTF8.GetBytes(title)));
            request.Headers.Add("X-Sha256", Sha(data));
            var answer = await (await client.SendAsync(request)).Content.ReadFromJsonAsync<JsonElement>();
            return answer.GetProperty("result").GetString()!;
        }

        public async Task<List<string>> Pull()
        {
            var names = new List<string>();
            foreach (var file in (await client.GetFromJsonAsync<JsonElement>(Url("/v1/files?origin=pc"))).EnumerateArray())
            {
                var (id, sha) = (file.GetProperty("fileId").GetString()!, file.GetProperty("sha256").GetString()!);
                names.Add(file.GetProperty("name").GetString()!);
                if (Taken.GetValueOrDefault(id) == sha) continue;
                Assert.Equal(sha, Sha(await client.GetByteArrayAsync(Url($"/v1/files/{id}/content"))));
                Taken[id] = sha;
                Downloads++;
            }
            return names;
        }

        public Task<HttpResponseMessage> Get(string path) => client.GetAsync(Url(path));

        public async Task<long> Version(long? since = null) =>
            (await (await Get("/v1/changes" + (since is null ? "" : $"?since={since}")))
                .Content.ReadFromJsonAsync<JsonElement>()).GetProperty("version").GetInt64();

        // The port may be another one after a restart.
        private Uri Url(string path) => new($"https://127.0.0.1:{host.Port ?? 1}{path}");
    }

    private Phone NewPhone(string name) => PhoneWith(_host.Devices.Add(name).token);

    private Phone PhoneWith(string token)
    {
        var client = new HttpClient(new HttpClientHandler
        {
            ServerCertificateCustomValidationCallback = (_, _, _, _) => true,
        });
        client.DefaultRequestHeaders.Authorization = new AuthenticationHeaderValue("Bearer", token);
        _clients.Add(client);
        return new Phone(_host, client);
    }

    // Advances the simulated clock too, for the watcher's quiet second.
    private async Task Until(Func<bool> condition, string what)
    {
        var watch = Stopwatch.StartNew();
        while (!condition())
        {
            Assert.True(watch.Elapsed < TimeSpan.FromSeconds(10), $"Never happened: {what}");
            await Task.Delay(20);
            _clock.Advance(TimeSpan.FromSeconds(0.2));
        }
    }

    [Fact]
    public async Task FirstStart_MakesTheFolder_AndPhonesAreServed()
    {
        await _host.StartAsync();

        Assert.Equal(SyncState.Running, _host.State);
        Assert.True(Directory.Exists(Paths.FilesDir));
        Assert.Equal(HttpStatusCode.OK, (await NewPhone("Pixel").Get("/v1/status")).StatusCode);
        Assert.Empty(_host.Damaged);
    }

    [Fact]
    public async Task PauseAndResume()
    {
        await _host.StartAsync();
        var phone = NewPhone("Pixel");
        var version = await phone.Version();
        var waiting = phone.Version(version);
        await Task.Delay(100);

        await _host.PauseAsync();

        Assert.Equal((SyncState.Paused, null), (_host.State, _host.Port));
        Assert.Equal(version, await waiting.WaitAsync(TimeSpan.FromSeconds(5)));
        await Assert.ThrowsAsync<HttpRequestException>(() => phone.Get("/v1/status"));
        File.WriteAllText(InFiles("while paused.pdf"), "new");
        await _host.StartAsync();
        Assert.Equal(SyncState.Running, _host.State);
        await Until(() => _host.Changes.Version != version, "the announcement");
    }

    [Fact]
    public async Task NewPcFile_ReachesAWaitingPhone()
    {
        await _host.StartAsync();
        var phone = NewPhone("Pixel");
        var version = await phone.Version();
        var waiting = phone.Version(version);

        await _host.ImportAsync([Source("dropped.pdf", "dropped")], _ => { });

        await Until(() => waiting.IsCompleted, "the answer");
        Assert.NotEqual(version, await waiting);
        Assert.Equal(["dropped.pdf"], await phone.Pull());
    }

    private string Source(string name, string content)
    {
        var folder = Path.Combine(Paths.StateDir, "desktop");
        Directory.CreateDirectory(folder);
        File.WriteAllText(Path.Combine(folder, name), content);
        return Path.Combine(folder, name);
    }

    [Fact]
    public async Task RecentFiles_ShowBothDirections_AndFollowARename()
    {
        await _host.StartAsync();
        var phone = NewPhone("Pixel");
        await phone.Send("one", "from phone");
        _clock.Advance(TimeSpan.FromMinutes(1));
        File.WriteAllText(InFiles("from pc.pdf"), "two");
        await phone.Pull();
        await Until(() => _host.RecentItems().Count == 2, "both transfers");

        var items = _host.RecentItems();
        Assert.Equal([("from pc.pdf", false, "Pixel"), ("from phone.pdf", true, "Pixel")],
            items.Select(i => (i.Name, i.Arrived, i.PhoneName)));
        Assert.Equal(InFiles("from phone.pdf"), items[1].FullPath);

        File.Move(InFiles("from phone.pdf"), InFiles("renamed.pdf"));
        await Until(() => _host.RecentItems()[1].FullPath == InFiles("renamed.pdf"), "the new name");
        Assert.Equal("renamed.pdf", _host.RecentItems()[1].Name);

        File.Delete(InFiles("from pc.pdf"));
        Assert.Null(_host.RecentItems()[0].FullPath);
        Assert.Equal("from pc.pdf", _host.RecentItems()[0].Name);
        await Restart();
        Assert.Equal(2, _host.RecentItems().Count);
    }

    [Theory]
    [InlineData(true)]
    [InlineData(false)]
    public async Task ChangeFolder_TwoPhones_NothingIsSentOrOfferedTwice(bool move)
    {
        await _host.StartAsync();
        var a = NewPhone("A");
        var b = NewPhone("B");
        await a.Send("from a", "a");
        await b.Send("from b", "b");
        File.WriteAllText(InFiles("pc.pdf"), "from the pc");
        await a.Pull();
        await b.Pull();
        Assert.Equal((1, 1), (a.Downloads, b.Downloads));

        var left = await _host.ChangeFolderAsync(Other, move, _ => { });

        Assert.Equal(0, left);
        Assert.Equal((SyncState.Running, Other), (_host.State, _host.Paths.FilesDir));
        Assert.Equal(move ? ["pc.pdf"] : [], await a.Pull());
        Assert.Equal(move ? ["pc.pdf"] : [], await b.Pull());
        Assert.Equal((1, 1), (a.Downloads, b.Downloads));
        Assert.Equal(move ? [] : ["a.pdf", "b.pdf", "pc.pdf"],
            Directory.GetFiles(Paths.FilesDir).Select(Path.GetFileName).Order());
        if (!move)
        {
            // The user copies the old files over by hand after all.
            foreach (var file in Directory.GetFiles(Paths.FilesDir)) File.Copy(file, Path.Combine(Other, Path.GetFileName(file)));
        }
        Assert.Equal(["pc.pdf"], await a.Pull());
        Assert.Equal(["pc.pdf"], await b.Pull());
        Assert.Equal((1, 1), (a.Downloads, b.Downloads));
        Assert.Equal("unchanged", await a.Send("from a", "a"));
        Assert.Equal("saved", await a.Send("from a, edited", "a"));
        Assert.Equal(["a.pdf", "b.pdf", "pc.pdf"], Directory.GetFiles(Other).Select(Path.GetFileName).Order());

        // The choice holds after a restart, with the same phones.
        await Restart();
        Assert.Equal((SyncState.Running, Other), (_host.State, _host.Paths.FilesDir));
        Assert.Equal(2, _host.Devices.All().Count);
    }

    [Fact]
    public async Task StartingWithoutTheFiles_AndGoingBack_OffersNothingTwice()
    {
        await _host.StartAsync();
        var a = NewPhone("A");
        await a.Send("from a", "a");
        File.WriteAllText(InFiles("pc.pdf"), "from the pc");
        await a.Pull();
        var version = await a.Version();

        await _host.ChangeFolderAsync(Other, move: false, _ => { });
        Assert.NotEqual(version, await a.Version()); // The list is another one now.
        Assert.All(_host.RecentItems(), i => Assert.Null(i.FullPath));
        await _host.ChangeFolderAsync(Paths.FilesDir, move: false, _ => { });

        Assert.Equal(["pc.pdf"], await a.Pull());
        Assert.Equal(1, a.Downloads);
        Assert.Equal("unchanged", await a.Send("from a", "a"));
        Assert.All(_host.RecentItems(), i => Assert.NotNull(i.FullPath));
    }

    [Fact]
    public async Task MovedFiles_StayInTheRecentList()
    {
        await _host.StartAsync();
        await NewPhone("A").Send("from a", "a");

        await _host.ChangeFolderAsync(Other, move: true, _ => { });

        Assert.Equal(Path.Combine(Other, "a.pdf"), Assert.Single(_host.RecentItems()).FullPath);
    }

    [Fact]
    public async Task FailedMove_GoesOnWithTheOldFolder()
    {
        await _host.StartAsync();
        var a = NewPhone("A");
        await a.Send("from a", "a");
        using (new FileStream(InFiles("a.pdf"), FileMode.Open, FileAccess.Read, FileShare.None))
            await Assert.ThrowsAsync<FolderMoveException>(() => _host.ChangeFolderAsync(Other, move: true, _ => { }));

        Assert.Equal((SyncState.Running, Paths.FilesDir), (_host.State, _host.Paths.FilesDir));
        Assert.False(Directory.Exists(Other));
        Assert.Equal("unchanged", await a.Send("from a", "a"));
        await Restart();
        Assert.Equal(Paths.FilesDir, _host.Paths.FilesDir);
    }

    [Fact]
    public async Task RefusedFolder_ChangesNothing()
    {
        await _host.StartAsync();
        File.WriteAllText(InFiles("a.pdf"), "1");
        _volumes.Free = 0;

        var error = await Assert.ThrowsAsync<FolderRefusedException>(() => _host.ChangeFolderAsync(Other, true, _ => { }));

        Assert.Equal(FolderProblem.NoSpace, error.Check.Problem);
        Assert.Equal((SyncState.Running, Paths.FilesDir), (_host.State, _host.Paths.FilesDir));
        Assert.Equal(FolderProblem.NoSpace, (await _host.CheckFolderAsync(Other, move: true)).Problem);
    }

    [Fact]
    public async Task ChangeFolder_WhilePaused_StaysPaused()
    {
        await _host.StartAsync();
        await _host.PauseAsync();

        await _host.ChangeFolderAsync(Other, move: true, _ => { });

        Assert.Equal((SyncState.Paused, Other), (_host.State, _host.Paths.FilesDir));
    }

    [Fact]
    public async Task ChangingBackToTheDefaultFolder_IsStoredAsTheDefault()
    {
        await _host.StartAsync();
        await _host.ChangeFolderAsync(Other, move: true, _ => { });
        Assert.Contains("-other", File.ReadAllText(Path.Combine(Paths.StateDir, "settings.json")));

        await _host.ChangeFolderAsync(Paths.FilesDir, move: true, _ => { });

        Assert.Null(_host.Settings.Current.FilesDir);
    }

    [Fact]
    public async Task FolderGivenAtTheStart_Wins()
    {
        await _host.StartAsync();
        await _host.ChangeFolderAsync(Other, move: false, _ => { });
        await _host.ShutDownAsync();

        _host = NewHost(filesDirFixed: true);
        await _host.StartAsync();

        Assert.Equal(Paths.FilesDir, _host.Paths.FilesDir);
    }

    [Fact]
    public async Task FolderThatDisappears_PausesSync_AndResumesByItself()
    {
        await _host.StartAsync();
        var a = NewPhone("A");
        await a.Send("from a", "a");
        File.WriteAllText(InFiles("pc.pdf"), "from the pc");
        await a.Pull();
        await _host.PauseAsync(); // The watcher would keep the folder from being moved on some systems.
        await _host.StartAsync();

        Directory.Move(Paths.FilesDir, Paths.FilesDir + "-away");
        await Until(() => _host.State == SyncState.FolderMissing, "the pause");

        await Assert.ThrowsAsync<HttpRequestException>(() => a.Get("/v1/status"));
        await Assert.ThrowsAsync<SyncFolderMissingException>(() => _host.ImportAsync([Source("x.pdf", "x")], _ => { }));
        await Restart();
        Assert.Equal(SyncState.FolderMissing, _host.State);
        Assert.False(Directory.Exists(Paths.FilesDir));

        Directory.Move(Paths.FilesDir + "-away", Paths.FilesDir);
        await Until(() => _host.State == SyncState.Running, "the return");
        a = PhoneWith(_host.Devices.Add("A2").token);
        Assert.Equal(["pc.pdf"], await a.Pull());
        Assert.Equal(["a.pdf", "pc.pdf"], new FileRegistry(Paths).All().Select(e => e.RelativePath).Order());
    }

    [Fact]
    public async Task MissingFolder_StaysPausedIfTheUserPausedIt()
    {
        await _host.StartAsync();
        await NewPhone("A").Send("from a", "a");
        Directory.Move(Paths.FilesDir, Paths.FilesDir + "-away");
        await Until(() => _host.State == SyncState.FolderMissing, "the pause");
        await _host.PauseAsync();
        Directory.Move(Paths.FilesDir + "-away", Paths.FilesDir);

        for (var i = 0; i < 10; i++)
        {
            _clock.Advance(TimeSpan.FromSeconds(3));
            await Task.Delay(20);
        }

        Assert.Equal(SyncState.Paused, _host.State);
    }

    [Fact]
    public async Task MissingFolder_CanBeLeftForAnother()
    {
        await _host.StartAsync();
        var a = NewPhone("A");
        await a.Send("from a", "a");
        await _host.ShutDownAsync();
        Directory.Move(Paths.FilesDir, Paths.FilesDir + "-away");
        _host = NewHost();
        await _host.StartAsync();

        await _host.ChangeFolderAsync(Other, move: false, _ => { });

        Assert.Equal(SyncState.Running, _host.State);
        // The drive comes back under another letter, say, and the file is copied over.
        File.Copy(Path.Combine(Paths.FilesDir + "-away", "a.pdf"), Path.Combine(Other, "a.pdf"));
        Assert.Empty(await PhoneWith(_host.Devices.Add("B").token).Pull());
    }

    [Fact]
    public async Task DamagedRegistry_WithTheFolderMissing_IsRebuiltOnlyWhenItIsBack()
    {
        await _host.StartAsync();
        await NewPhone("A").Send("from a", "a");
        await _host.ShutDownAsync();
        File.WriteAllText(Path.Combine(Paths.StateDir, "registry.json"), "{half");
        Directory.Move(Paths.FilesDir, Paths.FilesDir + "-away");

        _host = NewHost();
        await _host.StartAsync();
        Assert.Equal(SyncState.FolderMissing, _host.State);
        Assert.False(Directory.Exists(Paths.FilesDir));

        Directory.Move(Paths.FilesDir + "-away", Paths.FilesDir);
        await Until(() => _host.State == SyncState.Running, "the return");
        Assert.Empty(await PhoneWith(_host.Devices.Add("B").token).Pull()); // Not taken for a PC file.
        Assert.Contains("registry.json", _host.Damaged);
    }

    [Fact]
    public async Task DamagedSettings_DoNotMakeAnEmptyDefaultFolder()
    {
        await _host.StartAsync();
        await NewPhone("A").Send("from a", "a");
        await _host.ChangeFolderAsync(Other, move: true, _ => { });
        await _host.ShutDownAsync();
        Directory.Delete(Paths.FilesDir);
        File.WriteAllText(Path.Combine(Paths.StateDir, "settings.json"), "{half");

        _host = NewHost();
        await _host.StartAsync();

        Assert.Equal(SyncState.FolderMissing, _host.State);
        Assert.Contains("settings.json", _host.Damaged);
        await _host.ChangeFolderAsync(Other, move: false, _ => { });
        Assert.Empty(await PhoneWith(_host.Devices.Add("B").token).Pull());
        Assert.Equal(["a.pdf"], new FileRegistry(_host.Paths).All().Select(e => e.RelativePath));
    }

    [Fact]
    public async Task ChangedAddress_IsNoticedUntilAPhoneConnectsAgain()
    {
        await _host.StartAsync();
        string[] now = ["192.168.1.7:53317"];
        Assert.False(_host.AddressChanged(now)); // No phone was ever here.
        _host.Devices.Add("A");
        _host.Reached(IPEndPoint.Parse("192.168.1.5:53317"));
        Assert.False(_host.AddressChanged(["192.168.1.5:53317", "10.0.0.2:53317"]));

        Assert.True(_host.AddressChanged(now));
        Assert.False(_host.AddressChanged([])); // Without a network there is no new address to tell.
        await Restart();
        Assert.True(_host.AddressChanged(now));

        var raised = 0;
        _host.AddressUsed += () => raised++;
        _host.Reached(IPEndPoint.Parse("192.168.1.7:53317"));
        _host.Reached(IPEndPoint.Parse("192.168.1.7:53317"));
        Assert.Equal(1, raised);
        Assert.False(_host.AddressChanged(now));

        _host.Reached(IPEndPoint.Parse("127.0.0.1:53317")); // A program on this computer is no phone.
        Assert.False(_host.AddressChanged(now));
        _host.Reached(IPEndPoint.Parse("192.168.1.5:53317"));
        foreach (var device in _host.Devices.All()) _host.Devices.Remove(device.DeviceId);
        Assert.False(_host.AddressChanged(now)); // Nobody left to tell.
    }

    [Fact]
    public async Task ShutDown_DuringAMove_UndoesIt()
    {
        await _host.StartAsync();
        File.WriteAllBytes(InFiles("big.pdf"), new byte[5_000_000]);
        var started = new TaskCompletionSource();
        var changing = _host.ChangeFolderAsync(Other, move: true, _ =>
        {
            started.TrySetResult();
            Thread.Sleep(20);
        });
        await started.Task;

        await _host.ShutDownAsync();

        await Assert.ThrowsAnyAsync<OperationCanceledException>(() => changing);
        Assert.False(Directory.Exists(Other));
        Assert.True(File.Exists(InFiles("big.pdf")));
        Assert.Null(_host.Port);
    }

    [Fact]
    public async Task StateOf110_IsTakenOver()
    {
        // As 1.1.0 left it: a linked phone, a phone file, an edited copy, a vanished one and a PC file.
        var (device, token) = new DeviceStore(Paths).Add("Old phone");
        Directory.CreateDirectory(Paths.ImagesDir);
        string Entry(string id, string path, string origin, string? key, string content, string more = "")
        {
            File.WriteAllText(InFiles(path), content);
            var file = new FileInfo(InFiles(path));
            return $$"""
                {"FileId":"{{id}}","RelativePath":"{{path}}","Origin":"{{origin}}","OwnerItemKey":{{(key is null ? "null" : $"\"{key}\"")}},
                 "Sha256":"{{Sha(File.ReadAllBytes(file.FullName))}}","Size":{{file.Length}},
                 "LastWriteUtc":{{JsonSerializer.Serialize(file.LastWriteTimeUtc)}},"Title":null,"FormerItemKey":null,"VanishedUtc":null{{more}}}
                """;
        }
        var json = $"[{Entry("p1", "a.pdf", device.DeviceId, "item-a", "from the phone")}," +
            $"{Entry("p2", "copy.pdf", device.DeviceId, null, "edited copy")},{Entry("c1", "pc.pdf", "pc", null, "from the pc")}," +
            Entry("p3", "gone.pdf", device.DeviceId, "item-gone", "gone")
                .Replace("\"VanishedUtc\":null", $"\"VanishedUtc\":{JsonSerializer.Serialize(DateTime.UtcNow)}") + "]";
        File.Move(InFiles("gone.pdf"), InFiles("came back.pdf"));
        File.WriteAllText(Path.Combine(Paths.StateDir, "registry.json"), json);

        _host = NewHost();
        await _host.StartAsync();

        Assert.Empty(_host.Damaged);
        Assert.Equal(Paths.FilesDir, _host.Paths.FilesDir);
        Assert.Empty(_host.RecentItems());
        Assert.False(_host.AddressChanged(["192.168.1.7:53317"]));
        var phone = PhoneWith(token);
        phone.Taken["c1"] = Sha(Encoding.UTF8.GetBytes("from the pc"));
        Assert.Equal(["pc.pdf"], await phone.Pull());
        Assert.Equal(0, phone.Downloads);
        Assert.Equal("unchanged", await phone.Send("from the phone", "a"));
        await _host.ChangeFolderAsync(Other, move: true, _ => { });
        Assert.Equal(["pc.pdf"], await phone.Pull());
        Assert.Equal(0, phone.Downloads);
    }
}
