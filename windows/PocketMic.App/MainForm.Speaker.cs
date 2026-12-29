using Microsoft.Win32;
using PocketMic.App.Ui;
using PocketMic.Core.Audio;
using PocketMic.Core.Protocol;
using PocketMic.Core.Server;
using PocketMic.Core.Speaker;

namespace PocketMic.App;

/// <summary>
/// Speaker mode in the window. Sound is only recorded after the user pressed Start sharing in
/// the question of <see cref="AskToShare"/>. The rules behind it are in <see cref="SpeakerSharing"/>.
/// </summary>
internal sealed partial class MainForm
{
    private UseMode _mode;
    private volatile bool _sharingChanged;
    private Dialog? _shareQuestion, _shareDiagnostics;
    private Readings? _shareReadings;
    private string? _askedAbout, _announced;

    private void ConnectSpeakerMode()
    {
        View.SendLevel.Value = _host.Settings.SendLevel;
        View.SendLevel.ValueChanged += (_, _) => Save(_host.Settings with { SendLevel = View.SendLevel.Value });
        View.ModeChosen += ChooseMode;
        View.ShareSound += AskToShare;
        View.ChooseSource += ChooseSource;
        View.DeclineRequest += () => { _host.Sharing.Decline(_host.Sharing.Status.Session); UpdateTexts(); };
        View.StopSharing += () => { _host.Sharing.Stop(); UpdateTexts(); };
        View.ShareDiagnostics += ShowShareDiagnostics;
        _tray.BalloonTipClicked += (_, _) => ShowWindow();
        _host.Sharing.Changed += OnSharingChanged;
        SystemEvents.PowerModeChanged += OnPowerChanged;
    }

    private void DisconnectSpeakerMode()
    {
        _host.Sharing.Changed -= OnSharingChanged;
        SystemEvents.PowerModeChanged -= OnPowerChanged;     // it would keep this window alive forever
    }

    private void OnSharingChanged() => _sharingChanged = true;

    /// <summary>After sleep somebody else may sit here. Sharing never continues by itself then.</summary>
    private void OnPowerChanged(object? sender, PowerModeChangedEventArgs e)
    {
        if (e.Mode == PowerModes.Suspend) _host.Sharing.Stop();
    }

    // ---------- Mode ----------

    /// <summary>Changes only what the window shows, and remembers it.</summary>
    private void ChooseMode(UseMode mode)
    {
        if (_mode == mode || _host.Sharing.Status.IsActive || _host.Server.State != ReceiverState.Waiting) return;
        _mode = mode;
        _host.Sharing.Acknowledge();
        UpdateTexts();
        Save(_host.Settings with { Mode = mode });
    }

    /// <summary>The phone may have started the other mode. The window always shows what is really going on.</summary>
    private void FollowTheSession(ReceiverState state, SharingStatus sharing)
    {
        var mode = sharing.IsActive ? UseMode.Speaker : state != ReceiverState.Waiting ? UseMode.Microphone : _mode;
        if (mode != _mode)
        {
            _mode = mode;
            Save(_host.Settings with { Mode = mode });
        }
        // The question belongs to one session. An answer must never count for another one.
        if (_shareQuestion is not null && OpenDialog == _shareQuestion && sharing.Session != _askedAbout) CloseDialog();
        if (sharing.Phase != SharingPhase.Asked || sharing.Session == _announced) return;
        _announced = sharing.Session;
        // No name of a phone here, because Windows may show this on the lock screen.
        if (!Visible || WindowState == FormWindowState.Minimized)
            _tray.ShowBalloonTip(10_000, "Share audio?", "Your phone asks to hear this laptop. Open Duovaaz to answer.", ToolTipIcon.Info);
    }

    private SpeakerFacts ShareFacts(SharingStatus status)
    {
        var (chosen, name) = ChosenSource();
        var phone = status.Phone;
        bool ownSource = status.Phase is not (SharingPhase.Idle or SharingPhase.Asked or SharingPhase.NeedsSource);
        return new SpeakerFacts(status.Phase, _host.Devices.Device?.Name, ownSource ? status.Source?.Name ?? name : name, _host.Settings.SendLevel)
        {
            SourceMissing = status.Phase == SharingPhase.NeedsSource ? status.SourceMissing : !ownSource && chosen is null && name is not null,
            SourceProblem = status.CaptureProblem,
            PhoneState = phone?.State,
            Muted = phone?.Muted == true,
            PhoneOutput = phone?.Output,
            PhoneVolume = phone?.Volume,
            PhoneReachable = status.PhoneReachable,
            SecondsLeft = status.TimeLeft is { } left ? (int)Math.Ceiling(left.TotalSeconds) : null,
            Ended = status.Ended,
            EndedIn = status.EndedIn,
            WiFiProblem = WiFiProblem,
            PairingProblem = _host.Devices.ForgetIncomplete
                ? "The forgotten phone could connect again after a restart. Press Forget phone once more." : _host.Devices.Problem,
            ForgetIncomplete = _host.Devices.ForgetIncomplete && !_forgetting,
        };
    }

    private string? WiFiProblem => _host.Settings.WiFiEnabled ? _host.WiFi.Problem : "Off";

    // ---------- Source and permission ----------

    /// <summary>
    /// What the user chose, or what Windows plays into now as a suggestion. A chosen device that
    /// is gone is never replaced. Then there is only its name.
    /// </summary>
    private (AudioDevice? Device, string? Name) ChosenSource()
    {
        string? wanted = _host.Settings.SourceId ?? _suggestedSource;
        var device = _sources.FirstOrDefault(d => d.Id == wanted);
        return (device, device?.Name ?? (_host.Settings.SourceId is null ? null : _host.Settings.SourceName ?? "Saved output"));
    }

