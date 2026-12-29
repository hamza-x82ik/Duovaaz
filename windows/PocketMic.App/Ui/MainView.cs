using System.Windows.Forms.Automation;
using PocketMic.Core.Audio;
using PocketMic.Core.Server;
using PocketMic.Core.Speaker;

namespace PocketMic.App.Ui;

/// <summary>The contents of the window: parts below each other. It scrolls if the window is too small.</summary>
internal abstract class Page : ScrollableControl
{
    protected Page()
    {
        AutoScroll = true;
        SetStyle(ControlStyles.OptimizedDoubleBuffer, true);
    }

    /// <summary>The height of the contents has changed.</summary>
    public event Action? Resized;
    private int _height;

    protected abstract IEnumerable<(Block Block, int Top, int Side)> Blocks();
    protected abstract int SpaceBelow { get; }

    /// <summary>The height that shows everything without scrolling.</summary>
    public int HeightFor(int width) => Blocks().Sum(b => b.Top + b.Block.HeightFor(width - 2 * b.Side)) + SpaceBelow;

    /// <summary>Call this after every change of the contents.</summary>
    protected void Arrange()
    {
        BackColor = Palette.Current.Background;
        PerformLayout();
        int height = HeightFor(this.Px(MicWindow.ContentWidth));
        if (height == _height) return;
        _height = height;
        Resized?.Invoke();
    }

    protected override void OnLayout(LayoutEventArgs e)
    {
        if (Controls.Count == 0) return;                     // the page is still being created
        // Windows removes a scroll bar only after this. So look at the real space, not at what is left now.
        int width = Width;
        if (HeightFor(width) > Height) width -= SystemInformation.GetVerticalScrollBarWidthForDpi(DeviceDpi);
        AutoScrollMinSize = new Size(0, HeightFor(width));
        int y = AutoScrollPosition.Y;
        foreach (var (block, top, side) in Blocks())
        {
            y += top;
            block.SetBounds(side, y, width - 2 * side, block.HeightFor(width - 2 * side));
            y += block.Height;
        }
        base.OnLayout(e);
    }
}

/// <summary>
/// The main page. It gets values and reports clicks. It knows neither the server nor the
/// sound device, so the preview program can show it with sample values.
/// </summary>
internal sealed class MainView : Page
{
    private readonly StatusBand _status = new();
    private readonly ModeSwitch _modes = new();
    private readonly StepList _steps = new();
    private readonly PathCard _path = new();
    private readonly LevelCard _boost = new("Volume boost", "Volume boost in decibels", -20, 30, 0, LevelCard.Decibels, "Louder or softer, on this PC only");
    private readonly ActionRow _actions = new();
    private readonly SharePathCard _sharePath = new();
    private readonly LevelCard _sendLevel = new("Send level", "Send level in percent", 0, 100, SpeakerSharing.DefaultLevel, value => $"{value}%", "Only changes the phone");
    private readonly ShareActions _shareActions = new();
    private readonly Readings _readings = new();
    private readonly MicButton _copy = new("C&opy details", ButtonLook.Link, c => c.Background);
    private readonly ButtonRow _copyRow;
    private readonly MeterBallistics _fromPhone = new(), _sent = new(), _shared = new() { Warns = false }, _source = new() { Warns = false };
    private WindowFacts? _facts;
    private double _waited;
    private float _loudest, _loudestSource;

    public MainView()
    {
        _copyRow = new ButtonRow(true, _copy);
        // Also the order of the Tab key.
        Controls.AddRange([_status, _modes, _steps, _path, _boost, _actions, _sharePath, _sendLevel, _shareActions, _readings, _copyRow]);
        foreach (Control part in Controls) part.Visible = part == _status;
        _status.Next.Click += (_, _) => (_facts switch
        {
            MainFacts { Stage: Stage.NeedsCable } => OpenCableWebsite,
            MainFacts { Stage: Stage.NeedsOutput } => ChooseOutput,
            SpeakerFacts { Phone: not null } share => share.NextStep == "&Choose source" ? ChooseSource : ShareSound,
            _ => PairPhone,
        })?.Invoke();
        _status.Other.Click += (_, _) => DeclineRequest?.Invoke();
        _modes.Chosen += mode => ModeChosen?.Invoke(mode);
        _path.PairAgain.Click += (_, _) => PairPhone?.Invoke();
        _path.ChangeOutput.Click += (_, _) => ChooseOutput?.Invoke();
        _path.ChooseOutput.Click += (_, _) => ChooseOutput?.Invoke();
        _actions.Change.Click += (_, _) => ChooseOutput?.Invoke();
        _actions.Test.Click += (_, _) => TestPath?.Invoke();
        _actions.Forget.Click += (_, _) => ForgetPhone?.Invoke();
        _actions.PairFirst.Click += (_, _) => PairPhone?.Invoke();
        _sharePath.ChangeSource.Click += (_, _) => ChooseSource?.Invoke();
        _shareActions.Diagnostics.Click += (_, _) => ShareDiagnostics?.Invoke();
        _shareActions.Stop.Click += (_, _) => StopSharing?.Invoke();
        _shareActions.Forget.Click += (_, _) => ForgetPhone?.Invoke();
        _actions.Diagnostics.Click += (_, _) => ShowDiagnostics(!DiagnosticsOpen);
        _copy.Click += (_, _) => CopyDetails?.Invoke();
    }

