namespace MasterPdfSync.Core;

/// <summary>Turns a document title into a file name that Windows accepts.</summary>
public static class FileNameSanitizer
{
    private const int MaxLength = 120;

    private static readonly HashSet<string> ReservedNames = new(StringComparer.OrdinalIgnoreCase)
    {
        "CON", "PRN", "AUX", "NUL",
        "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
        "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9",
    };

    public static string Sanitize(string title, string extension)
    {
        var invalid = Path.GetInvalidFileNameChars();
        var stem = new string(title.Select(c => char.IsControl(c) || invalid.Contains(c) ? '_' : c).ToArray());
        stem = TrimEnd(stem);
        if (stem.Length == 0) stem = "document";

        // Windows reserves a device name even when a dot and more text follow it.
        var baseName = stem.Split('.')[0].TrimEnd(' ');
        if (ReservedNames.Contains(baseName)) stem = stem.Insert(baseName.Length, "_");

        return Cap(stem, extension);
    }

    public static string WithCounter(string fileName, int n) =>
        Cap(Path.GetFileNameWithoutExtension(fileName), $" ({n}){Path.GetExtension(fileName)}");

    // Cuts the stem so that stem + suffix fits in MaxLength.
    private static string Cap(string stem, string suffix)
    {
        var room = MaxLength - suffix.Length;
        if (stem.Length > room)
        {
            if (char.IsHighSurrogate(stem[room - 1])) room--;
            stem = TrimEnd(stem[..room]);
        }
        return stem + suffix;
    }

    private static string TrimEnd(string stem) => stem.TrimEnd('.', ' ');
}
