namespace MasterPdfSync.Core;

/// <summary>Folders made for something that may yet fail, so that they can be taken away again.</summary>
internal sealed class NewFolders
{
    private readonly List<string> _made = []; // The outer ones first.

    /// <summary>Makes the folder and those on the way to it. What was made is known even after an error.</summary>
    public static NewFolders Create(string folder, out Exception? error)
    {
        var folders = new NewFolders();
        error = null;
        try
        {
            folders.Add(folder);
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException or ArgumentException
            or NotSupportedException)
        {
            error = e;
        }
        return folders;
    }

    public void Add(string folder)
    {
        var missing = new Stack<string>();
        for (var at = folder; at is not null && !Directory.Exists(at); at = Path.GetDirectoryName(at)) missing.Push(at);
        foreach (var each in missing)
        {
            Directory.CreateDirectory(each);
            _made.Add(each);
        }
    }

    /// <summary>Removes them, except where something was put in one meanwhile.</summary>
    public void RemoveEmpty()
    {
        foreach (var folder in Enumerable.Reverse(_made))
        {
            try
            {
                Directory.Delete(folder);
            }
            catch (Exception e) when (e is IOException or UnauthorizedAccessException)
            {
                // Somebody uses it now.
            }
        }
    }
}