    public event Action? OpenCableWebsite, ChooseOutput, PairPhone, TestPath, ForgetPhone, CopyDetails, DiagnosticsOpened;

    /// <summary>Speaker mode. <see cref="ShareSound"/> only asks for the question. It starts nothing.</summary>
    public event Action? ChooseSource, ShareSound, DeclineRequest, StopSharing, ShareDiagnostics;
    public event Action<UseMode>? ModeChosen;

    public MicButton Diagnostics => _actions.Diagnostics;
    public MicSlider Boost => _boost.Slider;
    public MicSlider SendLevel => _sendLevel.Slider;
    public bool DiagnosticsOpen { get; private set; }

    /// <summary>Returns false if everything already looks like this.</summary>
    public bool Show(WindowFacts facts)
    {
        if (facts == _facts) return false;
        if (facts.GetType() != _facts?.GetType()) (_waited, _loudest, _loudestSource) = (0, 0, 0);
        _facts = facts;
        _status.Show(facts);
        _modes.Show(facts is SpeakerFacts ? UseMode.Speaker : UseMode.Microphone, facts.CanSwitch);
        if (facts is SpeakerFacts share)
        {
            _status.ShowLevel(_shared);
            _sharePath.Show(share);
            _sendLevel.Show(share.SendLevel, "Laptop sound, before Send level");
            _shareActions.Show(share);
        }
        else if (facts is MainFacts mic)
        {
            _status.ShowLevel(_fromPhone);
            if (mic.Setup) _steps.Show(mic);
            else
            {
                _path.Show(mic);
                _boost.Show(mic.BoostDb, mic.OutputProblem is null ? $"Sent to {mic.ShortOutput}" : "Not sent anywhere");
            }
            _actions.Show(mic);
        }
        ShowParts();
        return true;
    }

    public void ShowDiagnostics(bool open)
    {
        DiagnosticsOpen = open;
        _actions.Diagnostics.Text = open ? "Hide &diagnostics" : "&Diagnostics";
        _actions.PerformLayout();
        if (open) DiagnosticsOpened?.Invoke();
        ShowParts();
    }

    public void ShowReadings(IReadOnlyList<Reading> rows)
    {
        if (_readings.Show(rows)) Arrange();
    }

    private void ShowParts()
    {
        var shown = Blocks().Select(b => b.Block).ToHashSet();
        foreach (Control part in Controls) part.Visible = shown.Contains(part);
        Arrange();
    }

    /// <param name="level">What the pipeline measured: the sound that went to the output.</param>
    public void ShowLevel(AudioLevel level, double boostDb, double seconds)
    {
        if (_facts is not MainFacts { Setup: false } facts) return;
        // Without animations in Windows the meters move only twice a second. Silence still shows at once.
        _waited += seconds;
        _loudest = Math.Max(_loudest, level.Peak);
        if (Motion.Reduced && _waited < 0.5 && level.Peak > 0) return;
        // Without an output nothing is sent anywhere, whatever the pipeline has measured.
        if (facts.OutputProblem is null) _sent.Step(AudioLevel.ToDb(_loudest), _waited); else _sent.Reset();
        _fromPhone.Step(MeterBallistics.BeforeBoostDb(_loudest, boostDb), _waited);
        (_waited, _loudest) = (0, 0);
        _status.ShowLevel(_fromPhone);
        _boost.ShowLevel(_sent);
    }

    /// <param name="source">What this laptop plays, before the send level.</param>
    /// <param name="sent">What goes to the phone.</param>
    public void ShowSharedLevels(AudioLevel source, AudioLevel sent, double seconds)
    {
        if (_facts is not SpeakerFacts) return;
        _waited += seconds;
        (_loudestSource, _loudest) = (Math.Max(_loudestSource, source.Peak), Math.Max(_loudest, sent.Peak));
        if (Motion.Reduced && _waited < 0.5 && source.Peak > 0) return;
        _source.Step(AudioLevel.ToDb(_loudestSource), _waited);
        _shared.Step(AudioLevel.ToDb(_loudest), _waited);
        (_waited, _loudest, _loudestSource) = (0, 0, 0);
        _status.ShowLevel(_shared);
        _sendLevel.ShowLevel(_source);
    }

    protected override int SpaceBelow => this.Px(_facts is MainFacts { Setup: true } ? 22 : 12);

