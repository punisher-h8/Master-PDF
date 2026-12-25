using Microsoft.Win32;

namespace MasterPdfSync.Core;

/// <summary>"Start with Windows", kept in the current user's Run key.</summary>
/// <param name="program">The program file to start.</param>
public sealed class Autostart(string program, string runKey = Autostart.RunKey)
{
    private const string RunKey = @"Software\Microsoft\Windows\CurrentVersion\Run";
    private const string ValueName = "MasterPdfSync";

    public bool IsEnabled
    {
        get
        {
            if (!OperatingSystem.IsWindows()) return false;
            try
            {
                using var key = Registry.CurrentUser.OpenSubKey(runKey);
                return key?.GetValue(ValueName) is string;
            }
            catch (Exception e) when (e is IOException or UnauthorizedAccessException or System.Security.SecurityException)
            {
                return false;
            }
        }
    }

    public void Set(bool enabled)
    {
        if (!OperatingSystem.IsWindows()) throw new PlatformNotSupportedException();
        using var key = Registry.CurrentUser.CreateSubKey(runKey);
        if (enabled) key.SetValue(ValueName, $"\"{program}\"");
        else key.DeleteValue(ValueName, throwOnMissingValue: false);
    }

    /// <summary>
    /// Switches it on at the first run. After that, one that is on is made to start this program file, which
    /// may be a newer one or have been moved.
    /// </summary>
    public void Refresh(bool firstRun)
    {
        if (firstRun || IsEnabled) Set(true);
    }
}
