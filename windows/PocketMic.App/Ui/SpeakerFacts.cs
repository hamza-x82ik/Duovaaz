using PocketMic.Core.Speaker;

namespace PocketMic.App.Ui;

/// <summary>
/// Everything the main window shows in Speaker mode, as plain values. It never says that the
/// phone plays unless the phone itself has reported it.
/// </summary>
/// <param name="Phone">Name of the paired phone, or null.</param>
/// <param name="Source">Full name of the playback device to share, or null if there is none.</param>
/// <param name="SendLevel">In percent.</param>
internal sealed record SpeakerFacts(SharingPhase Phase, string? Phone, string? Source, int SendLevel) : WindowFacts
{
    /// <summary>The device is not in the list of Windows any more.</summary>
    public bool SourceMissing { get; init; }

    /// <summary>Why it could not be captured, if it is still there.</summary>
    public string? SourceProblem { get; init; }

    /// <summary>The state from the last REPORT of the phone, or null.</summary>
    public string? PhoneState { get; init; }
    public bool Muted { get; init; }

    /// <summary>"speaker", "headphones" or null, as in protocol/v2.md.</summary>
    public string? PhoneOutput { get; init; }
    public int? PhoneVolume { get; init; }

    /// <summary>The phone has a connection in Speaker mode.</summary>
    public bool PhoneReachable { get; init; }

    /// <summary>Until a question or a lost connection ends the session.</summary>
    public int? SecondsLeft { get; init; }
    public string? Ended { get; init; }
    public SharingPhase? EndedIn { get; init; }

    /// <summary>Wi-Fi cannot be used now. Bluetooth is too slow for this mode.</summary>
    public string? WiFiProblem { get; init; }
    public string? PairingProblem { get; init; }
    public bool ForgetIncomplete { get; init; }

    public bool Active => Phase != SharingPhase.Idle;

    /// <summary>The phone confirmed that its audio hardware works on the sound.</summary>
    public bool Playing => Phase == SharingPhase.Sharing;
    private bool VolumeOff => Playing && !Muted && PhoneVolume == 0;
    private bool LevelZero => Playing && !Muted && !VolumeOff && SendLevel == 0;
    private bool Quiet => Playing && !Muted && !VolumeOff && !LevelZero && PhoneState == "quiet";
    private bool NoSource => SourceMissing || Source is null;
    private bool HasPairingProblem => !Active && PairingProblem is not null;

    public override Mood Mood => Phase switch
    {
        SharingPhase.Sharing => Muted || VolumeOff ? Mood.Muted : Mood.Live,
        SharingPhase.Paused or SharingPhase.NeedsSource or SharingPhase.Reconnecting => Mood.Attention,
        SharingPhase.Idle when HasPairingProblem || (Phone is not null && NoSource) => Mood.Attention,
        _ => Mood.Idle,
    };

    public override string Title => Phase switch
    {
        SharingPhase.Idle => HasPairingProblem ? "Pairing problem" : Phone is null ? "Pair phone" : NoSource ? "Source missing" : EndedText is null ? "Ready" : "Stopped",
        SharingPhase.Invited => "Waiting",
        SharingPhase.Asked => "Share audio?",
        SharingPhase.Connecting => "Connecting",
        SharingPhase.Sharing => Muted ? "Muted" : VolumeOff ? "Volume off" : LevelZero ? "Level at zero" : Quiet ? "Quiet" : "Sharing",
        SharingPhase.NeedsSource => SourceMissing ? "Source missing" : "Paused",
        SharingPhase.Paused => "Paused",
        _ => "Reconnecting",
    };

