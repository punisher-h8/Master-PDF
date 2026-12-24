using MasterPdfSync.Core;

namespace MasterPdfSync.Core.Tests;

public class FileNameSanitizerTests
{
    [Fact] public void Sanitize_ArabicKept() => Assert.Equal("تقرير الشهر.pdf", FileNameSanitizer.Sanitize("تقرير الشهر", ".pdf"));
    [Fact] public void Sanitize_InvalidCharsReplaced() => Assert.Equal("a_b_c.pdf", FileNameSanitizer.Sanitize("a/b:c", ".pdf"));
    [Fact] public void Sanitize_TrailingDotsSpacesTrimmed() => Assert.Equal("report.pdf", FileNameSanitizer.Sanitize("report. . ", ".pdf"));
    [Fact] public void Sanitize_ReservedName() => Assert.Equal("CON_.pdf", FileNameSanitizer.Sanitize("CON", ".pdf"));
    [Fact] public void Sanitize_Empty() => Assert.Equal("document.pdf", FileNameSanitizer.Sanitize("  ", ".pdf"));
    [Fact]
    public void Sanitize_LongTitleCappedAt120()
    {
        var name = FileNameSanitizer.Sanitize(new string('ب', 300), ".pdf");
        Assert.True(name.Length <= 120);
        Assert.StartsWith("ب", name);
        Assert.EndsWith(".pdf", name);
    }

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

    [Fact] public void Sanitize_AllPunctuationReplaced() => Assert.Equal("a_b_c_d_e_f_g.pdf", FileNameSanitizer.Sanitize("a*b?c\"d<e>f|g", ".pdf"));
    [Fact] public void Sanitize_ControlCharsReplaced() => Assert.Equal("a_b_c_d_e.pdf", FileNameSanitizer.Sanitize("a\0b\tc\nd\u007fe", ".pdf"));

    [Theory]
    [InlineData("NUL")]
    [InlineData("COM\u00b9")]
    [InlineData("COM\u00b2")]
    [InlineData("COM\u00b3")]
    [InlineData("LPT\u00b9")]
    [InlineData("LPT\u00b2")]
    [InlineData("LPT\u00b3")]
    [InlineData("CONIN$")]
    [InlineData("CONOUT$")]
    public void Sanitize_OtherReservedNames(string title) => Assert.Equal(title + "_.pdf", FileNameSanitizer.Sanitize(title, ".pdf"));

    [Fact]
    public void Sanitize_ReservedNameLeftByTruncationIsEscaped() =>
        Assert.Equal("CON_.pdf", FileNameSanitizer.Sanitize("CON" + new string(' ', 120) + "x", ".pdf"));

    [Fact]
    public void Sanitize_EmptyAfterTruncationFallsBack() =>
        Assert.Equal("document.pdf", FileNameSanitizer.Sanitize(string.Concat(Enumerable.Repeat(". ", 60)) + "x", ".pdf"));

    [Fact]
    public void Sanitize_HugeExtensionIsCut()
    {
        var name = FileNameSanitizer.Sanitize("report", "." + new string('x', 149));
        Assert.Equal("report." + new string('x', 111), name);
    }

    [Fact]
    public void WithCounter_HugeExtensionIsCut()
    {
        var name = FileNameSanitizer.WithCounter("report." + new string('x', 149), 2);
        Assert.Equal("report (2)." + new string('x', 107), name);
    }
}