    protected override IEnumerable<(Block Block, int Top, int Side)> Blocks()
    {
        int gap = this.Px(10), side = this.Px(14);
        yield return (_status, 0, 0);
        if (_facts is null) yield break;
        if (_facts.HasModes) yield return (_modes, gap, side);
        if (_facts is SpeakerFacts)
        {
            yield return (_sharePath, gap, side);
            yield return (_sendLevel, gap, side);
            yield return (_shareActions, this.Px(16), side);
            yield break;
        }
        if (_facts is MainFacts { Setup: true })
        {
            yield return (_steps, this.Px(20), this.Px(22));
            if (_actions.Any) yield return (_actions, this.Px(14), this.Px(22));
            yield break;
        }
        yield return (_path, gap, side);
        yield return (_boost, gap, side);
        yield return (_actions, this.Px(12), side);
        if (!DiagnosticsOpen) yield break;
        yield return (_readings, this.Px(8), side);
        yield return (_copyRow, this.Px(2), side);
    }
}

/// <summary>The coloured area at the top: one large word, one sentence and the level from the phone.</summary>
internal sealed class StatusBand : Block
{
    private readonly Transition _arrival;                    // 0 = the status just changed, 1 = settled
    private MeterBallistics _meter = new();
    private WindowFacts? _facts;
    private Color _from;
    private bool _tooLoud;

    public StatusBand()
    {
        _arrival = new Transition(this, 1, 0, Motion.StatusMs);
        AccessibleRole = AccessibleRole.StaticText;
        Controls.AddRange([Next, Other]);
    }

    public MicButton Next { get; } = new("", ButtonLook.Band, c => c.Idle.Back) { Visible = false };
    public MicButton Other { get; } = new("", ButtonLook.BandLine, c => c.Idle.Back) { Visible = false };
    private IEnumerable<MicButton> Buttons
    {
        get
        {
            if (_facts?.NextStep is not null) yield return Next;
            if (_facts?.OtherStep is not null) yield return Other;
        }
    }

    /// <summary>The colour that is visible at this moment.</summary>
    public Color Shown
    {
        get
        {
            var back = Colors.Of(_facts?.Mood ?? Mood.Idle).Back;
            double settled = _arrival.Value;
            return settled < 1 ? Palette.Mix(_from, back, settled) : back;
        }
    }

    public void Show(WindowFacts facts)
    {
        if (facts == _facts) return;
        bool newStatus = _facts is not null && _facts.Title != facts.Title;
        // Only a new colour moves. New words on the same colour simply appear.
        if (_facts is not null && _facts.Mood != facts.Mood)
        {
            _from = Shown;
            _arrival.Run(0, 1);
        }
        _facts = facts;
        AccessibleName = $"{facts.Title}. {facts.Detail}";
        foreach (var (button, text) in new[] { (Next, facts.NextStep), (Other, facts.OtherStep) })
        {
            button.On = Colors.Of(facts.Mood);
            button.Visible = text is not null;
            if (text is not null && button.Text != text) button.Text = text;
        }
        PerformLayout();
        // Screen readers say the new status, but never the level.
        if (newStatus)
            AccessibilityObject.RaiseAutomationNotification(
                AutomationNotificationKind.ActionCompleted, AutomationNotificationProcessing.MostRecent, AccessibleName);
        Invalidate();
    }

    public void ShowLevel(MeterBallistics meter)
    {
        _meter = meter;
        if (_tooLoud == meter.TooLoud) Invalidate(Bar(Width));
        else Invalidate();
        _tooLoud = meter.TooLoud;
    }

    private int Inner(int width) => width - 2 * this.Px(26);
    private int TitleHeight(int width) => 
        Shapes.Lines(_facts?.Title ?? "", this.Font(TextSize.Status, true), Inner(width) + this.Px(2)) * this.Font(TextSize.Status, true).Height - this.Px(8);
    private int DetailHeight(int width) => this.TextHeight(_facts?.Detail ?? "", TextSize.Body, false, Inner(width)) + this.Px(1);
    private Rectangle Bar(int width) =>
        new(this.Px(26), this.Px(22 + 4 + 14) + TitleHeight(width) + DetailHeight(width), Inner(width), this.Px(16));

    public override int HeightFor(int width) => Math.Max(this.Px(_facts?.BandHeight ?? 0), _facts?.HasMeter == false
        ? ButtonTop(width) + PlaceButtons(width, false) + this.Px(22)
        : Bar(width).Bottom + this.Px(5 + 22) + this.Font(TextSize.Supporting).Height);

    /// <summary>Next to each other, or below each other if the text of Windows is large. Returns the height.</summary>
    private int PlaceButtons(int width, bool apply)
    {
        int x = 0, y = 0, height = 0;
        foreach (var button in Buttons)
        {
            var size = button.GetPreferredSize(default);
            if (x > 0 && x + size.Width > Inner(width)) (x, y) = (0, height + this.Px(8));
            if (apply) button.Bounds = new Rectangle(new Point(this.Px(26) + x, ButtonTop(width) + y), size);
            x += size.Width + this.Px(6);
            height = y + size.Height;
        }
        return height;
    }

    private int ButtonTop(int width) => this.Px(22 + 4 + 12) + TitleHeight(width) + DetailHeight(width);

    protected override void OnLayout(LayoutEventArgs e)
    {
        base.OnLayout(e);
        PlaceButtons(Width, true);
    }

