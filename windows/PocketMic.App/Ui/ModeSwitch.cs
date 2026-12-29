using PocketMic.Core.Server;

namespace PocketMic.App.Ui;

/// <summary>
/// Microphone or Speaker. Choosing one only changes what the window shows, it never starts
/// anything. During a session the user has to stop first.
/// </summary>
internal sealed class ModeSwitch : Block
{
    private const string Why = "Stop to switch";
    private readonly ModeButton _microphone = new("Microphone", Glyph.Microphone), _speaker = new("Speaker", Glyph.Speaker);
    private readonly ToolTip _tip = new();
    private bool _showing, _canSwitch = true;

    public ModeSwitch()
    {
        AccessibleRole = AccessibleRole.Grouping;
        AccessibleName = "Use the phone as";
        foreach (var (button, mode) in new[] { (_microphone, UseMode.Microphone), (_speaker, UseMode.Speaker) })
        {
            button.CheckedChanged += (_, _) => { if (button.Checked && !_showing) Chosen?.Invoke(mode); };
            Controls.Add(button);
        }
    }

    public event Action<UseMode>? Chosen;

    public void Show(UseMode mode, bool canSwitch)
    {
        _showing = true;                                     // this is not a click
        (_microphone.Checked, _speaker.Checked) = (mode == UseMode.Microphone, mode == UseMode.Speaker);
        _showing = false;
        Invalidate();
        if (_canSwitch == canSwitch) return;
        _canSwitch = canSwitch;
        foreach (var button in new[] { _microphone, _speaker })
        {
            button.Enabled = canSwitch;
            button.AccessibleDescription = canSwitch ? null : Why;
        }
        // Windows gives the mouse over a disabled button to its parent, so the parent explains.
        _tip.SetToolTip(this, canSwitch ? null : Why);
    }

    public override int HeightFor(int width) => Math.Max(this.Px(38), this.Font(TextSize.Supporting, true).Height + this.Px(16));

    protected override void OnLayout(LayoutEventArgs e)
    {
        base.OnLayout(e);
        int edge = this.Px(3), half = Width / 2;
        _microphone.SetBounds(edge, edge, half - 2 * edge, Height - 2 * edge);
        _speaker.SetBounds(half + edge, edge, Width - half - 2 * edge, Height - 2 * edge);
    }

    protected override void OnPaintBackground(PaintEventArgs e) => PaintTrack(e.Graphics);

    /// <summary>The buttons are rectangles. Each one draws its part of this track behind its round shape.</summary>
    internal void PaintTrack(Graphics g)
    {
        g.Clear(Colors.Background);
        Shapes.Smooth(g);
        using var shape = Shapes.Rounded(new RectangleF(0.5f, 0.5f, Width - 1, Height - 1), Height / 2f);
        using var fill = new SolidBrush(Colors.Card);
        g.FillPath(fill, shape);
        if (Colors.Switch.ToArgb() == Colors.Card.ToArgb())
        {
            // White on white needs an edge: a soft shadow, as in the design.
            var chosen = _speaker.Checked ? _speaker.Bounds : _microphone.Bounds;
            using var shade = new SolidBrush(Color.FromArgb(14, 0, 0, 0));
            for (float grow = 3; grow > 0; grow--)
            {
                var around = RectangleF.Inflate(chosen, this.Px(1) * (grow - 0.5f), this.Px(1) * (grow - 0.5f));
                around.Offset(0, this.Px(1));
                using var soft = Shapes.Rounded(around, around.Height / 2);
                g.FillPath(shade, soft);
            }
        }
        if (!SystemInformation.HighContrast) return;
        using var edge = new Pen(Colors.Outline);
        g.DrawPath(edge, shape);
    }

    protected override void Dispose(bool disposing)
    {
        if (disposing) _tip.Dispose();
        base.Dispose(disposing);
    }
}

/// <summary>One half of the switch. Windows handles the arrow keys and tells screen readers what is chosen.</summary>
internal sealed class ModeButton : RadioButton
{
    private readonly Glyph _icon;
    private bool _hover;

    public ModeButton(string text, Glyph icon)
    {
        (Text, _icon, AccessibleName) = (text, icon, text);
        FlatStyle = FlatStyle.Flat;
        SetStyle(ControlStyles.UserPaint | ControlStyles.AllPaintingInWmPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.ResizeRedraw, true);
    }

    protected override void OnMouseEnter(EventArgs e) { _hover = true; base.OnMouseEnter(e); Invalidate(); }
    protected override void OnMouseLeave(EventArgs e) { _hover = false; base.OnMouseLeave(e); Invalidate(); }
    protected override void OnCheckedChanged(EventArgs e) { base.OnCheckedChanged(e); Invalidate(); }
    protected override void OnEnabledChanged(EventArgs e) { base.OnEnabledChanged(e); Invalidate(); }

    protected override void OnPaint(PaintEventArgs e)
    {
        var g = e.Graphics;
        var colors = Palette.Current;
        var before = g.Save();
        g.TranslateTransform(-Left, -Top);
        (Parent as ModeSwitch)?.PaintTrack(g);
        g.Restore(before);
        Shapes.Smooth(g);

        var area = new RectangleF(0, 0, Width, Height);
        Color ink = Checked ? colors.OnSwitch : _hover && Enabled ? colors.Text : colors.Secondary;
        if (Checked)
        {
            using var shape = Shapes.Rounded(area, Height / 2f);
            using var fill = new SolidBrush(colors.Switch);
            g.FillPath(fill, shape);
        }
        else if (!Enabled) ink = Palette.Mix(colors.Card, ink, 0.45);
        if (Focused && ShowFocusCues)
        {
            float line = this.Px(2);
            using var shape = Shapes.Rounded(RectangleF.Inflate(area, -line / 2, -line / 2), Height / 2f);
            using var pen = new Pen(colors.Signal, line);
            g.DrawPath(pen, shape);
        }

        var font = this.Font(TextSize.Supporting, true);
        var text = TextRenderer.MeasureText(g, Text, font, Size.Empty, Scaling.Line);
        int icon = this.Px(16), gap = this.Px(8), room = icon + gap + text.Width <= Width ? icon + gap : 0;
        float x = (Width - room - text.Width) / 2f;
        if (room > 0) Shapes.Draw(g, _icon, new RectangleF(x, (Height - icon) / 2f, icon, icon), ink);
        TextRenderer.DrawText(g, Text, font, new Rectangle((int)x + room, 0, Width, Height), ink, Scaling.Line | TextFormatFlags.VerticalCenter);
    }
}
