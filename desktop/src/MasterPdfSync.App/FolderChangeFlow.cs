using MasterPdfSync.Core;

namespace MasterPdfSync.App;

/// <summary>Asks which folder to use from now on, and what to do with the files.</summary>
internal static class FolderChangeFlow
{
    /// <summary>Returns null if the user changed their mind or the folder cannot be used.</summary>
    public static async Task<(string Folder, bool Move)?> AskAsync(IWin32Window owner, SyncHost host)
    {
        if (PickFolder(owner, host.Paths.FilesDir) is not { } picked) return null;

        var toMove = await host.CheckFolderAsync(picked, move: true);
        var toStart = toMove.Problem is null ? toMove : await host.CheckFolderAsync(picked, move: false);
        if (toStart.Problem is not null)
        {
            Dialogs.Tell(owner, UiText.Problem(toStart), MessageBoxIcon.Warning);
            return null;
        }
        return AskMove(owner, toMove, toStart) is { } move ? (toStart.Folder, move) : null;
    }

    private static string? PickFolder(IWin32Window owner, string current)
    {
        using var dialog = new FolderBrowserDialog
        {
            Description = UiText.PickFolder, UseDescriptionForTitle = true, InitialDirectory = current,
            AutoUpgradeEnabled = true,
        };
        return dialog.ShowDialog(owner) == DialogResult.OK ? dialog.SelectedPath : null;
    }

    // Null means neither.
    private static bool? AskMove(IWin32Window owner, FolderCheck toMove, FolderCheck toStart)
    {
        var canMove = toMove.Problem is null;
        var move = new TaskDialogCommandLinkButton(UiText.MoveFiles, UiText.MoveFilesNote(toMove.FileCount));
        var start = new TaskDialogCommandLinkButton(UiText.StartWithout, UiText.StartWithoutNote);
        var page = new TaskDialogPage
        {
            Caption = UiText.AppName,
            Heading = canMove ? UiText.MoveQuestion : UiText.StartThereQuestion,
            Text = string.Join("\n\n", new[]
            {
                UiText.Ltr(toStart.Folder),
                canMove ? "" : $"{UiText.CannotMove} {UiText.Problem(toMove)}",
                UiText.Warnings(toStart),
            }.Where(t => t.Length > 0)),
            Icon = canMove && toStart.Warnings == FolderWarning.None ? TaskDialogIcon.Information : TaskDialogIcon.Warning,
            RightToLeftLayout = UiText.Arabic,
            AllowCancel = true,
            DefaultButton = canMove ? move : TaskDialogButton.Cancel,
        };
        if (canMove) page.Buttons.Add(move);
        page.Buttons.Add(start);
        page.Buttons.Add(TaskDialogButton.Cancel);
        var answer = TaskDialog.ShowDialog(owner, page);
        return answer == move ? true : answer == start ? false : null;
    }
}