    protected override void OnPaint(PaintEventArgs e)
    {
        base.OnPaint(e);
        if (_facts is null) return;
        var g = e.Graphics;
        var field = Colors.Of(_facts.Mood);
        double settled = _arrival.Value;
        Color back = Shown;
        g.Clear(back);
        if (settled < 1) foreach (var button in Buttons) button.Invalidate();

        int x = this.Px(26), y = this.Px(22), width = Inner(Width);
        // The word grows from 94 to 100 percent while it fades in. The sentence below stays still.
        var word = new Rectangle(x - this.Px(2), y - this.Px(4), width + this.Px(2), TitleHeight(Width) + this.Px(8));
        void Word(Graphics to, Point at) =>
            Shapes.Text(to, _facts.Title, this.Font(TextSize.Status, true), field.Text, new Rectangle(at, word.Size));
        if (settled < 1) Shapes.Scaled(g, word, 0.94 + 0.06 * settled, 0.2 + 0.8 * settled, back, to => Word(to, Point.Empty));
        else Word(g, word.Location);
        y += TitleHeight(Width) + this.Px(4);
        TextRenderer.DrawText(g, _facts.Detail, this.Font(TextSize.Body), new Rectangle(x, y, width, Height), field.Text, Scaling.Wrapped);
        if (!_facts.HasMeter) return;

        var bar = Bar(Width);
        bool warning = _facts.Mood == Mood.Attention && !SystemInformation.HighContrast;
        // Muted turns the theme around. Its bar is black on white, or white on black.
        var lit = _facts.Mood == Mood.Muted ? field.Text : Colors.Meter;
        MeterDrawing.Bar(g, bar, _meter, Color.FromArgb(56, field.Text),
            warning ? _meter.NearClipping ? Palette.WarningClip : Palette.WarningMeter : _meter.NearClipping ? Colors.NearClipping : lit,
            field.Text, DeviceDpi / 96.0);
        var label = new Rectangle(x, bar.Bottom + this.Px(5), width, this.Font(TextSize.Supporting).Height);
        TextRenderer.DrawText(g, _facts.MeterLabel, this.Font(TextSize.Supporting), label, field.Text, Scaling.Line | TextFormatFlags.EndEllipsis);
        string note = _facts.MeterNote.Length > 0 ? _facts.MeterNote : _meter.TooLoud ? "Too loud" : "";
        TextRenderer.DrawText(g, note, this.Font(TextSize.Supporting, _meter.TooLoud), label, field.Text, Scaling.Line | TextFormatFlags.Right);
    }

    protected override void Dispose(bool disposing)
    {
        if (disposing) _arrival.Dispose();
        base.Dispose(disposing);
    }
}

/// <summary>How one station on the way of the sound is drawn.</summary>
internal enum NodeLook { Off, Flowing, Ready, Muted, Problem }

/// <summary>The way of the sound, one station below the other.</summary>
internal abstract class RouteCard : Card
{
    protected RouteCard()
    {
        AccessibleRole = AccessibleRole.Grouping;
        AccessibleName = "The way of your sound";
    }

    private IEnumerable<PathRow> Rows => Controls.Cast<PathRow>();

    public override int HeightFor(int width) => Rows.Sum(r => r.HeightFor(width - 2 * this.Px(16))) + 2 * this.Px(6);

    protected override void OnLayout(LayoutEventArgs e)
    {
        int side = this.Px(16), y = this.Px(6);
        foreach (var row in Rows)
        {
            row.SetBounds(side, y, Width - 2 * side, row.HeightFor(Width - 2 * side));
            y = row.Bottom;
        }
        base.OnLayout(e);
    }
}

/// <summary>Speaker mode: playback device, connection, phone, its speaker or headphones.</summary>
internal sealed class SharePathCard : RouteCard
{
    private readonly PathRow _source = new(Glyph.Laptop), _link = new(Glyph.Wifi), _phone = new(Glyph.Phone), _output = new(Glyph.Speaker);

    public SharePathCard()
    {
        _source.Add(ChangeSource);
        Controls.AddRange([_source, _link, _phone, _output]);
    }

    public MicButton ChangeSource { get; } = new("&Change", ButtonLook.Soft, c => c.Card) { AccessibleName = "Change audio source" };

    public void Show(SpeakerFacts facts)
    {
        var flow = facts.Playing ? NodeLook.Flowing : NodeLook.Off;
        _source.Show(facts.SourceMissing || facts.Source is null ? NodeLook.Problem : flow, facts.SourceName, "Windows audio source",
            soundLeaves: facts.Playing, first: true);
        _link.Show(facts.Phase == SharingPhase.Reconnecting || (facts.WiFiProblem is not null && !facts.Linked) ? NodeLook.Problem : flow,
            "Wi-Fi", facts.LinkDetail, soundArrives: facts.Playing, soundLeaves: facts.Playing);
        _phone.Show(flow, facts.PhoneName, facts.PhoneDetail, soundArrives: facts.Playing, soundLeaves: facts.OutputWorks);
        _output.ShowIcon(facts.Active && facts.Muted ? Glyph.SpeakerOff : facts.PhoneOutput == "headphones" ? Glyph.Headphones : Glyph.Speaker);
        _output.Show(facts.OutputMissing ? NodeLook.Problem : facts.OutputWorks ? NodeLook.Flowing : NodeLook.Off,
            facts.OutputName, facts.OutputDetail, soundArrives: facts.OutputWorks, last: true);
        _source.ShowButton(ChangeSource);
        PerformLayout();
        Invalidate(true);
    }
}

