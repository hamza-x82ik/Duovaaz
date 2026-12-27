using System.Security.Cryptography;
using PocketMic.Core.Audio;
using PocketMic.Core.Protocol;

namespace PocketMic.Core.Speaker;

public enum SharingPhase
{
    /// <summary>No session. Nothing is captured.</summary>
    Idle,

    /// <summary>The laptop asked. The phone's user has not answered yet.</summary>
    Invited,

    /// <summary>The phone asked. The laptop's user has not answered yet.</summary>
    Asked,

    /// <summary>Both agreed. The phone has not confirmed yet that it plays.</summary>
    Connecting,

    /// <summary>The phone confirmed that its audio hardware consumes the sound.</summary>
    Sharing,

    /// <summary>The phone cannot play now, for example during a call. Nothing is captured.</summary>
    Paused,

    /// <summary>The source is gone or was changed. Nothing is captured until the user approves one.</summary>
    NeedsSource,

    /// <summary>The phone is out of reach. Nothing is captured.</summary>
    Reconnecting,
}

/// <summary>One moment of Speaker mode, for the window and the diagnostics.</summary>
public sealed record SharingStatus(SharingPhase Phase)
{
    /// <summary>Has to be given back with an answer, so that a late click cannot answer a newer question.</summary>
    public string? Session { get; init; }
    public AudioDevice? Source { get; init; }
    public bool SourceMissing { get; init; }
    public ReportMessage? Phone { get; init; }

    /// <summary>The phone has a connection for Speaker mode, so an invitation reaches it.</summary>
    public bool PhoneReachable { get; init; }

    /// <summary>Until an unanswered question or a lost connection ends the session.</summary>
    public TimeSpan? TimeLeft { get; init; }

    /// <summary>Why the last session ended, one of the words from protocol/v2.md. Null after Stop.</summary>
    public string? Ended { get; init; }

    /// <summary>What was going on when it ended.</summary>
    public SharingPhase? EndedIn { get; init; }

    /// <summary>Why the sound could not be captured, for the user.</summary>
    public string? CaptureProblem { get; init; }
    public SharingNumbers Numbers { get; init; } = new();

    public bool IsActive => Phase != SharingPhase.Idle;
}

/// <summary>Measurements of the current or last session.</summary>
public sealed record SharingNumbers
{
    public long Frames { get; init; }
    public long Dropped { get; init; }
    public int Waiting { get; init; }

    /// <summary>From the agreement of both sides until the device was open.</summary>
    public double? CaptureOpenMs { get; init; }

    /// <summary>From the agreement of both sides until the first frame was handed to the network.</summary>
    public double? FirstFrameMs { get; init; }

    /// <summary>From the agreement of both sides until the phone reported that it plays.</summary>
    public double? FirstPlayingMs { get; init; }
}

/// <summary>One connection to a phone in Speaker mode.</summary>
public interface ISpeakerLink
{
    Outbox Out { get; }
}

/// <summary>
/// Decides when the sound of this laptop may be captured and sent. This is the only class that
/// starts a capture, and it does so in one place, <see cref="StartIfAllowed"/>: both people have
/// agreed, this very source was approved, the phone is connected and it can play.
/// All methods can be called from any thread and never wait for the network or a device.
/// </summary>
public sealed class SpeakerSharing(ISystemAudio audio, Action<string> log, TimeProvider? time = null) : IDisposable
{
    public static readonly TimeSpan AnswerTime = TimeSpan.FromSeconds(60), ReturnTime = TimeSpan.FromSeconds(60);
    public const int DefaultLevel = 85;

    private enum State { Idle, Invited, Asked, Agreed, Away }

