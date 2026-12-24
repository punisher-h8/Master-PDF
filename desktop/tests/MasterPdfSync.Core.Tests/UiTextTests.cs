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
}