/// <summary>Microphone mode: phone, connection, cable, call app.</summary>
internal sealed class PathCard : RouteCard
{
    private readonly PathRow _phone = new(Glyph.Phone), _link = new(Glyph.Wifi), _cable = new(Glyph.Cable), _app = new(Glyph.CallApp);

    public PathCard()
    {
        _phone.Add(PairAgain);
        _cable.Add(ChangeOutput);
        _cable.Add(ChooseOutput);
        Controls.AddRange([_phone, _link, _cable, _app]);
    }

    public MicButton PairAgain { get; } = new("&Pair again", ButtonLook.Link, c => c.Card);
    public MicButton ChangeOutput { get; } = new("&Change", ButtonLook.Soft, c => c.Card) { AccessibleName = "Change sound output" };
    public MicButton ChooseOutput { get; } = new("&Choose output", ButtonLook.Main, c => c.Card);

    public void Show(MainFacts facts)
    {
        bool live = facts.State == ReceiverState.Live, muted = facts.State == ReceiverState.Muted, bad = facts.OutputProblem is not null;
        bool reaches = live && !bad;                         // the sound gets to the output
        var flow = live ? NodeLook.Flowing : NodeLook.Off;
        _phone.Show(muted ? NodeLook.Muted : flow, facts.Phone ?? "", facts.PhoneDetail, soundLeaves: live, first: true);
        _link.ShowIcon((facts.Connected || facts.Lost) && facts.Bluetooth ? Glyph.Bluetooth : Glyph.Wifi);
        _link.Show(muted ? NodeLook.Ready : facts.Lost && !live ? NodeLook.Problem : flow, facts.LinkName, facts.LinkDetail,
            soundArrives: live, soundLeaves: reaches);
        _cable.Show(bad || !facts.IsCable ? NodeLook.Problem : flow, facts.OutputName, facts.OutputDetail, soundArrives: reaches);
        _app.Show(NodeLook.Off, "Your call app", "Set its microphone to CABLE Output. Duovaaz can\u2019t check it.", last: true, strong: "CABLE Output");
        _phone.ShowButton(facts.CanPair ? PairAgain : null);
        _cable.ShowButton(bad ? ChooseOutput : ChangeOutput);
        PerformLayout();
        Invalidate(true);
    }
}

/// <summary>One station. A screen reader reads it as one sentence.</summary>
internal sealed class PathRow : Block
{
    private NodeLook _look;
    private string _name = "", _detail = "", _strong = "";
    private bool _first, _last, _soundArrives, _soundLeaves;
    private Glyph _icon;
    private MicButton? _button;

    public PathRow(Glyph icon)
    {
        _icon = icon;
        AccessibleRole = AccessibleRole.StaticText;
    }

    public void ShowIcon(Glyph icon) => _icon = icon;

    public void Add(MicButton button)
    {
        button.Visible = false;
        Controls.Add(button);
    }

    public void ShowButton(MicButton? shown)
    {
        _button = shown;
        foreach (Control button in Controls) button.Visible = button == shown;
        PerformLayout();
    }

    public void Show(NodeLook look, string name, string detail, bool soundArrives = false, bool soundLeaves = false, bool first = false, bool last = false,
        string strong = "")
    {
        (_look, _name, _detail, _strong) = (look, name, detail, strong);
        (_soundArrives, _soundLeaves, _first, _last) = (soundArrives, soundLeaves, first, last);
        AccessibleName = $"{name}, {detail}";
    }

    private int TextWidth(int width) =>
        width - this.Px(34 + 12) - (_button is not null ? _button.GetPreferredSize(default).Width + this.Px(12) : 0);

    public override int HeightFor(int width) => Math.Max(this.Px(52),
        this.TextHeight(_name, TextSize.Body, true, TextWidth(width)) + this.TextHeight(_detail, TextSize.Supporting, false, TextWidth(width)) + this.Px(10));

    protected override void OnLayout(LayoutEventArgs e)
    {
        base.OnLayout(e);
        if (_button is null) return;
        var size = _button.GetPreferredSize(default);
        _button.SetBounds(Width - size.Width, (Height - size.Height) / 2, size.Width, size.Height);
    }