    private readonly TimeProvider _time = time ?? TimeProvider.System;
    private readonly Lock _lock = new();
    private State _state;
    private string? _session;
    private ISpeakerLink? _link;
    private AudioDevice? _source;                               // approved by the user for this session
    private bool _sourceMissing;
    private ReportMessage? _report;
    private bool _reported;                                     // on this connection
    private SoundCapture? _capture;
    private uint _stream, _sequence;
    private ulong _index;
    private long? _deadline;
    private Timer? _timer;
    private string? _ended, _problem;
    private SharingPhase? _endedIn;
    private long _agreedAt, _droppedBefore;
    private SharingNumbers _numbers = new();
    private volatile float _level = DefaultLevel / 100f;
    private bool _closed;

    /// <summary>Raised on any thread when <see cref="Status"/> may have changed.</summary>
    public event Action? Changed;

    /// <summary>How loud the sound is sent, from 0 to 1. It does not change the laptop's own volume.</summary>
    public float Level { get => _level; set => _level = Math.Clamp(value, 0, 1); }

    public SharingStatus Status
    {
        get
        {
            lock (_lock)
            {
                var phase = _state switch
                {
                    State.Idle => SharingPhase.Idle,
                    State.Invited => SharingPhase.Invited,
                    State.Asked => SharingPhase.Asked,
                    State.Away => SharingPhase.Reconnecting,
                    _ when _source is null => SharingPhase.NeedsSource,
                    _ when _report is { IsPaused: true } => SharingPhase.Paused,
                    _ when _capture is not null && _report is { IsPlaying: true } => SharingPhase.Sharing,
                    _ => SharingPhase.Connecting,
                };
                return new SharingStatus(phase)
                {
                    Session = _session, Source = _source, SourceMissing = _sourceMissing, Phone = _report,
                    PhoneReachable = _link is not null, Ended = _ended, EndedIn = _endedIn, CaptureProblem = _problem, Numbers = NumbersLocked(),
                    TimeLeft = _deadline is { } end ? TimeSpan.FromSeconds(Math.Max(0, (end - _time.GetTimestamp()) / (double)_time.TimestampFrequency)) : null,
                };
            }
        }
    }

    private SharingNumbers NumbersLocked() => _numbers with
    {
        Dropped = _link is null ? _numbers.Dropped : _link.Out.Dropped - _droppedBefore,
        Waiting = _link?.Out.Frames ?? 0,
        CaptureOpenMs = _numbers.CaptureOpenMs ?? _capture?.OpenedMs,
    };

    /// <summary>The loudest sound since the last call, before and after the send level.</summary>
    public (AudioLevel Source, AudioLevel Sent) TakeLevels()
    {
        SoundCapture? capture;
        lock (_lock) capture = _capture;
        return capture?.TakeLevels() ?? default;
    }

    /// <summary>Completes when no playback device is open anymore. Only for the tests and for quitting.</summary>
    internal Task Released { get; private set; } = Task.CompletedTask;

    // ---- What the laptop's user does ----

    /// <summary>The user read what will be shared, chose this source and pressed Start sharing.</summary>
    public void Invite(AudioDevice source)
    {
        lock (_lock)
        {
            if (_state != State.Idle || _closed) return;
            BeginLocked(State.Invited, NewSession());
            _source = source;
            _deadline = After(AnswerTime);
            _link?.Out.Message(Ask());
        }
        log("The phone was invited to play the sound of this laptop.");
        Notify();
    }

    /// <summary>The user agreed to share this source. Returns false if the question is outdated or its time is over.</summary>
    public bool Approve(string? session, AudioDevice source)
    {
        bool expired;
        lock (_lock)
        {
            if (session is null || session != _session || _closed) return false;
            expired = ExpireLocked();
            if (!expired)
            {
                if (_state == State.Asked)
                {
                    _state = State.Agreed;
                    _deadline = null;
                    _agreedAt = _time.GetTimestamp();
                }
                else if (_state is not (State.Agreed or State.Away) || _source is not null) return false;
                _source = source;
                _sourceMissing = false;
                _problem = null;
                StartIfAllowed();
            }
        }
        if (!expired) log("Sharing was approved.");
        Notify();
        return !expired;
    }

