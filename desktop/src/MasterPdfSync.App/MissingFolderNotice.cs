using MasterPdfSync.Core;

namespace MasterPdfSync.App;

/// <summary>Decides when to say outside the window that the folder is missing: once each time.</summary>
internal sealed class MissingFolderNotice
{
    private SyncState? _shown;

    public bool IsDue(SyncState state)
    {
        if (state == SyncState.Starting) return false; // Only on the way to one of the others.
        var due = state == SyncState.FolderMissing && _shown != state;
        _shown = state;
        return due;
    }
}