    protected override void OnPaint(PaintEventArgs e)
    {
        base.OnPaint(e);
        var g = e.Graphics;
        g.Clear(Colors.Card);
        float size = this.Px(34), top = (Height - size) / 2;
        var circle = new RectangleF(0, top, size, size);

        if (!_first) Connector(g, 0, top, _soundArrives);
        if (!_last) Connector(g, top + size, Height, _soundLeaves);

        var (back, ink) = _look switch
        {
            NodeLook.Flowing => (Colors.Signal, Colors.OnSignal),
            NodeLook.Muted => (Colors.Muted.Back, Colors.Muted.Text),
            NodeLook.Problem => (Colors.Attention.Back, Colors.Attention.Text),
            NodeLook.Ready => (Colors.Card, Colors.Text),
            _ => (Colors.Raised, Colors.Text),
        };
        using (var brush = new SolidBrush(back)) g.FillEllipse(brush, circle);
        if (_look == NodeLook.Ready || SystemInformation.HighContrast)
        {
            using var pen = new Pen(Colors.Text, this.Px(2));
            g.DrawEllipse(pen, RectangleF.Inflate(circle, -this.Px(1), -this.Px(1)));
        }
        float icon = this.Px(18);
        Shapes.Draw(g, _icon, new RectangleF((size - icon) / 2, top + (size - icon) / 2, icon, icon), ink);

        int x = this.Px(34 + 12), width = TextWidth(Width);
        int nameHeight = this.TextHeight(_name, TextSize.Body, true, width);
        int y = (Height - nameHeight - this.TextHeight(_detail, TextSize.Supporting, false, width)) / 2;
        TextRenderer.DrawText(g, _name, this.Font(TextSize.Body, true), new Rectangle(x, y, width, Height), Colors.Text, Scaling.Wrapped);
        DrawDetail(g, new Rectangle(x, y + nameHeight, width, Height));
    }

    /// <summary>One part of the detail may be bold. If the text needs several lines, all of it stays regular.</summary>
    private void DrawDetail(Graphics g, Rectangle area)
    {
        Font regular = this.Font(TextSize.Supporting), bold = this.Font(TextSize.Supporting, true);
        int at = _strong.Length > 0 ? _detail.IndexOf(_strong, StringComparison.Ordinal) : -1;
        if (at >= 0)
        {
            (string Text, Font Font)[] parts = [(_detail[..at], regular), (_strong, bold), (_detail[(at + _strong.Length)..], regular)];
            int[] widths = [.. parts.Select(p => TextRenderer.MeasureText(g, p.Text, p.Font, Size.Empty, Scaling.Line).Width)];
            if (widths.Sum() <= area.Width)
            {
                int x = area.X;
                for (int i = 0; i < parts.Length; x += widths[i++])
                    TextRenderer.DrawText(g, parts[i].Text, parts[i].Font, new Point(x, area.Y), Colors.Secondary, Scaling.Line);
                return;
            }
        }
        TextRenderer.DrawText(g, _detail, regular, area, Colors.Secondary, Scaling.Wrapped);
    }

    /// <summary>Half of the line to the next station. The other half belongs to the neighbour.</summary>
    private void Connector(Graphics g, float from, float to, bool flows)
    {
        float x = this.Px(17), dot = this.Px(2);
        using var brush = new SolidBrush(flows ? Colors.Signal : Colors.Outline);
        if (flows) g.FillRectangle(brush, x - dot / 2, from, dot, to - from);
        else for (float y = from; y < to; y += 2 * dot) g.FillRectangle(brush, x - dot / 2, y, dot, Math.Min(dot, to - y));
    }
}

/// <summary>
/// Louder or softer, with a measured level below: the volume boost of Microphone mode and the
/// send level of Speaker mode.
/// </summary>
internal sealed class LevelCard : Card
{
    private readonly MicButton _reset;
    private readonly string _title, _right;
    private readonly Func<int, string> _format;
    private MeterBallistics _meter = new();
    private string _left = "";
    private bool _tooLoud;

    /// <param name="usual">What Reset goes back to.</param>
    /// <param name="format">The value as the user reads it.</param>
    /// <param name="right">What the slider changes.</param>
    public LevelCard(string title, string sliderName, int least, int most, int usual, Func<int, string> format, string right)
    {
        (_title, _format, _right) = (title, format, right);
        _reset = new MicButton("&Reset", ButtonLook.Link, c => c.Card, strong: true) { AccessibleName = "Reset " + title.ToLowerInvariant() };
        Slider = new MicSlider { Minimum = least, Maximum = most, AccessibleName = sliderName };
        Slider.ValueChanged += (_, _) => Invalidate();
        _reset.Click += (_, _) => Slider.Value = usual;
        Controls.AddRange([Slider, _reset]);
    }

    public MicSlider Slider { get; }

    public static string Decibels(int value) => value == 0 ? "0 dB" : $"{(value > 0 ? "+" : "\u2212")}{Math.Abs(value)} dB";

    /// <param name="left">What the meter measures.</param>
    public void Show(int value, string left)
    {
        _left = left;
        if (Slider.Value != value) Slider.Value = value;
        Invalidate();
    }

    public void ShowLevel(MeterBallistics meter)
    {
        _meter = meter;
        if (_tooLoud == meter.TooLoud) Invalidate(Bar);
        else Invalidate();
        _tooLoud = meter.TooLoud;
    }

