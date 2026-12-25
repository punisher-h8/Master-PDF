using System.Globalization;
using MasterPdfSync.App;

namespace MasterPdfSync.Core.Tests;

public sealed class UiTextTests : IDisposable
{
    private readonly bool _arabic = UiText.Arabic;
    private readonly CultureInfo _culture = CultureInfo.CurrentCulture;

    public void Dispose()
    {
        UiText.Arabic = _arabic;
        CultureInfo.CurrentCulture = _culture;
    }

    [Theory]
    [InlineData(true)]
    [InlineData(false)]
    public void Dates_AreGregorianWithWesternDigits_WhateverTheRegionSays(bool arabic)
    {
        CultureInfo.CurrentCulture = new CultureInfo("ar-SA"); // Uses the Hijri calendar.
        UiText.Arabic = arabic;
        var when = new DateTimeOffset(new DateTime(2026, 12, 24, 22, 50, 0, DateTimeKind.Local));

        var date = UiText.DateAndTime(when);

        Assert.Contains("2026", date);
        Assert.Contains("24", date);
        Assert.Contains("10:50", date);
        Assert.Contains("10:50", UiText.Time(when));
        Assert.DoesNotContain(date + UiText.Time(when), c => char.IsDigit(c) && !char.IsAsciiDigit(c));
    }

    [Theory]
    [InlineData(1, "وصل ملف واحد من X")]
    [InlineData(2, "وصل ملفان من X")]
    [InlineData(3, "وصلت 3 ملفات من X")]
    [InlineData(10, "وصلت 10 ملفات من X")]
    [InlineData(11, "وصل 11 ملفًا من X")]
    [InlineData(25, "وصل 25 ملفًا من X")]
    [InlineData(100, "وصل 100 ملف من X")]
    [InlineData(103, "وصلت 103 ملفات من X")]
    public void ArabicArrivals_AgreeWithTheNumber(int count, string expected)
    {
        UiText.Arabic = true;

        Assert.Equal(expected, UiText.Arrived(count, "X"));
    }

    [Theory]
    [InlineData(1, "1 file arrived from X")]
    [InlineData(2, "2 files arrived from X")]
    public void EnglishArrivals_AgreeWithTheNumber(int count, string expected)
    {
        UiText.Arabic = false;

        Assert.Equal(expected, UiText.Arrived(count, "X"));
    }

    [Theory]
    [InlineData(true, "اربط هواتفك", "cert.bin")]
    [InlineData(true, "اربط هواتفك", "registry.json", "devices.json")]
    [InlineData(true, "ما زالت مرتبطة", "registry.json")]
    [InlineData(false, "Link your phones again", "devices.json")]
    [InlineData(false, "still linked", "registry.json")]
    public void RecoveryNotice_AsksToLinkAgainOnlyWhenTheLinkIsLost(bool arabic, string expected, params string[] damaged)
    {
        UiText.Arabic = arabic;

        Assert.Contains(expected, UiText.RecoveryNotice(damaged));
    }

    [Fact]
    public void AgreedTexts_AreExact()
    {
        UiText.Arabic = false;
        Assert.Equal("This computer's address changed. If the phone can't find it, enter the new address on the phone: " +
            "Settings → Link to computer.", UiText.AddressChanged);
        Assert.Equal("Close the older Master PDF Sync first", UiText.OlderRunning);
        UiText.Arabic = true;
        Assert.Equal("تغيّر عنوان هذا الكمبيوتر. إن لم يجده الهاتف، فأدخل العنوان الجديد في الهاتف: " +
            "الإعدادات ← ربط بالكمبيوتر.", UiText.AddressChanged);
        Assert.Equal("أغلق نسخة Master PDF Sync الأقدم أولًا", UiText.OlderRunning);
    }

