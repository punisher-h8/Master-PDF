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
}
