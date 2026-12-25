using System.Text.Json;

namespace MasterPdfSync.Core;

/// <summary>A plain JSON file in the state folder.</summary>
internal static class StateFile
{
    // Written beside the target and swapped, so a crash never leaves a half-written file.
    public static void Write<T>(string path, T content)
    {
        Directory.CreateDirectory(Path.GetDirectoryName(path)!);
        var temp = path + ".tmp";
        using (var stream = new FileStream(temp, FileMode.Create, FileAccess.Write, FileShare.None))
        {
            JsonSerializer.Serialize(stream, content);
            stream.Flush(flushToDisk: true);
        }
        File.Move(temp, path, overwrite: true);
    }
}
