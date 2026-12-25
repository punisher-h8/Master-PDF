using System.Drawing.Drawing2D;
using MasterPdfSync.Core;

namespace MasterPdfSync.App;

/// <summary>The last transfers, two lines each. All sizes follow from the font, so it looks alike on any screen.</summary>
internal sealed class RecentList : ListBox
{
    private readonly Font _nameFont = Theme.Font(10F, strong: true);
    private readonly Font _detailFont = Theme.Font(9F);
    private readonly ToolTip _tip = new();
    private int _tipFor = -1;

    public RecentList()
    {
        DrawMode = DrawMode.OwnerDrawFixed;
        BorderStyle = BorderStyle.None;
        BackColor = Theme.Surface;
        ForeColor = Theme.Ink;
        IntegralHeight = false;
        Dock = DockStyle.Fill;
        Margin = new Padding(0, 0, 0, 6);
        AccessibleName = UiText.Recent;

        var open = new ToolStripMenuItem(UiText.Open, null, (_, _) => Raise(OpenRequested));
        open.Font = new Font(open.Font, FontStyle.Bold); // What a double-click does.
        var menu = new ContextMenuStrip { RightToLeft = UiText.Arabic ? RightToLeft.Yes : RightToLeft.No };
        menu.Items.Add(open);
        menu.Items.Add(UiText.ShowInFolder, null, (_, _) => Raise(ShowRequested));
        menu.Opening += (_, e) => e.Cancel = SelectedItem is null;
        ContextMenuStrip = menu;
    }

    public event Action<RecentItem>? OpenRequested;
    public event Action<RecentItem>? ShowRequested;

    private int Unit => Math.Max(4, _nameFont.Height / 4);

    /// <param name="folderMissing">Then the files are not there either, but that does not mean they are gone.</param>
    public void Show(IReadOnlyList<RecentItem> items, bool folderMissing)
    {
        var rows = items.Select(i => new Row(i, folderMissing)).ToList();
        if (rows.SequenceEqual(Items.Cast<Row>())) return;
        var selected = (SelectedItem as Row)?.Item;
        var top = TopIndex;
        BeginUpdate();
        Items.Clear();
        Items.AddRange([.. rows]);
        // The same transfer, also when its file has gone or has another name by now.
        SelectedIndex = rows.FindIndex(r => r.Item.When == selected?.When && r.Item.Arrived == selected.Arrived);
        if (top > 0 && top < Items.Count) TopIndex = top;
        EndUpdate();
    }

    protected override void OnHandleCreated(EventArgs e)
    {
        base.OnHandleCreated(e);
        SetRowHeight();
    }

    protected override void OnDpiChangedAfterParent(EventArgs e)
    {
        base.OnDpiChangedAfterParent(e);
        SetRowHeight();
    }

    // Windows takes no rows above 255 pixels.
    private void SetRowHeight() => ItemHeight = Math.Min(255, _nameFont.Height + _detailFont.Height + 3 * Unit);

    protected override void OnDrawItem(DrawItemEventArgs e)
    {
        if (e.Index < 0 || e.Index >= Items.Count || Items[e.Index] is not Row row) return;
        var item = row.Item;
        var rtl = RightToLeft == RightToLeft.Yes;
        var there = item.FullPath is not null;
        var selected = e.State.HasFlag(DrawItemState.Selected);
        var g = e.Graphics;
        using (var back = new SolidBrush(selected ? Theme.Raised : BackColor)) g.FillRectangle(back, e.Bounds);

        var badge = _nameFont.Height + Unit;
        var badgeArea = new Rectangle(e.Bounds.Left + 2 * Unit, e.Bounds.Top + (e.Bounds.Height - badge) / 2, badge, badge);
        var text = Rectangle.FromLTRB(badgeArea.Right + 2 * Unit, e.Bounds.Top + Unit + Unit / 2,
            e.Bounds.Right - 2 * Unit, e.Bounds.Bottom);
        if (rtl)
        {
            badgeArea = Mirror(badgeArea, e.Bounds);
            text = Mirror(text, e.Bounds);
        }
        DrawArrow(g, badgeArea, item.Arrived, there ? Theme.Gold : Theme.Faint);

        const TextFormatFlags common = TextFormatFlags.NoPrefix | TextFormatFlags.EndEllipsis | TextFormatFlags.SingleLine
            | TextFormatFlags.Top;
        var flags = common | (rtl ? TextFormatFlags.Right | TextFormatFlags.RightToLeft : TextFormatFlags.Left);
        // An Arabic name reads from the right in the English window too, and is cut at its end.
        var nameFlags = UiText.ReadsFromTheRight(item.Name) ? flags | TextFormatFlags.RightToLeft
            : flags & ~TextFormatFlags.RightToLeft;
        TextRenderer.DrawText(g, UiText.NameInText(item.Name), _nameFont, text with { Height = _nameFont.Height },
            there ? Theme.Ink : Theme.Faint, nameFlags);
        TextRenderer.DrawText(g, row.Details, _detailFont,
            text with { Y = text.Y + _nameFont.Height, Height = _detailFont.Height },
            there ? Theme.Muted : Theme.Faint, flags);

        using var line = new Pen(Theme.Raised);
        g.DrawLine(line, text.Left, e.Bounds.Bottom - 1, text.Right, e.Bounds.Bottom - 1);
        if (selected && Focused && !e.State.HasFlag(DrawItemState.NoFocusRect))
        {
            using var frame = new Pen(Theme.Gold);
            g.DrawRectangle(frame, e.Bounds.Left, e.Bounds.Top, e.Bounds.Width - 1, e.Bounds.Height - 1);
        }
    }

