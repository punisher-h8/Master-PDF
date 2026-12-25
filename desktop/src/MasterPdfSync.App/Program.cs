using System.Runtime.InteropServices;
using MasterPdfSync.Core;

namespace MasterPdfSync.App;

internal static class Program
{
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
        var (paths, stateDirGiven, filesDirGiven) = ParsePaths(args);

        using var instance = SingleInstance.Claim(stateDirGiven ? paths.StateDir : null, ProductVersion.Current);
        if (!instance.IsFirst)
        {
            CallRunningCopy(instance);
            return;
        }

        var firstRun = !File.Exists(Path.Combine(paths.StateDir, "cert.bin"));
        // With other folders (a test run) the user's startup setting is not touched.
        var autostart = stateDirGiven || filesDirGiven ? null : new Autostart(Environment.ProcessPath!);
        if (autostart is not null) TryAutostart(autostart, firstRun);

        var host = new SyncHost(new HostOptions(paths) { FilesDirFixed = filesDirGiven });
        var window = new WindowPresenter(host, autostart, canChangeFolder: !filesDirGiven);
        using var context = new TrayContext(host, window, instance.Show);
        Application.Run(context);
    }

    // The window of the copy that runs comes forward. If that is another version, the user hears why this one
    // does not start.
    private static void CallRunningCopy(SingleInstance instance)
    {
        var running = SingleInstance.Compare(instance.RunningVersion, ProductVersion.Current);
        if (running == RunningCopy.Older)
            Dialogs.Tell(null, $"{UiText.OlderRunning}\n\n{UiText.HowToClose}", MessageBoxIcon.Warning);
        else if (running == RunningCopy.Newer) Dialogs.Tell(null, UiText.NewerRunning, MessageBoxIcon.Information);
        AllowSetForegroundWindow(-1); // Only the process the user just started may hand over the focus.
        instance.Show.Set();
    }

    private static void TryAutostart(Autostart autostart, bool firstRun)
    {
        try
        {
            autostart.Refresh(firstRun);
        }
        catch (Exception)
        {
            // The app works without it, and the checkbox shows that it is off.
        }
    }

    // --state-dir and --files-dir replace the two folders. Anything else is refused: a mistyped option
    // must not end up working on the real folders.
    private static (SyncPaths, bool stateDirGiven, bool filesDirGiven) ParsePaths(string[] args)
    {
        var paths = SyncPaths.Default();
        for (var i = 0; i < args.Length; i += 2)
        {
            if (i + 1 >= args.Length || args[i] is not ("--state-dir" or "--files-dir"))
                throw new ArgumentException($"{UiText.BadOption} {args[i]}");
            var folder = Path.GetFullPath(args[i + 1]);
            paths = args[i] == "--state-dir" ? paths with { StateDir = folder } : paths with { FilesDir = folder };
        }
        return (paths, args.Contains("--state-dir"), args.Contains("--files-dir"));
    }

    private static void ShowFatal(string details) =>
        Dialogs.Tell(null, $"{UiText.StartFailed}\n\n{details}", MessageBoxIcon.Error);

    [DllImport("user32.dll")]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool AllowSetForegroundWindow(int processId);
}
