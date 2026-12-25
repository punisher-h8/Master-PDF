using MasterPdfSync.Core;

namespace MasterPdfSync.App;

/// <summary>The code to scan, or why there is none.</summary>
internal sealed record QrModel(string? Payload, DateTimeOffset ExpiresAt, string? Reason);

/// <summary>Something that takes a while. Done goes from 0 to 1.</summary>
internal sealed record BusyModel(string Text, double Done);

/// <summary>Everything the window shows.</summary>
internal sealed record WindowModel
{
    public string Status { get; init; } = "";
    public string? Error { get; init; }
    public string? Notice { get; init; }
    public bool AddressChanged { get; init; }
    public QrModel Qr { get; init; } = new(null, default, "");
    public IReadOnlyList<PairedDevice> Devices { get; init; } = [];
    public IReadOnlyList<RecentItem> Recent { get; init; } = [];
    public IReadOnlyList<string> Addresses { get; init; } = [];
    public string Folder { get; init; } = "";
    public bool FolderMissing { get; init; }
    /// <summary>
    /// Set if another folder is in its place, which can be used instead: how many of its PDFs phones would get.
    /// </summary>
    public int? OtherFolderPdfs { get; init; }
    public bool CanChangeFolder { get; init; } = true;
    public bool CanAdd { get; init; } = true;
    public BusyModel? Busy { get; init; }
    /// <summary>What became of the last files that were added.</summary>
    public string? Added { get; init; }
    public bool Autostart { get; init; }
    public bool CanAutostart { get; init; } = true;
}