    /// <summary>
    /// The user wants another source. The old one is not captured anymore from this moment on, and
    /// the new one only after <see cref="Approve"/>.
    /// </summary>
    public void ReleaseSource()
    {
        lock (_lock)
        {
            if (_state is not (State.Agreed or State.Away)) return;
            LoseSourceLocked(missing: false);
        }
        Notify();
    }

    /// <summary>Ends whatever is going on. No sound is captured or sent after this method returns.</summary>
    public void Stop() => End(null, "stopped");

    /// <summary>The user refused, or gave up during a session. Does nothing if that session is over.</summary>
    public void Decline(string? session)
    {
        if (session is not null) End(session, "declined");
    }

    /// <summary>The user has read how the last session ended.</summary>
    public void Acknowledge()
    {
        lock (_lock) (_ended, _endedIn) = (null, null);
        Notify();
    }

    /// <summary>Another use of the phone took over, or the pairing is gone.</summary>
    internal void Interrupt(string reason) => End(null, reason);

    private void End(string? session, string reason)
    {
        lock (_lock)
        {
            if (_state == State.Idle || (session is not null && session != _session)) return;
            FinishLocked(reason == "declined" && _state != State.Asked ? "stopped" : reason, tellPhone: true);
            if (reason == "declined") (_ended, _endedIn) = (null, null);   // the user knows that
        }
        Notify();
    }

    // ---- What the phone does ----

    internal void Connected(ISpeakerLink link, string? resume)
    {
        lock (_lock)
        {
            if (_closed) return;
            if (_link is not null) LoseLinkLocked();
            ExpireLocked();                                     // a phone that returns too late finds no session
            _link = link;
            _reported = false;
            _droppedBefore = link.Out.Dropped;
            if (resume is not null && (resume != _session || _state != State.Away))
                link.Out.Message(Reason(MessageType.End, resume, "unknown"));
            if (_state == State.Away)
            {
                if (resume == _session)
                {
                    _state = State.Agreed;
                    _deadline = null;
                    // The phone waits for a source as well. It has to know that again.
                    if (_source is null) link.Out.Message(Hold());
                }
                else FinishLocked("unknown", tellPhone: false);   // the phone was restarted
            }
            else if (_state == State.Invited) link.Out.Message(Ask());
        }
        Notify();
    }

    internal void Disconnected(ISpeakerLink link)
    {
        lock (_lock)
        {
            if (_link != link) return;                          // a newer connection has taken over
            LoseLinkLocked();
        }
        Notify();
    }

    private void LoseLinkLocked()
    {
        if (_state == State.Asked) FinishLocked("timeout", tellPhone: false);   // the phone asks again when it is back
        if (_state == State.Agreed)
        {
            StopCaptureLocked();
            _state = State.Away;
            _deadline = After(ReturnTime);
        }
        _numbers = NumbersLocked();
        _link = null;
        _reported = false;
    }

