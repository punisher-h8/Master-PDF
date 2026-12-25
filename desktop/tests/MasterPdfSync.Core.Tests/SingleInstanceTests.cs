namespace MasterPdfSync.Core.Tests;

public sealed class SingleInstanceTests
{
    // Never the names of the program that may be running on this computer.
    private readonly string _state = $@"C:\mps-test\{Guid.NewGuid():N}";

    [Fact]
    public void SecondCopy_KnowsTheVersionOfTheFirst_AndCanCallIt()
    {
        using var first = SingleInstance.Claim(_state, "1.2.0");
        using var second = SingleInstance.Claim(_state.ToUpperInvariant() + @"\", "1.3.0");

        Assert.True(first.IsFirst);
        Assert.False(second.IsFirst);
        Assert.Equal("1.2.0", second.RunningVersion);
        Assert.False(first.Show.WaitOne(0));
        second.Show.Set();
        Assert.True(first.Show.WaitOne(1000));
    }

    [Fact]
    public void CopyThatDoesNotTellItsVersion_IsAnOldOne()
    {
        // What 1.1.0 does.
        using var old = new Mutex(false, SingleInstance.NameFor(_state), out _);

        using var second = SingleInstance.Claim(_state, "1.2.0");

        Assert.False(second.IsFirst);
        Assert.Null(second.RunningVersion);
    }

    [Fact]
    public void AfterTheFirstEnds_AnotherIsFirst()
    {
        SingleInstance.Claim(_state, "1.2.0").Dispose();

        using var next = SingleInstance.Claim(_state, "1.3.0");

        Assert.True(next.IsFirst);
    }

    [Fact]
    public void Names_AreThoseOf110_UnlessTheStateIsElsewhere()
    {
        Assert.Equal(@"Local\MasterPdfSync", SingleInstance.NameFor(null));
        Assert.NotEqual(SingleInstance.NameFor(null), SingleInstance.NameFor(_state));
        Assert.NotEqual(SingleInstance.NameFor(_state), SingleInstance.NameFor(_state + "2"));
    }

    [Theory]
    [InlineData("1.2.0", "1.2.0", RunningCopy.Same)]
    [InlineData(null, "1.2.0", RunningCopy.Older)]
    [InlineData("1.1.0", "1.2.0", RunningCopy.Older)]
    [InlineData("1.10.0", "1.9.0", RunningCopy.Newer)]
    [InlineData("nonsense", "1.2.0", RunningCopy.Older)]
    public void Compare(string? running, string mine, RunningCopy expected) =>
        Assert.Equal(expected, SingleInstance.Compare(running, mine));
}
