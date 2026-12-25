using System.Diagnostics;

namespace MasterPdfSync.App;

/// <summary>Runs work that nobody waits for. What it throws would otherwise end the program.</summary>
internal static class Handler
{
    public static async void Run(Func<Task> work)
    {
        try
        {
            await work();
        }
        catch (Exception e)
        {
            // Not the message, which may name the user's files.
            Trace.WriteLine($"Handler failed: {e.GetType().Name}");
        }
    }
}
