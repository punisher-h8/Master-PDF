using System.Runtime.InteropServices;
using MasterPdfSync.Core;

namespace MasterPdfSync.App;

internal static class Program
{
    // Local: each Windows user who is signed in can run their own.
    private const string MutexName = @"Local\MasterPdfSync";
    private const string ShowEventName = @"Local\MasterPdfSync.Show";

    [STAThread]
    private static void Main(string[] args)
    {
        ApplicationConfiguration.Initialize();
        Application.SetColorMode(SystemColorMode.Dark);
        try
        {
            Run(args);
        }
        catch (Exception e)
        {
            ShowFatal(e.Message);
        }
    }

    private static void Run(string[] args)
    {
        var (paths, redirected) = ParsePaths(args);

        using var mutex = new Mutex(false, MutexName, out var first);
        // Opens or creates, so a second launch is not lost while the first one is still starting.
        using var show = new EventWaitHandle(false, EventResetMode.AutoReset, ShowEventName);
        if (!first)
        {
            AllowSetForegroundWindow(-1); // Only the process the user just started may hand over the focus.
            show.Set();
            return;
        }

        var firstRun = !File.Exists(Path.Combine(paths.StateDir, "cert.bin"));
        Directory.CreateDirectory(paths.FilesDir);
        Directory.CreateDirectory(paths.ImagesDir);
        var damaged = StateRecovery.Run(paths);

        // With other folders (a test run) the user's startup setting is not touched.
        if (!redirected) TryAutostart(firstRun);

        using var context = new TrayContext(paths, !redirected, damaged, show);
        Application.Run(context);
    }

    private static void TryAutostart(bool firstRun)
    {
        try
        {
            if (firstRun || Autostart.IsEnabled) Autostart.Set(true); // Also follows the exe if it was moved.
        }
        catch (Exception)
        {
            // The app works without it, and the checkbox shows that it is off.
        }
    }

    // --state-dir and --files-dir replace the two folders. Anything else is refused: a mistyped option
    // must not end up working on the real folders.
    private static (SyncPaths, bool redirected) ParsePaths(string[] args)
    {
        var paths = SyncPaths.Default();
        for (var i = 0; i < args.Length; i += 2)
        {
            if (i + 1 >= args.Length || args[i] is not ("--state-dir" or "--files-dir"))
                throw new ArgumentException($"{UiText.BadOption} {args[i]}");
            var folder = Path.GetFullPath(args[i + 1]);
            paths = args[i] == "--state-dir" ? paths with { StateDir = folder } : paths with { FilesDir = folder };
        }
        return (paths, args.Length > 0);
    }

    private static void ShowFatal(string details) => MessageBox.Show($"{UiText.StartFailed}\n\n{details}",
        UiText.AppName, MessageBoxButtons.OK, MessageBoxIcon.Error, MessageBoxDefaultButton.Button1,
        UiText.Arabic ? MessageBoxOptions.RtlReading | MessageBoxOptions.RightAlign : 0);

    [DllImport("user32.dll")]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool AllowSetForegroundWindow(int processId);
}
