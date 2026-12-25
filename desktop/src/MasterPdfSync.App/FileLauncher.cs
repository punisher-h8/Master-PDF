using System.Diagnostics;

namespace MasterPdfSync.App;

/// <summary>Hands files and folders to Windows.</summary>
internal static class FileLauncher
{
    /// <summary>Opens a file with its default program, or a folder.</summary>
    public static void Open(string path)
    {
        using var process = Process.Start(new ProcessStartInfo(path) { UseShellExecute = true });
    }

    public static void ShowInFolder(string path)
    {
        // Explorer wants the quotes around the path only. A path cannot contain any itself.
        var explorer = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Windows), "explorer.exe");
        using var process = Process.Start(new ProcessStartInfo(explorer, $"/select,\"{path}\""));
    }
}