    private Rectangle Bar => new(this.Px(16), this.Px(9 + 34 + 34 + 6), Width - 2 * this.Px(16), this.Px(8));

    public override int HeightFor(int width) => this.Px(9 + 34 + 34 + 6 + 8 + 5 + 9) + this.Font(TextSize.Supporting).Height + this.Px(1);

    protected override void OnLayout(LayoutEventArgs e)
    {
        base.OnLayout(e);
        int side = this.Px(16);
        var size = _reset.GetPreferredSize(default);
        _reset.SetBounds(Width - side - size.Width, this.Px(9), size.Width, this.Px(34));
        Slider.SetBounds(side, this.Px(9 + 34), Width - 2 * side, this.Px(34));
    }

    protected override void OnPaint(PaintEventArgs e)
    {
        base.OnPaint(e);
        var g = e.Graphics;
        int side = this.Px(16);
        var heading = new Rectangle(side, this.Px(9), _reset.Left - side - this.Px(4), this.Px(34));
        var strong = this.Font(TextSize.Body, true);
        TextRenderer.DrawText(g, _title, strong, heading, Colors.Text, Scaling.Line | TextFormatFlags.VerticalCenter);
        TextRenderer.DrawText(g, _format(Slider.Value), strong, heading, Colors.Text, Scaling.Line | TextFormatFlags.VerticalCenter | TextFormatFlags.Right);

        MeterDrawing.Bar(g, Bar, _meter, Color.FromArgb(56, Colors.Text), _meter.NearClipping ? Colors.Warning : Colors.Signal,
            Colors.Text, DeviceDpi / 96.0);
        var label = new Rectangle(side, Bar.Bottom + this.Px(5), Bar.Width, this.Font(TextSize.Supporting).Height);
        TextRenderer.DrawText(g, _left, this.Font(TextSize.Supporting), label, Colors.Secondary, Scaling.Line);
        TextRenderer.DrawText(g, _meter.TooLoud ? "Too loud. Lower the boost." : _right,
            this.Font(TextSize.Supporting, _meter.TooLoud), label, _meter.TooLoud ? Colors.Text : Colors.Secondary, Scaling.Line | TextFormatFlags.Right);
    }
}

/// <summary>The three steps before the first use.</summary>
internal sealed class StepList : Block
{
    private static readonly (string Name, string Detail)[] Steps =
    [
        ("Virtual cable", "Only for Microphone mode. VB-CABLE is a separate program. Installing it may need an administrator and a restart."),
        ("Sound output", "Duovaaz sends to CABLE Input. Your call app listens to CABLE Output."),
        ("Phone", "Pair once with a QR code. It\u2019s remembered after that."),
    ];
    private bool[] _done = new bool[3];

    public StepList() => AccessibleRole = AccessibleRole.StaticText;

    public void Show(MainFacts facts)
    {
        _done = [facts.CableInstalled, facts.Output is not null && facts.OutputProblem is null, facts.Phone is not null];
        AccessibleName = string.Join(" ", Steps.Select((s, i) => $"Step {i + 1}, {s.Name}{(_done[i] ? ", done" : "")}. {s.Detail}"));
        Invalidate();
    }

    private int TextLeft => this.Px(42);
    private int StepHeight(int i, int width) => Math.Max(this.Px(28),
        this.Font(TextSize.Body, true).Height + this.TextHeight(Steps[i].Detail, TextSize.Supporting, false, width - TextLeft));

    public override int HeightFor(int width) => Enumerable.Range(0, 3).Sum(i => StepHeight(i, width)) + 2 * this.Px(14);

    protected override void OnPaint(PaintEventArgs e)
    {
        base.OnPaint(e);
        var g = e.Graphics;
        g.Clear(Colors.Background);
        int y = 0, size = this.Px(28);
        for (int i = 0; i < Steps.Length; i++)
        {
            var circle = new Rectangle(0, y, size, size);
            using (var brush = new SolidBrush(_done[i] ? Colors.Action : Colors.Raised)) g.FillEllipse(brush, circle);
            if (_done[i]) Shapes.Draw(g, Glyph.Check, RectangleF.Inflate(circle, -this.Px(5), -this.Px(5)), Colors.OnAction);
            else TextRenderer.DrawText(g, $"{i + 1}", this.Font(TextSize.Supporting, true), circle, Colors.Text,
                Scaling.Line | TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter);

            var (name, detail) = Steps[i];
            var strong = this.Font(TextSize.Body, true);
            TextRenderer.DrawText(g, name, strong, new Point(TextLeft, y), Colors.Text, Scaling.Line);
            if (_done[i])
                TextRenderer.DrawText(g, " (done)", this.Font(TextSize.Body),
                    new Point(TextLeft + TextRenderer.MeasureText(g, name, strong, Size.Empty, Scaling.Line).Width, y), Colors.Text, Scaling.Line);
            TextRenderer.DrawText(g, detail, this.Font(TextSize.Supporting), new Rectangle(TextLeft, y + strong.Height, Width - TextLeft, Height), Colors.Secondary, Scaling.Wrapped);
            y += StepHeight(i, Width) + this.Px(14);
        }
    }
}

