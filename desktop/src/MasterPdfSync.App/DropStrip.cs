using System.Drawing.Drawing2D;

namespace MasterPdfSync.App;

/// <summary>Shows that PDFs can be dropped, and how far the copying is.</summary>
internal sealed class DropStrip : TableLayoutPanel
{
    private readonly Label _hint = Theme.Caption(Theme.Ink, UiText.DropHint, ContentAlignment.MiddleLeft);
    private readonly Label _added = Theme.Caption(Theme.Muted);
    private readonly Button _add = Theme.Button(UiText.AddPdf);
    private readonly ProgressLine _progress = new() { Visible = false };
    private bool _highlighted;

    public DropStrip()
    {
        AutoSize = true;
        AutoSizeMode = AutoSizeMode.GrowAndShrink;
        Dock = DockStyle.Fill;
        BackColor = Theme.Background;
        Margin = new Padding(0, 4, 0, 8);
        Padding = new Padding(12, 6, 8, 6);
        ColumnCount = 2;
        ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));
        DoubleBuffered = true;
        ResizeRedraw = true;
        Controls.Add(_hint, 0, 0);
        Controls.Add(_add, 1, 0);
        Controls.Add(_progress, 0, 1);
        SetColumnSpan(_progress, 2);
        Controls.Add(_added, 0, 2);
        SetColumnSpan(_added, 2);
        _added.Visible = false;
        _add.Click += (_, _) => AddRequested?.Invoke();
    }

    public event Action? AddRequested;

    /// <summary>Whether files are being held over the window.</summary>
    public bool Highlighted
    {
        set
        {
            if (_highlighted == value) return;
            _highlighted = value;
            Invalidate();
        }
    }

    public void Show(BusyModel? busy, string? added, bool canAdd)
    {
        Theme.Fill(_hint, busy is null ? UiText.DropHint : $"{busy.Text} {busy.Done:P0}".Replace("\u00A0", ""));
        _hint.ForeColor = busy is not null ? Theme.Gold : canAdd ? Theme.Ink : Theme.Faint;
        _add.Enabled = canAdd && busy is null;
        _progress.Visible = busy is not null;
        _progress.Done = busy?.Done ?? 0;
        Theme.Fill(_added, busy is null ? added : null);
    }

    protected override void OnPaint(PaintEventArgs e)
    {
        base.OnPaint(e);
        var width = Math.Max(1, Font.Height / 15);
        using var pen = new Pen(_highlighted ? Theme.Gold : Theme.Line, _highlighted ? 2 * width : width)
        {
            DashStyle = DashStyle.Dash,
        };
        e.Graphics.DrawRectangle(pen, width, width, Width - 2 * width - 1, Height - 2 * width - 1);
    }

    private sealed class ProgressLine : Control
    {
        private double _done;

        public ProgressLine()
        {
            Height = 6;
            Anchor = AnchorStyles.Left | AnchorStyles.Right;
            Margin = new Padding(0, 4, 4, 6);
            DoubleBuffered = true;
            AccessibleRole = AccessibleRole.ProgressBar;
        }

        public double Done
        {
            set
            {
                if (_done == value) return;
                _done = value;
                Invalidate();
            }
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            using var back = new SolidBrush(Theme.Raised);
            using var front = new SolidBrush(Theme.Gold);
            e.Graphics.FillRectangle(back, ClientRectangle);
            var filled = (int)(Width * Math.Clamp(_done, 0, 1));
            e.Graphics.FillRectangle(front, RightToLeft == RightToLeft.Yes ? Width - filled : 0, 0, filled, Height);
        }
    }
}
