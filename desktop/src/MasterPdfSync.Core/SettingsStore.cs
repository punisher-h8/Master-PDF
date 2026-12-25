using System.Text.Json;

namespace MasterPdfSync.Core;

/// <summary>
/// What the user chose and what is worth remembering. A null FilesDir means the default folder.
/// LastPhoneAddress is the address a phone last reached this computer on.
/// </summary>
public record AppSettings(string? FilesDir = null, string? LastPhoneAddress = null, int? WindowWidth = null,
    int? WindowHeight = null);

/// <summary>The settings, saved in settings.json. Safe to use from several threads.</summary>
public class SettingsStore
{
    private readonly SyncPaths _defaults;
    private readonly string _path;
    private readonly Lock _gate = new();
    private AppSettings _current;

    public SettingsStore(SyncPaths defaults)
    {
        _defaults = defaults;
        _path = Path.Combine(defaults.StateDir, "settings.json");
        if (!File.Exists(_path))
        {
            _current = new AppSettings();
            return;
        }
        var read = Read(File.ReadAllBytes(_path));
        WasDamaged = read is null;
        _current = read ?? new AppSettings();
        if (WasDamaged) File.Move(_path, StateRecovery.BackupPath(_path));
    }

    /// <summary>The file could not be read and was set aside, so the settings started afresh.</summary>
    public bool WasDamaged { get; }

    public AppSettings Current
    {
        get
        {
            lock (_gate) return _current;
        }
    }

    // Memory changes only after the file is written, so the two never disagree.
    public void Update(Func<AppSettings, AppSettings> change)
    {
        lock (_gate)
        {
            var next = change(_current);
            if (next == _current) return;
            StateFile.Write(_path, next);
            _current = next;
        }
    }

    /// <summary>The folders to use.</summary>
    /// <param name="filesDirFixed">Whether the files folder was given at the start, which wins.</param>
    public SyncPaths Paths(bool filesDirFixed)
    {
        if (filesDirFixed) return _defaults with { IsDefault = false };
        return Current.FilesDir is { } chosen
            ? _defaults with { FilesDir = chosen, CreateFilesDir = false }
            // With the settings lost, the files may be in a folder nobody knows of any more.
            : _defaults with { CreateFilesDir = !WasDamaged, IsDefault = true };
    }

    // Returns null if the content cannot be used.
    private static AppSettings? Read(byte[] json)
    {
        try
        {
            var settings = JsonSerializer.Deserialize<AppSettings>(json);
            return settings?.FilesDir is { } folder && !Path.IsPathFullyQualified(folder) ? null : settings;
        }
        catch (JsonException)
        {
            return null;
        }
    }
}