/// <summary>The buttons at the end, and the reason if the test is not possible now.</summary>
internal sealed class ActionRow : Block
{
    private readonly ButtonRow _buttons;
    private string? _reason;

    public ActionRow()
    {
        _buttons = new ButtonRow(false, PairFirst, Test, Change, Diagnostics, Forget);
        Controls.Add(_buttons);
    }

    /// <summary>Speaker mode needs no cable, so nobody has to install one before pairing.</summary>
    public MicButton PairFirst { get; } = new("&Pair phone first", ButtonLook.Soft, c => c.Background);
    public MicButton Test { get; } = new("&Test microphone path", ButtonLook.Soft, c => c.Background);
    public MicButton Change { get; } = new("C&hange output", ButtonLook.Soft, c => c.Background);
    public MicButton Diagnostics { get; } = new("&Diagnostics", ButtonLook.Soft, c => c.Background);
    public MicButton Forget { get; } = new("&Forget phone", ButtonLook.Destructive, c => c.Background);

    /// <summary>False if there is nothing to press yet.</summary>
    public bool Any { get; private set; }

    public void Show(MainFacts facts)
    {
        _buttons.SetShown(PairFirst, facts.Setup && facts.Phone is null && facts.Stage is Stage.NeedsCable or Stage.NeedsOutput);
        _buttons.SetShown(Test, !facts.Setup || (facts.Output is not null && facts.OutputProblem is null));
        // Somebody without a virtual cable may still want to choose another output.
        _buttons.SetShown(Change, facts.Setup && facts.Stage != Stage.NeedsOutput);
        Change.Text = facts.Output is null ? "C&hoose an output" : "C&hange output";
        _buttons.SetShown(Diagnostics, !facts.Setup);
        _buttons.SetShown(Forget, facts.Phone is not null || facts.ForgetIncomplete);
        Any = true;
        Test.Enabled = facts.CanTest;
        _reason = facts.Setup ? null : facts.WhyNoTest;
        Test.AccessibleDescription = _reason;
        PerformLayout();
        _buttons.PerformLayout();
        Invalidate();
    }

    public override int HeightFor(int width) => _buttons.HeightFor(width)
        + (_reason is null ? 0 : this.Px(6) + this.TextHeight(_reason, TextSize.Supporting, false, width) + this.Px(2));

    protected override void OnLayout(LayoutEventArgs e)
    {
        base.OnLayout(e);
        _buttons.SetBounds(0, 0, Width, _buttons.HeightFor(Width));
    }

    protected override void OnPaint(PaintEventArgs e)
    {
        base.OnPaint(e);
        e.Graphics.Clear(Colors.Background);
        if (_reason is null) return;
        var area = new Rectangle(0, _buttons.Bottom + this.Px(6), Width, Height);
        TextRenderer.DrawText(e.Graphics, _reason, this.Font(TextSize.Supporting), area, Colors.Secondary, Scaling.Wrapped);
    }
}

/// <summary>The buttons at the end in Speaker mode. Stop is always at the same place.</summary>
internal sealed class ShareActions : Block
{
    private const string Note = "Your laptop can still play sound while sharing.";
    private readonly ButtonRow _buttons;

    public ShareActions()
    {
        AccessibleRole = AccessibleRole.Grouping;
        AccessibleName = Note;
        _buttons = new ButtonRow(false, Diagnostics, Stop, Forget) { Spread = true };
        Controls.Add(_buttons);
    }

    public MicButton Diagnostics { get; } = new("&Diagnostics", ButtonLook.Soft, c => c.Background);
    public MicButton Stop { get; } = new("&Stop sharing", ButtonLook.Destructive, c => c.Background);
    public MicButton Forget { get; } = new("&Forget phone", ButtonLook.Destructive, c => c.Background);

    public void Show(SpeakerFacts facts)
    {
        _buttons.SetShown(Stop, facts.Active);
        _buttons.SetShown(Forget, !facts.Active && (facts.Phone is not null || facts.ForgetIncomplete));
        _buttons.PerformLayout();
    }

    public override int HeightFor(int width) => _buttons.HeightFor(width) + this.Px(10) + this.TextHeight(Note, TextSize.Supporting, false, width);

    protected override void OnLayout(LayoutEventArgs e)
    {
        base.OnLayout(e);
        _buttons.SetBounds(0, 0, Width, _buttons.HeightFor(Width));
    }

    protected override void OnPaint(PaintEventArgs e)
    {
        base.OnPaint(e);
        e.Graphics.Clear(Colors.Background);
        var area = new Rectangle(0, _buttons.Bottom + this.Px(10), Width, Height);
        TextRenderer.DrawText(e.Graphics, Note, this.Font(TextSize.Supporting), area, Colors.Secondary, Scaling.Wrapped);
    }
}