    private IReadOnlyList<AudioDevice> _sources = [];
    private string? _suggestedSource;

    private void ChooseSource()
    {
        LoadDevices();
        var status = _host.Sharing.Status;
        Ask(Dialogs.Sources(_sources, status.Source?.Id ?? ChosenSource().Device?.Id, device =>
        {
            CloseDialog();
            if (!Save(_host.Settings with { SourceId = device.Id, SourceName = device.Name })) return;
            var now = _host.Sharing.Status;
            bool sameSession = now.Session == status.Session, sameSource = now.Source?.Id == device.Id;
            if (sameSession && now.IsActive && !sameSource)
            {
                // Nobody agreed to the new source yet, and the old one is not wanted anymore.
                if (now.Phase == SharingPhase.Invited) _host.Sharing.Stop(); else _host.Sharing.ReleaseSource();
                AskToShare();
            }
            UpdateTexts();
        }, CloseDialog));
    }

    /// <summary>Says exactly what will be shared, and with whom. Nothing is recorded before Start sharing.</summary>
    private void AskToShare()
    {
        LoadDevices();
        if (ChosenSource().Device is not { } source || _host.Devices.Device is not { } phone)
        {
            ChooseSource();
            return;
        }
        string? session = _askedAbout = _host.Sharing.Status.Session;
        _shareQuestion = Dialogs.Share(phone.Name, source.Name, () =>
        {
            CloseDialog();
            // From now on this device is the choice of the user, also if Windows uses another one later.
            if (_host.Settings.SourceId != source.Id && !Save(_host.Settings with { SourceId = source.Id, SourceName = source.Name })) return;
            if (session is null) _host.Sharing.Invite(source); else _host.Sharing.Approve(session, source);
            UpdateTexts();
        }, () =>
        {
            CloseDialog();
            _host.Sharing.Decline(session);
            UpdateTexts();
        });
        Ask(_shareQuestion);
    }

    // ---------- Stop and quit ----------

    private void StopFromMenu()
    {
        if (_host.Sharing.Status.IsActive) _host.Sharing.Stop();
        else _host.Server.Disconnect("disconnected on the laptop");
        UpdateTexts();
    }

    private void AskToQuit()
    {
        void Quit()
        {
            _quitting = true;
            Close();
        }
        if (!_host.Sharing.Status.IsActive)
        {
            Quit();
            return;
        }
        ShowWindow();
        Ask(Dialogs.StopAndQuit(_host.Devices.Device?.Name ?? "the phone", Quit, CloseDialog));
    }

    // ---------- Diagnostics ----------

    private void ShowShareDiagnostics()
    {
        _shareReadings = new Readings { Behind = Dialog.OnCard };
        _shareReadings.Show(ShareDiagnostics());
        Ask(_shareDiagnostics = Dialogs.Diagnostics(_shareReadings, CopyDetails, CloseDialog));
    }

    private void RefreshShareDiagnostics()
    {
        if (_shareDiagnostics is null || OpenDialog != _shareDiagnostics || !_shareReadings!.Show(ShareDiagnostics())) return;
        _shareDiagnostics.PerformLayout();
        _shareDiagnostics.Parent?.PerformLayout();
        FitHeight();
    }

    private List<Reading> ShareDiagnostics()
    {
        const string none = "\u2013";
        var status = _host.Sharing.Status;
        var facts = ShareFacts(status);
        var (phone, n) = (status.Phone, status.Numbers);
        string Ms(double? value) => value is { } ms ? $"{ms:F0} ms" : none;
        var rows = new List<Reading>
        {
            new("Session", facts.Title),
            new("Phone", facts.Phone ?? "None"),
            new("Transport", WiFiProblem is { } problem ? $"Wi-Fi, {problem}" : $"Wi-Fi, ready on port {_host.WiFi.Port}"),
        };
        rows.AddRange(TcpTransport.LocalAddresses().Select(a => new Reading("Address", $"{a.Address} ({a.Adapter})")));
        rows.AddRange([
            new("Source", facts.SourceMissing ? "Disconnected" : facts.Source ?? "None"),
            new("Phone output", phone is null ? none : facts.OutputMissing ? "Disconnected" : facts.OutputName),
            new("Phone volume", phone is null ? none : $"{phone.Volume}%"),
            new("Sent, dropped before sending", $"{n.Frames * AudioFormat.FrameMs / 1000.0:F0} s, {n.Dropped * AudioFormat.FrameMs} ms"),
            new("Waiting to be sent", $"{n.Waiting * AudioFormat.FrameMs} ms"),
            new("Buffer on the phone", Ms(phone?.BufferMs)),
            new("Phone output delay, estimate", Ms(phone?.OutputMs)),
            new("Lost, gaps, skipped", phone is null ? none : $"{phone.Lost}, {phone.Underflows}, {phone.DroppedMs:F0} ms"),
            new("Round trip", Ms(_host.Server.SpeakerRoundTripMs)),
            new("Clock correction", phone is null ? none : $"{phone.Ppm:F0} ppm"),
            new("Start: source, first sound, playing", $"{Ms(n.CaptureOpenMs)}, {Ms(n.FirstFrameMs)}, {Ms(n.FirstPlayingMs)}"),
        ]);
        return rows;
    }
}
