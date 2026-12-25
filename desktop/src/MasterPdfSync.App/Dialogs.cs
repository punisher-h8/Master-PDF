namespace MasterPdfSync.App;

/// <summary>Message boxes that read from the right in Arabic.</summary>
internal static class Dialogs
{
    private static MessageBoxOptions Direction =>
        UiText.Arabic ? MessageBoxOptions.RtlReading | MessageBoxOptions.RightAlign : 0;

    public static void Tell(IWin32Window? owner, string text, MessageBoxIcon icon) => MessageBox.Show(owner, text,
        UiText.AppName, MessageBoxButtons.OK, icon, MessageBoxDefaultButton.Button1, Direction);
}