    public override string Detail => Phase switch
    {
        SharingPhase.Idle => HasPairingProblem ? PairingProblem! : Phone is null ? "Connect your phone to use it as a speaker."
            : Source is null ? "Windows has no sound output right now. Connect one to share its sound."
            : SourceMissing ? "The selected output is not connected. Choose another to continue."
            : EndedText ?? $"Choose a source, then start sharing with {Phone}.",
        SharingPhase.Invited => PhoneReachable ? $"Accept the invitation on {Phone}." : $"Open Duovaaz on {Phone}, choose Speaker and accept the invitation.",
        SharingPhase.Asked => $"{Phone} wants to hear this device. All sounds on the selected output will be shared.",
        SharingPhase.Connecting => $"Waiting for {Phone} to be ready.",
        SharingPhase.Sharing => Muted ? $"{Phone} is muted. Audio sharing is still on."
            : VolumeOff ? $"{Phone} playback volume is zero."
            : LevelZero ? "Raise the send level to share sound."
            : Quiet ? "Still sharing. Nothing is playing on this laptop."
            : $"Sending audio to {Phone} over Wi-Fi.",
        SharingPhase.NeedsSource => !SourceMissing ? "Nothing is shared now. Choose a source to continue."
            : SourceProblem ?? "The selected output disconnected. Choose another to continue.",
        SharingPhase.Paused => PhoneState switch
        {
            "call" => $"A call interrupted playback on {Phone}.",
            "no_output" => $"{Phone} needs a new audio output.",
            _ => $"Another app interrupted playback on {Phone}.",
        },
        _ => $"Waiting for {Phone}. Sharing is paused.",
    };

    /// <summary>Only an end that the user did not cause needs an explanation.</summary>
    private string? EndedText => Ended switch
    {
        null => null,
        "timeout" when EndedIn == SharingPhase.Reconnecting => $"{Phone} was out of reach for 60 seconds. Sharing is off.",
        "timeout" when EndedIn == SharingPhase.Invited => $"The invitation was not accepted on {Phone}. Nothing was shared.",
        "timeout" => $"The request from {Phone} ended. Nothing was shared.",
        "declined" => $"The invitation was declined on {Phone}. Nothing was shared.",
        "busy" => $"{Phone} is busy. Nothing was shared.",
        "unknown" => $"Duovaaz was restarted on {Phone}. Sharing is off.",
        _ => $"{Phone} could not play the sound. Sharing is off.",
    };

    public override string? NextStep => Phase switch
    {
        SharingPhase.Idle when Phone is null => "&Pair phone",
        SharingPhase.Idle or SharingPhase.NeedsSource when NoSource || Active => "&Choose source",
        SharingPhase.Idle => "&Start sharing",
        SharingPhase.Asked => "&Review request",
        _ => null,
    };

    public override string? OtherStep => Phase == SharingPhase.Asked ? "D&ecline" : null;
    public override bool HasMeter => NextStep is null && Phase != SharingPhase.Invited;
    public override string MeterLabel => $"Sent to {Phone}";
    public override string MeterNote => Quiet ? "Quiet right now"
        : Phase == SharingPhase.Reconnecting && SecondsLeft is { } left ? $"Stops trying in {left / 60}:{left % 60:00}" : "";
    public override int BandHeight => 169;
    public override string IconName => "speaker-" + Mood switch
    {
        Mood.Live => "live", Mood.Muted => "muted", Mood.Attention => "problem", _ => "waiting",
    };
    public override string StopText => "&Stop sharing";
    public override bool CanStop => Active;
    public override bool HasModes => Phone is not null;
    public override bool CanSwitch => !Active;

    // The way of the sound
    public string SourceName => NoSource ? "Unavailable" : Source!;

    /// <summary>The connection carries a session, also if nothing is played at the moment.</summary>
    public bool Linked => Active ? Playing || Phase is SharingPhase.Paused or SharingPhase.NeedsSource or SharingPhase.Connecting : PhoneReachable;
    public string LinkDetail => Phase == SharingPhase.Reconnecting ? "Connection lost"
        : WiFiProblem is not null && !Linked ? "Not available. Diagnostics tells why."
        : Linked ? "Connected, encrypted" : "Local network";
    public string PhoneName => Phone ?? "No phone paired";
    public string PhoneDetail => Playing ? "Receiving audio" : Phone is null ? "Pair once with a QR code" : "Paired";
    public bool OutputMissing => PhoneState == "no_output";
    public string OutputName => OutputMissing ? "Output missing"
        : PhoneOutput switch { "headphones" => "Headphones", "speaker" => "Phone speaker", _ => "Phone output" };
    public string OutputDetail => Muted && Active ? "Muted on the phone"
        : !Playing ? "Not playing"
        : VolumeOff ? "Volume is at zero"
        : LevelZero || Quiet ? "Silent, nothing to play" : "Playing on the phone";

    /// <summary>Sound reaches the ears, or would if there were some.</summary>
    public bool OutputWorks => Playing && !Muted && !VolumeOff;
}
