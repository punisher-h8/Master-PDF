using Microsoft.Extensions.Time.Testing;

namespace MasterPdfSync.Core.Tests;

public sealed class ChangeFeedTests
{
    private readonly FakeTimeProvider _clock = new();
    private readonly ChangeFeed _feed;

    public ChangeFeedTests() => _feed = new ChangeFeed(_clock);

    private Task<long> Wait(long? since, string device = "phone-a", CancellationToken ct = default) =>
        _feed.WaitAsync(device, since, ct);

    [Fact]
    public void Version_StartsAtARandomPositiveValue()
    {
        var versions = Enumerable.Range(0, 20).Select(_ => new ChangeFeed(_clock).Version).ToList();

        Assert.All(versions, v => Assert.True(v > 0));
        Assert.Equal(20, versions.Distinct().Count());
    }

    [Fact]
    public async Task MissingOrOtherVersion_IsAnsweredAtOnce()
    {
        Assert.Equal(_feed.Version, await Wait(null).WaitAsync(TimeSpan.FromSeconds(5)));
        Assert.Equal(_feed.Version, await Wait(_feed.Version - 1).WaitAsync(TimeSpan.FromSeconds(5)));
        Assert.Equal(_feed.Version, await Wait(0).WaitAsync(TimeSpan.FromSeconds(5)));
    }

    [Fact]
    public async Task CurrentVersion_WaitsForAChange()
    {
        var before = _feed.Version;
        var waiting = Wait(before);
        Assert.False(waiting.IsCompleted);

        _feed.Bump();

        Assert.NotEqual(before, await waiting.WaitAsync(TimeSpan.FromSeconds(5)));
        Assert.True(_feed.Version > 0);
    }

    [Fact]
    public async Task CurrentVersion_IsAnsweredAfter25Seconds()
    {
        var waiting = Wait(_feed.Version);

        _clock.Advance(TimeSpan.FromSeconds(24.9));
        await Task.Delay(50);
        Assert.False(waiting.IsCompleted);
        _clock.Advance(TimeSpan.FromSeconds(0.1));

        Assert.Equal(_feed.Version, await waiting.WaitAsync(TimeSpan.FromSeconds(5)));
    }

    [Fact]
    public async Task ThirdRequestOfADevice_EndsItsOldestOnly()
    {
        var other = Wait(_feed.Version, "phone-b");
        var first = Wait(_feed.Version);
        var second = Wait(_feed.Version);
        Assert.False(first.IsCompleted);

        var third = Wait(_feed.Version);

        Assert.Equal(_feed.Version, await first.WaitAsync(TimeSpan.FromSeconds(5)));
        await Task.Delay(50);
        Assert.False(second.IsCompleted || third.IsCompleted || other.IsCompleted);
        _feed.Bump();
        await Task.WhenAll(second, third, other).WaitAsync(TimeSpan.FromSeconds(5));
    }

    [Fact]
    public async Task EndedRequests_DoNotCountAgainstTheLimit()
    {
        using var gone = new CancellationTokenSource();
        var first = Wait(_feed.Version, ct: gone.Token);
        var second = Wait(_feed.Version);
        await gone.CancelAsync();
        await first.WaitAsync(TimeSpan.FromSeconds(5));

        _ = Wait(_feed.Version);

        await Task.Delay(50);
        Assert.False(second.IsCompleted);
    }

    [Fact]
    public async Task EndWaits_EndsOnlyThatDevices()
    {
        var a = Wait(_feed.Version);
        var b = Wait(_feed.Version, "phone-b");

        _feed.EndWaits(device => device == "phone-a");

        await a.WaitAsync(TimeSpan.FromSeconds(5));
        Assert.False(b.IsCompleted);
    }
}