    [Theory]
    [InlineData(false, 1, "1 file copied.")]
    [InlineData(false, 3, "3 files copied.")]
    [InlineData(true, 1, "نُسخ ملف واحد.")]
    [InlineData(true, 2, "نُسخ ملفان.")]
    [InlineData(true, 5, "نُسخت 5 ملفات.")]
    [InlineData(true, 12, "نُسخ 12 ملفًا.")]
    public void Imported_CountsTheCopies(bool arabic, int count, string expected)
    {
        UiText.Arabic = arabic;

        Assert.Equal(expected, UiText.Imported(new ImportResult(Enumerable.Repeat("a.pdf", count).ToList(), [])));
    }

    [Theory]
    [InlineData(true)]
    [InlineData(false)]
    public void Imported_NamesWhatWasSkippedAndWhy(bool arabic)
    {
        UiText.Arabic = arabic;
        var skipped = Enum.GetValues<SkipReason>().Select(r => new SkippedFile($"{r}.x", r)).ToList();

        var text = UiText.Imported(new ImportResult(["a.pdf"], skipped));

        Assert.All(skipped, s => Assert.Contains(s.Name, text));
        Assert.Equal(skipped.Count, skipped.Select(s => UiText.Reason(s.Reason)).Distinct().Count());
        Assert.All(skipped, s => Assert.Contains(UiText.Reason(s.Reason), text));
        // A drop of a whole folder's worth of other files does not fill the window.
        var many = Enumerable.Range(0, 50).Select(n => new SkippedFile($"{n}.txt", SkipReason.NotPdf)).ToList();
        Assert.True(UiText.Imported(new ImportResult([], many)).Length < 250);
    }

    [Theory]
    [InlineData("عقد 2026.pdf", "عقد \u200E2026.pdf")]
    [InlineData("محضر (2).pdf", "محضر \u200E(2).pdf")]
    [InlineData("عقد.pdf", "عقد\u200E.pdf")]
    [InlineData("report 2026.pdf", "report 2026.pdf")]
    [InlineData("عقد v2.pdf", "عقد v2.pdf")]
    [InlineData("2026.pdf", "2026.pdf")]
    [InlineData(".pdf", ".pdf")]
    [InlineData("عقد", "عقد\u200E")]
    public void NameInText_KeepsTheEndTogether(string name, string expected) =>
        Assert.Equal(expected, UiText.NameInText(name));

    [Theory]
    [InlineData(true)]
    [InlineData(false)]
    public void EveryFolderProblemAndWarning_HasItsOwnText(bool arabic)
    {
        UiText.Arabic = arabic;
        var problems = Enum.GetValues<FolderProblem>().Select(p => UiText.Problem(
            new FolderCheck(@"D:\x", p, FolderWarning.None, ["clash.pdf"], 1, 5_000_000, 0))).ToList();
        var warnings = new[] { FolderWarning.Cloud, FolderWarning.Removable, FolderWarning.Network }
            .Select(w => UiText.Warnings(new FolderCheck(@"D:\x", null, w, [], 0, 0, 0))).ToList();

        Assert.Equal(problems.Count, problems.Distinct().Count());
        Assert.Equal(warnings.Count, warnings.Distinct().Count());
        Assert.All(problems.Concat(warnings), t => Assert.NotEqual("", t));
        Assert.Contains("clash.pdf", problems[(int)FolderProblem.NameClash]);
        Assert.Equal("", UiText.Warnings(new FolderCheck(@"D:\x", null, FolderWarning.None, [], 0, 0, 0)));
        Assert.Contains("7", UiText.Warnings(new FolderCheck(@"D:\x", null, FolderWarning.None, [], 0, 0, 7)));
    }

    [Theory]
    [InlineData(true)]
    [InlineData(false)]
    public void LostSettings_AskToChooseTheFolderAgain(bool arabic)
    {
        UiText.Arabic = arabic;

        Assert.Contains(UiText.ChangeFolder.TrimEnd('…'), UiText.RecoveryNotice(["settings.json"]));
    }
}