    // So that the arrow keys and Enter have something to start from.
    protected override void OnGotFocus(EventArgs e)
    {
        base.OnGotFocus(e);
        if (SelectedIndex < 0 && Items.Count > 0) SelectedIndex = 0;
    }

    protected override void OnDoubleClick(EventArgs e)
    {
        base.OnDoubleClick(e);
        if (IndexFromPoint(PointToClient(MousePosition)) == SelectedIndex) Raise(OpenRequested);
    }

    protected override void OnKeyDown(KeyEventArgs e)
    {
        base.OnKeyDown(e);
        if (e.KeyCode != Keys.Enter) return;
        e.Handled = true;
        Raise(OpenRequested);
    }

    protected override bool IsInputKey(Keys keyData) => keyData == Keys.Enter || base.IsInputKey(keyData);

    // The right button selects too, as its menu is about the row under the mouse.
    protected override void OnMouseDown(MouseEventArgs e)
    {
        base.OnMouseDown(e);
        if (e.Button != MouseButtons.Right) return;
        var index = IndexFromPoint(e.Location);
        SelectedIndex = index is >= 0 and < 65535 && index < Items.Count ? index : -1;
    }

    // The whole name of a file whose name may be cut short.
    protected override void OnMouseMove(MouseEventArgs e)
    {
        base.OnMouseMove(e);
        var index = IndexFromPoint(e.Location);
        if (index == _tipFor) return;
        _tipFor = index;
        _tip.SetToolTip(this, index >= 0 && index < Items.Count ? UiText.InText(((Row)Items[index]).Item.Name) : null);
    }

    protected override void Dispose(bool disposing)
    {
        if (disposing)
        {
            _nameFont.Dispose();
            _detailFont.Dispose();
            _tip.Dispose();
        }
        base.Dispose(disposing);
    }

    private void Raise(Action<RecentItem>? action)
    {
        if (SelectedItem is Row row) action?.Invoke(row.Item);
    }

    private static Rectangle Mirror(Rectangle area, Rectangle bounds) =>
        area with { X = bounds.Left + bounds.Right - area.Right };

    // Down into the computer, up to the phone.
    private static void DrawArrow(Graphics g, Rectangle area, bool down, Color color)
    {
        g.SmoothingMode = SmoothingMode.AntiAlias;
        using var pen = new Pen(color, area.Height / 12F) { StartCap = LineCap.Round, EndCap = LineCap.Round };
        g.DrawEllipse(pen, RectangleF.Inflate(area, -pen.Width, -pen.Width));
        float x = area.Left + area.Width / 2F, y = area.Top + area.Height / 2F, length = area.Height / 5F;
        var tip = down ? y + length : y - length;
        var wing = down ? tip - length : tip + length;
        g.DrawLine(pen, x, down ? y - length : y + length, x, tip);
        g.DrawLine(pen, x - length, wing, x, tip);
        g.DrawLine(pen, x + length, wing, x, tip);
        g.SmoothingMode = SmoothingMode.Default;
    }

    // What a screen reader says is the whole row.
    private sealed record Row(RecentItem Item, bool FolderMissing)
    {
        public string Details { get; } = string.Format(Item.Arrived ? UiText.FromPhone : UiText.ToPhone,
                Item.PhoneName.Length > 0 ? UiText.InText(Item.PhoneName) : UiText.UnknownPhone)
            + UiText.Dot + UiText.DateAndTime(Item.When)
            + (Item.FullPath is null && !FolderMissing ? UiText.Dot + UiText.Gone : "");

        public override string ToString() => $"{Item.Name}, {Details}";
    }
}
