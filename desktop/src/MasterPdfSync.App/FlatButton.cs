namespace MasterPdfSync.App;

/// <summary>A flat button that can still be read while it is disabled.</summary>
internal sealed class FlatButton : Button
{
    public FlatButton()
    {
        FlatStyle = FlatStyle.Flat;
        BackColor = Theme.Surface;
        ForeColor = Theme.Gold;
        FlatAppearance.BorderColor = Theme.Line;
        FlatAppearance.MouseOverBackColor = Theme.Raised;
    }

    protected override void OnPaint(PaintEventArgs e)
    {
        base.OnPaint(e);
        if (Enabled) return;
        // Windows writes it in a grey that cannot be seen on this background.
        var inside = Rectangle.Inflate(ClientRectangle, -3, -3);
        using (var back = new SolidBrush(BackColor)) e.Graphics.FillRectangle(back, inside);
        TextRenderer.DrawText(e.Graphics, Text, Font, inside, Theme.Faint, TextFormatFlags.HorizontalCenter
            | TextFormatFlags.VerticalCenter | TextFormatFlags.NoPrefix
            | (RightToLeft == RightToLeft.Yes ? TextFormatFlags.RightToLeft : 0));
    }
}
