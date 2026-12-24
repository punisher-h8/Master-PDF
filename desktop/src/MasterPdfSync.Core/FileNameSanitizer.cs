namespace MasterPdfSync.Core;

/// <summary>Turns a document title into a file name that Windows accepts.</summary>
public static class FileNameSanitizer
{
    private const int MaxLength = 120;
    private const string Fallback = "document";

    private static readonly HashSet<string> ReservedNames = new(StringComparer.OrdinalIgnoreCase)
    {
        "CON", "PRN", "AUX", "NUL",
        "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
        "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9",
        "COM\u00b9", "COM\u00b2", "COM\u00b3", "LPT\u00b9", "LPT\u00b2", "LPT\u00b3",
        "CONIN$", "CONOUT$",
    };

    public static string Sanitize(string title, string extension)
    {
        var invalid = Path.GetInvalidFileNameChars();
        var stem = new string(title.Select(c => char.IsControl(c) || invalid.Contains(c) ? '_' : c).ToArray());
        // Truncate before the checks below: cutting and trimming can change what the stem is.
        var suffix = CapSuffix(extension);
        stem = Cap(stem, suffix);

        // Windows reserves a device name even when a dot and more text follow it.
        var baseName = stem.Split('.')[0].TrimEnd(' ');
        if (ReservedNames.Contains(baseName)) stem = Cap(stem.Insert(baseName.Length, "_"), suffix);

        return stem + suffix;
    }

    public static string WithCounter(string fileName, int n)
    {
        var suffix = CapSuffix($" ({n}){Path.GetExtension(fileName)}");
        return Cap(Path.GetFileNameWithoutExtension(fileName), suffix) + suffix;
    }

    // Leaves room for at least the fallback stem, however long the extension is.
    private static string CapSuffix(string suffix) => Cut(suffix, MaxLength - Fallback.Length);

    // Returns a non-empty stem that fits in front of the suffix.
    private static string Cap(string stem, string suffix)
    {
        var cut = Cut(stem, MaxLength - suffix.Length);
        return cut.Length == 0 ? Fallback : cut;
    }

    // Cuts to the given length without splitting a surrogate pair, then drops trailing dots and spaces.
    private static string Cut(string text, int length)
    {
        if (text.Length > length)
        {
            if (char.IsHighSurrogate(text[length - 1])) length--;
            text = text[..length];
        }
        return text.TrimEnd('.', ' ');
    }
}