    /// <exception cref="ProtocolException">The message does not belong into Speaker mode.</exception>
    internal void Receive(ISpeakerLink link, Frame frame)
    {
        lock (_lock)
        {
            if (_link != link) return;
            ExpireLocked();                                     // an ACCEPT that comes too late finds no session
            switch (frame.Type)
            {
                case MessageType.Ask:
                    PhoneAsksLocked(Name(MessageJson.Decode(frame, MessageJson.Default.SessionMessage).Session));
                    break;
                case MessageType.Accept:
                    string accepted = Name(MessageJson.Decode(frame, MessageJson.Default.SessionMessage).Session);
                    if (_state == State.Invited && accepted == _session)
                    {
                        _state = State.Agreed;
                        _deadline = null;
                        _agreedAt = _time.GetTimestamp();
                        StartIfAllowed();
                    }
                    else if (accepted != _session) link.Out.Message(Reason(MessageType.End, accepted, "unknown"));
                    break;
                case MessageType.Report:
                    var report = MessageJson.Decode(frame, MessageJson.Default.ReportMessage);
                    if (report.Session != _session || _state is not (State.Asked or State.Agreed)) break;
                    _report = report;
                    _reported = true;
                    // No sound may wait here for the end of a phone call.
                    if (report.IsPaused) StopCaptureLocked();
                    else StartIfAllowed();
                    if (report.IsPlaying && _capture is not null && _numbers.FirstPlayingMs is null)
                        _numbers = _numbers with { FirstPlayingMs = SinceAgreed() };
                    break;
                case MessageType.Mark:
                    var mark = MessageJson.Decode(frame, MessageJson.Default.MarkMessage);
                    if (mark.Session == _session && _state == State.Agreed)
                        link.Out.Mark(MessageJson.Encode(MessageType.Mark, mark, MessageJson.Default.MarkMessage));
                    break;
                case MessageType.End:
                    var end = MessageJson.Decode(frame, MessageJson.Default.ReasonMessage);
                    if (_state != State.Idle && end.Session == _session) FinishLocked(end.Reason ?? "stopped", tellPhone: false);
                    break;
                default:
                    throw new ProtocolException($"Unexpected {frame.Type} message.");
            }
        }
        Notify();
    }

    private void PhoneAsksLocked(string session)
    {
        if (session == _session && _state != State.Idle) return;
        if (_state is State.Agreed or State.Away || _closed)
        {
            _link!.Out.Message(Reason(MessageType.End, session, "busy"));
            return;
        }
        // Both asked at the same time, or the phone replaced its own question. The newest one from the phone counts.
        if (_state != State.Idle) FinishLocked("replaced", tellPhone: true);
        BeginLocked(State.Asked, session);
        _deadline = After(AnswerTime);
        log("The phone asks for the sound of this laptop.");
    }

    // ---- The capture ----

    /// <summary>The only place that opens a playback device.</summary>
    private void StartIfAllowed()
    {
        if (_state != State.Agreed || _source is not { } source || _link is not { } link || _closed) return;
        if (!_reported || _report is null or { IsPaused: true } || _capture is not null) return;
        _stream++;
        (_sequence, _index) = (0, 0);
        link.Out.ClearSound();
        link.Out.Message(MessageJson.Encode(MessageType.Start,
            new StartMessage(_session!, _stream, "pcm16", FrameMaker.Rate, 2, AudioFormat.FrameMs), MessageJson.Default.StartMessage));
        _capture = new SoundCapture(audio, source.Id, () => _level, OnFrame, OnCaptureEnded);
        Released = _capture.Released;
    }

    private void StopCaptureLocked()
    {
        if (_capture is null) return;
        _numbers = _numbers with { CaptureOpenMs = _numbers.CaptureOpenMs ?? _capture.OpenedMs };
        _capture.Stop();
        _capture = null;
        _link?.Out.ClearSound();
    }

    private void OnFrame(SoundCapture sender, short[] samples)
    {
        bool first = false;
        lock (_lock)
        {
            if (_capture != sender || _link is not { } link) return;   // stopped in this moment
            link.Out.Sound(FrameWriter.Encode(MessageType.Sound, SoundHeader.Encode(_stream, _sequence, _index, samples)));
            _sequence++;
            _index += FrameMaker.Pairs;
            if (_numbers.FirstFrameMs is null)
            {
                _numbers = _numbers with { FirstFrameMs = SinceAgreed() };
                first = true;
            }
            _numbers = _numbers with { Frames = _numbers.Frames + 1 };
        }
        if (first) Notify();
    }

    private void OnCaptureEnded(SoundCapture sender, CaptureException reason)
    {
        lock (_lock)
        {
            if (_capture != sender) return;
            _problem = reason.Message;
            LoseSourceLocked(missing: true);
        }
        log("The source was lost: " + reason.Message);
        Notify();
    }

