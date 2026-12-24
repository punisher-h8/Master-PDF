using MasterPdfSync.Core;

namespace MasterPdfSync.Core.Tests;

public class FileNameSanitizerTests
{
    [Fact] public void Sanitize_ArabicKept() => Assert.Equal("تقرير الشهر.pdf", FileNameSanitizer.Sanitize("تقرير الشهر", ".pdf"));
    [Fact] public void Sanitize_InvalidCharsReplaced() => Assert.Equal("a_b_c.pdf", FileNameSanitizer.Sanitize("a/b:c", ".pdf"));
    [Fact] public void Sanitize_TrailingDotsSpacesTrimmed() => Assert.Equal("report.pdf", FileNameSanitizer.Sanitize("report. . ", ".pdf"));
    [Fact] public void Sanitize_ReservedName() => Assert.Equal("CON_.pdf", FileNameSanitizer.Sanitize("CON", ".pdf"));
    [Fact] public void Sanitize_Empty() => Assert.Equal("document.pdf", FileNameSanitizer.Sanitize("  ", ".pdf"));
    [Fact] public void Sanitize_LongTitleCappedAt120() => Assert.True(FileNameSanitizer.Sanitize(new string('ب', 300), ".pdf").Length <= 120);
    [Fact] public void WithCounter_InsertsBeforeExtension() => Assert.Equal("a (2).pdf", FileNameSanitizer.WithCounter("a.pdf", 2));

    // Windows also reserves a device name that is followed by a dot ("con.notes.pdf").
    [Fact] public void Sanitize_ReservedNameBeforeDot() => Assert.Equal("con_.notes.pdf", FileNameSanitizer.Sanitize("con.notes", ".pdf"));

    [Fact]
    public void Sanitize_CapDoesNotSplitSurrogatePair()
    {
        var name = FileNameSanitizer.Sanitize(new string('a', 115) + "😀", ".pdf");
        Assert.Equal(new string('a', 115) + ".pdf", name);
    }

    [Fact]
    public void WithCounter_StaysWithin120()
    {
        var name = FileNameSanitizer.WithCounter(FileNameSanitizer.Sanitize(new string('a', 300), ".pdf"), 2);
        Assert.Equal(new string('a', 112) + " (2).pdf", name);
    }
}
