using System.Diagnostics;
using MasterPdfSync.Core;

namespace MasterPdfSync.App.Tests;

public sealed class HandlerTests
{
    // What an async void method throws ends up here, and in the program would end it.
    private sealed class Catcher : SynchronizationContext
    {
        public List<Exception> Thrown { get; } = [];

        public override void Post(SendOrPostCallback d, object? state)
        {
            try
            {
                d(state);
            }
            catch (Exception e)
            {
                Thrown.Add(e);
            }
        }
    }

    [Theory]
    [InlineData(true)]
    [InlineData(false)]
    public void Failure_StaysInside_AndOnlyItsKindIsLogged(bool afterAWait)
    {
        var before = SynchronizationContext.Current;
        var catcher = new Catcher();
        var log = new StringWriter();
        using var listener = new TextWriterTraceListener(log);
        Trace.Listeners.Add(listener);
        SynchronizationContext.SetSynchronizationContext(catcher);
        try
        {
            Handler.Run(async () =>
            {
                if (afterAWait) await Task.Yield();
                throw new InvalidOperationException(@"C:\\Users\\Somebody\\secret.pdf");
            });
        }
        finally
        {
            SynchronizationContext.SetSynchronizationContext(before);
            Trace.Listeners.Remove(listener);
        }

        Assert.Empty(catcher.Thrown);
        Assert.Contains("InvalidOperationException", log.ToString());
        Assert.DoesNotContain("secret", log.ToString());
    }

    [Fact]
    public void MissingFolder_IsSaidOnce_WhileItKeepsFailing()
    {
        var notice = new MissingFolderNotice();
        Assert.False(notice.IsDue(SyncState.Starting));
        Assert.True(notice.IsDue(SyncState.FolderMissing));
        for (var i = 0; i < 3; i++) // Back, but not usable yet.
        {
            Assert.False(notice.IsDue(SyncState.Starting));
            Assert.False(notice.IsDue(SyncState.FolderMissing));
        }

        Assert.False(notice.IsDue(SyncState.Running));
        Assert.True(notice.IsDue(SyncState.FolderMissing));
    }
}