    private void LoseSourceLocked(bool missing)
    {
        StopCaptureLocked();
        _source = null;
        _sourceMissing = missing;
        if (_state == State.Agreed) _link?.Out.Message(Hold());
    }

    // ---- Beginning and end of a session ----

    private void BeginLocked(State state, string session)
    {
        (_state, _session) = (state, session);
        (_source, _sourceMissing, _report, _reported) = (null, false, null, false);
        (_ended, _endedIn, _problem, _stream) = (null, null, null, 0);
        _numbers = new SharingNumbers();
        _droppedBefore = _link?.Out.Dropped ?? 0;
    }

    private void FinishLocked(string reason, bool tellPhone)
    {
        // The word can come from the network. Unknown ones count as an ordinary Stop.
        if (reason is not ("timeout" or "declined" or "replaced" or "unknown" or "busy" or "failed")) reason = "stopped";
        StopCaptureLocked();
        _numbers = NumbersLocked();
        if (tellPhone) _link?.Out.Message(Reason(MessageType.End, _session!, reason));
        _endedIn = _state switch
        {
            State.Invited => SharingPhase.Invited, State.Asked => SharingPhase.Asked, State.Away => SharingPhase.Reconnecting, _ => SharingPhase.Sharing,
        };
        (_state, _session, _source, _sourceMissing) = (State.Idle, null, null, false);
        (_report, _reported, _deadline) = (null, false, null);
        _ended = reason is "stopped" or "replaced" ? null : reason;
        log($"Speaker mode ended: {reason}.");
    }

    private long After(TimeSpan span)
    {
        _timer ??= new Timer(_ => CheckTime(), null, 250, 250);
        return _time.GetTimestamp() + (long)(span.TotalSeconds * _time.TimestampFrequency);
    }

    /// <summary>Ends a question that nobody answered and a session whose phone did not return.</summary>
    internal void CheckTime()
    {
        lock (_lock)
        {
            if (_deadline is null)
            {
                _timer?.Dispose();
                _timer = null;
                return;
            }
            if (!ExpireLocked()) return;
        }
        Notify();
    }

    /// <summary>
    /// Ends the session if its time is over, and tells whether it did. <see cref="CheckTime"/> does this a
    /// moment later on its own. Every decision that depends on the time asks here first and does not wait for it.
    /// </summary>
    private bool ExpireLocked()
    {
        if (_deadline is null || _time.GetTimestamp() < _deadline) return false;
        FinishLocked("timeout", tellPhone: true);
        return true;
    }

    /// <summary>The program ends. Nothing can start afterwards.</summary>
    public void Dispose()
    {
        lock (_lock)
        {
            if (_state != State.Idle) FinishLocked("stopped", tellPhone: true);
            _closed = true;
            _timer?.Dispose();
            _timer = null;
        }
    }

    private void Notify() => Changed?.Invoke();
    private double SinceAgreed() => _time.GetElapsedTime(_agreedAt).TotalMilliseconds;
    private static string NewSession() => RandomNumberGenerator.GetHexString(32, lowercase: true);

    /// <summary>The name comes from the network and is sent back and compared, so its form is checked.</summary>
    private static string Name(string? session) =>
        session is { Length: 32 } && session.All(char.IsAsciiHexDigitLower) ? session
            : throw new ProtocolException("The session has no valid name.");

    private byte[] Ask() => MessageJson.Encode(MessageType.Ask, new SessionMessage(_session!), MessageJson.Default.SessionMessage);
    private byte[] Hold() => Reason(MessageType.Hold, _session!, _sourceMissing ? "source_missing" : "approval");
    private static byte[] Reason(MessageType type, string session, string reason) =>
        MessageJson.Encode(type, new ReasonMessage(session, reason), MessageJson.Default.ReasonMessage);
}
