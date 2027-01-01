using System.Diagnostics;
using System.Net.Security;
using System.Security.Authentication;
using PocketMic.Core.Audio;
using PocketMic.Core.Protocol;
using PocketMic.Core.Security;
using PocketMic.Core.Speaker;

namespace PocketMic.Core.Server;

public enum TransportKind { WiFi, Bluetooth }

public enum ReceiverState { Waiting, Live, Muted }

/// <summary>A snapshot of the current or most recent connection, for the UI and diagnostics.</summary>
public sealed record SessionInfo(
    string DeviceName, TransportKind Transport, int SampleRate, DateTimeOffset ConnectedAt,
    long Frames, long MissingFrames, double RoundTripMs, JitterStats Buffer, DeliveryPauses Pauses);

/// <summary>
/// Speaks the Duovaaz protocol with one phone at a time. It does not know
/// whether the bytes travel over Wi-Fi or Bluetooth: each transport accepts a
/// connection and passes the stream to <see cref="HandleAsync"/>.
/// </summary>
public sealed class ReceiverServer(
    ReceiverIdentity identity, DeviceStore devices, PairingManager pairing, SoundControl sound,
    Action<string> log, SpeakerSharing? sharing = null)
{
    public static readonly TimeSpan HandshakeTimeout = TimeSpan.FromSeconds(8);
    public static readonly TimeSpan LinkTimeout = TimeSpan.FromSeconds(6);

    // Strangers on the network may open connections, but only a few at once.
    private readonly SemaphoreSlim _handshakes = new(4);
    private readonly Lock _lock = new();
    private Connection? _active;
    private volatile SessionInfo? _lastSession;

    /// <summary>Raised on a background thread whenever <see cref="State"/> may have changed.</summary>
    public event Action? StateChanged;

    /// <summary>Raised after a phone paired successfully.</summary>
    public event Action? Paired;

    /// <summary>Returns a message if sound cannot be played right now, otherwise null.</summary>
    public Func<string?> OutputProblem { get; set; } = () => null;

    public ReceiverState State
    {
        get
        {
            lock (_lock)
                return _active is not Session session ? ReceiverState.Waiting
                    : session.Muted ? ReceiverState.Muted : ReceiverState.Live;
        }
    }

    /// <summary>Lets a test hold a connection at a named place. Does nothing in the real programs.</summary>
    internal Action<string> TestPoint { get; set; } = _ => { };

    /// <summary>Tells a measurement the number of each frame that arrives. Null in the real programs.</summary>
    internal Action<uint>? FrameArrived { get; set; }

    public string? LastDisconnectReason { get; private set; }

    /// <summary>The phone's microphone, or null. Speaker mode reports to <see cref="SpeakerSharing"/>.</summary>
    public SessionInfo? CurrentSession { get { lock (_lock) return (_active as Session)?.Snapshot(); } }

    /// <summary>The round trip to a phone in Speaker mode, or null.</summary>
    public double? SpeakerRoundTripMs { get { lock (_lock) return (_active as SpeakerConnection)?.RoundTripMs; } }
    public SessionInfo? LastSession => CurrentSession ?? _lastSession;

    /// <summary>Ends the current connection. The phone is told not to come back by itself.</summary>
    public void Disconnect(string reason)
    {
        Connection? connection;
        lock (_lock) connection = _active;
        connection?.RequestStop(reason);
    }

    /// <summary>
    /// Revokes the paired phone. It is silent and locked out as soon as this method has
    /// started, whatever the disk does. Returns false if the change could not be stored,
    /// so that a restart might accept the phone again. Can take a second.
    /// </summary>
    public bool ForgetDevice()
    {
        pairing.Close();
        devices.Revoke();                      // also refuses a phone that is connecting right now
        sharing?.Interrupt("stopped");         // no more sound for a phone that is not paired
        Connection? connection;
        lock (_lock)
        {
            connection = _active;
            if (connection is not null) ReleaseLocked(connection, "forgotten");
        }
        connection?.RequestStop("forgotten");
        StateChanged?.Invoke();
        bool permanent = devices.EraseRevoked();
        log(permanent ? "The phone was forgotten." : "The phone was disconnected, but the pairing file could not be deleted.");
        return permanent;
    }

    /// <summary>The connection does not own the sound device anymore.</summary>
    private void ReleaseLocked(Connection connection, string reason)
    {
        _active = null;
        if (connection is not Session session) return;
        sound.EndSession(session.Buffer);
        _lastSession = session.Snapshot();
        LastDisconnectReason = reason;
    }

    /// <summary>A phone that passed every check, and the READY message for it.</summary>
    private sealed record Admission(Connection Connection, byte[] Ready, string? Credential);

    /// <summary>Runs one connection from TLS handshake to disconnect. Never throws.</summary>
    public async Task HandleAsync(Stream transport, TransportKind kind, CancellationToken ct)
    {
        if (!_handshakes.Wait(0, CancellationToken.None))
        {
            await transport.DisposeAsync().ConfigureAwait(false);
            return;
        }
        bool handshaking = true;
        Connection? session = null;
        await using var tls = new SslStream(transport);
        string reason = "connection closed";
        try
        {
            TestPoint("accepted");
            using var timeout = CancellationTokenSource.CreateLinkedTokenSource(ct);
            timeout.CancelAfter(HandshakeTimeout);
            await tls.AuthenticateAsServerAsync(new SslServerAuthenticationOptions
            {
                ServerCertificate = identity.Certificate,
                EnabledSslProtocols = SslProtocols.Tls12 | SslProtocols.Tls13,
                ClientCertificateRequired = false,
            }, timeout.Token).ConfigureAwait(false);
            TestPoint("encrypted");

            var reader = new FrameReader(tls);
            if (await GreetAsync(tls, reader, kind, timeout.Token).ConfigureAwait(false) is not { } admission) return;
            session = admission.Connection;
            // A newer connection may have replaced this one already. Then it must not get READY.
            using var ready = CancellationTokenSource.CreateLinkedTokenSource(timeout.Token, session.Closing);
            await session.SendAsync(admission.Ready, ready.Token).ConfigureAwait(false);
            TestPoint("ready");
            _handshakes.Release();
            handshaking = false;
            if (admission.Credential is not null)
            {
                log("A phone was paired.");
                Paired?.Invoke();
            }

            StateChanged?.Invoke();
            log(session is Session mic ? $"Connected over {kind}: {mic.Format.SampleRate} Hz." : "Connected for Speaker mode.");
            TestPoint("listening");
            reason = await session.RunAsync(reader, ct).ConfigureAwait(false);
        }
        catch (OperationCanceledException)
        {
            reason = session is null ? "handshake timed out" : ct.IsCancellationRequested ? "receiver stopped" : session.CloseReason;
        }
        catch (ProtocolException e)
        {
            reason = "protocol error: " + e.Message;
            await TrySendErrorAsync(tls, "protocol", e.Message, true).ConfigureAwait(false);
        }
        catch (Exception e) when (e is IOException or AuthenticationException or ObjectDisposedException
                                      or InvalidOperationException or System.Net.Sockets.SocketException)
        {
            reason = session is null ? "handshake failed" : session.CloseReason;
        }
        finally
        {
            if (handshaking) _handshakes.Release();
            if (session is not null)
            {
                TestPoint("closing");
                lock (_lock)
                {
                    // An old connection must not touch what belongs to its successor.
                    if (_active == session) ReleaseLocked(session, reason);
                }
                session.Dispose();
                log($"Disconnected: {reason}.");
                StateChanged?.Invoke();
            }
        }
    }

    /// <summary>
    /// Checks HELLO and makes the phone the active one. Otherwise sends ERROR
    /// and returns null. The credential is only set for a newly paired phone.
    /// </summary>
    private async Task<Admission?> GreetAsync(SslStream tls, FrameReader reader, TransportKind kind, CancellationToken ct)
    {
        // A phone that only wants to look at the certificate disconnects here.
        if (await reader.ReadAsync(ct).ConfigureAwait(false) is not { } first) return null;
        if (first.Type != MessageType.Hello) throw new ProtocolException("Expected HELLO.");
        var hello = MessageJson.Decode(first, MessageJson.Default.HelloMessage);
        if (hello.Auth?.Value is null || hello.Auth.Kind is null || hello.DeviceId is not { Length: > 0 and <= 64 })
            throw new ProtocolException("HELLO is incomplete.");

        Task<Admission?> Forgotten() =>
            Reject("auth_failed", "The laptop has forgotten this phone. Pair it again.");

        Task<Admission?> Reject(string code, string message, bool retry = false) =>
            RejectAsync(tls, code, message, retry);

        if (hello is { Version: 2, Mode: "speaker" } && sharing is not null)
            return await GreetSpeakerAsync().ConfigureAwait(false);
        if (hello.Version != 1)
            return await Reject("bad_version", "Please install the same version of Duovaaz on both devices.").ConfigureAwait(false);
        if (AudioFormat.FromHello(hello) is not { } format)
            return await Reject("bad_format", "The laptop does not support this audio format.").ConfigureAwait(false);

        bool isKnownDevice = false;
        long generation = devices.Generation;
        if (hello.Auth.Kind == "credential")
        {
            isKnownDevice = devices.IsValid(hello.DeviceId, hello.Auth.Value, out generation);
            if (!isKnownDevice)
                return await Reject("auth_failed", "The laptop does not know this phone. Pair it again.").ConfigureAwait(false);
        }

        TestPoint("validated");

        // Checked before a pairing code is used up.
        lock (_lock)
        {
            if (IsBusyLocked(isKnownDevice)) goto busy;
        }
        // A new phone may pair without a sound output, because Speaker mode does not need one.
        if (isKnownDevice && OutputProblem() is { } problem)
            return await Reject("internal", problem, retry: true).ConfigureAwait(false);

        string? credential = null;
        string name = CleanName(hello.DeviceName);
        if (!isKnownDevice)
        {
            switch (pairing.Redeem(hello.Auth.Kind, hello.Auth.Value))
            {
                case PairingResult.Rejected:
                    return await Reject("auth_failed", "The pairing code is wrong or has expired.").ConfigureAwait(false);
                case PairingResult.RateLimited:
                    return await Reject("rate_limited", "Too many wrong codes. Open pairing on the laptop again.").ConfigureAwait(false);
            }
            try { credential = devices.Pair(hello.DeviceId, name, generation); }
            catch (Exception e) when (e is IOException or UnauthorizedAccessException)
            {
                return await Reject("internal", "The laptop could not save the pairing. Check its disk, then use a new code.").ConfigureAwait(false);
            }
            // The pairing started a new generation. From now on this phone relies on that one.
            if (credential is null || !devices.IsValid(hello.DeviceId, credential, out generation))
                return await Forgotten().ConfigureAwait(false);
        }

        // Both directions never run at once.
        sharing?.Interrupt("replaced");
        var session = new Session(tls, hello.DeviceId, name, kind, format, hello.Muted, StateChangedFromSession, FrameArrived);
        Connection? replaced = null;
        bool admitted;
        lock (_lock)
        {
            // Owning the connection and owning the sound change together. Otherwise a slow
            // older greeting could put its own, dead stream in front of the newer one.
            if (admitted = devices.Generation == generation)
            {
                replaced = _active;
                _active = session;
                sound.BeginSession(session.Buffer);
            }
        }
        if (!admitted)
        {
            session.Dispose();
            return await Forgotten().ConfigureAwait(false);
        }
        TestPoint("admitted");
        replaced?.Abort("replaced by a newer connection from the same phone");

        return new Admission(session, MessageJson.Encode(MessageType.Ready,
            new ReadyMessage(1, Environment.MachineName, "pcm16", format.SampleRate, 1, AudioFormat.FrameMs, credential),
            MessageJson.Default.ReadyMessage), credential);

    busy:
        return await Reject("busy", "Another phone is already connected.").ConfigureAwait(false);

        // A phone that only waits in Speaker mode is not busy. Somebody who pairs again may replace it.
        bool IsBusyLocked(bool known) => _active is not null && !(known && _active.DeviceId == hello.DeviceId)
            && !(_active is SpeakerConnection && sharing is { Status.IsActive: false });

        async Task<Admission?> GreetSpeakerAsync()
        {
            if (kind != TransportKind.WiFi)
                return await Reject("bad_version", "Speaker mode needs Wi-Fi or a hotspot.").ConfigureAwait(false);
            // Pairing always uses version 1, so a pairing code never opens this mode.
            if (hello.Auth.Kind != "credential" || !devices.IsValid(hello.DeviceId, hello.Auth.Value, out long current))
                return await Reject("auth_failed", "The laptop does not know this phone. Pair it again.").ConfigureAwait(false);
            TestPoint("validated");
            var speaker = new SpeakerConnection(tls, hello.DeviceId, CleanName(hello.DeviceName), hello.Resume, sharing!);
            Connection? earlier = null;
            bool allowed;
            lock (_lock)
            {
                if (allowed = devices.Generation == current)
                {
                    earlier = _active;
                    if (earlier is not null) ReleaseLocked(earlier, "the phone changed to Speaker mode");
                    _active = speaker;
                }
            }
            if (!allowed)
            {
                speaker.Dispose();
                return await Forgotten().ConfigureAwait(false);
            }
            earlier?.Abort("replaced by a newer connection from the same phone");
            reader.SpeakerMode = true;
            return new Admission(speaker, MessageJson.Encode(MessageType.Ready,
                new SpeakerReadyMessage(2, "speaker", Environment.MachineName), MessageJson.Default.SpeakerReadyMessage), null);
        }
    }

    private void StateChangedFromSession() => StateChanged?.Invoke();

    private async Task<Admission?> RejectAsync(SslStream tls, string code, string message, bool retry)
    {
        log($"Rejected a connection: {code}.");
        await TrySendErrorAsync(tls, code, message, retry).ConfigureAwait(false);
        return null;
    }

    private static async Task TrySendErrorAsync(SslStream tls, string code, string message, bool retry)
    {
        try
        {
            using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(2));
            await tls.WriteAsync(MessageJson.Encode(MessageType.Error,
                new ErrorMessage(code, message, retry), MessageJson.Default.ErrorMessage), timeout.Token).ConfigureAwait(false);
            await tls.ShutdownAsync().WaitAsync(timeout.Token).ConfigureAwait(false);
            // Give the phone a moment to read the message before the socket closes.
            var rest = new byte[256];
            while (await tls.ReadAsync(rest, timeout.Token).ConfigureAwait(false) > 0) { }
        }
        catch (Exception e) when (e is IOException or OperationCanceledException or InvalidOperationException) { }
    }

    /// <summary>The name comes from the network, so it is shortened and stripped of control characters.</summary>
    private static string CleanName(string? name)
    {
        string clean = new((name ?? "").Where(c => !char.IsControl(c)).Take(40).ToArray());
        return clean.Trim() is { Length: > 0 } ok ? ok : "Phone";
    }

    /// <summary>A phone that sends its microphone.</summary>
    private sealed class Session(
        SslStream tls, string deviceId, string deviceName, TransportKind kind, AudioFormat format, bool muted,
        Action changed, Action<uint>? arrived) : Connection(tls, deviceId, deviceName, kind)
    {
        private readonly DeliveryWatch _delivery = new();
        private long _frames, _missing;
        private uint _expected;

        public AudioFormat Format => format;
        public bool Muted { get; private set; } = muted;
        public JitterBuffer Buffer { get; } = CreateBuffer(kind, format, muted);

        private static JitterBuffer CreateBuffer(TransportKind kind, AudioFormat format, bool muted)
        {
            var buffer = new JitterBuffer(format.SampleRate,
                kind == TransportKind.Bluetooth ? JitterOptions.Bluetooth : JitterOptions.LearningWiFi);
            buffer.SetMuted(muted);
            return buffer;
        }

        public SessionInfo Snapshot() => new(
            DeviceName, Transport, format.SampleRate, ConnectedAt,
            Interlocked.Read(ref _frames), Interlocked.Read(ref _missing), RoundTripMs, Buffer.Stats, _delivery.Pauses);

        protected override void Receive(Frame frame)
        {
            switch (frame.Type)
            {
                case MessageType.Audio:
                    var header = AudioHeader.Parse(frame.Payload.Span, format.SamplesPerFrame, out var pcm);
                    // Unsigned subtraction also gives the right answer when the counter wraps.
                    uint gap = header.Sequence - _expected;
                    if (gap < 0x8000_0000) Interlocked.Add(ref _missing, gap);
                    _expected = header.Sequence + 1;
                    arrived?.Invoke(header.Sequence);
                    Interlocked.Increment(ref _frames);
                    _delivery.Arrived(Stopwatch.GetTimestamp() * 1000.0 / Stopwatch.Frequency);
                    if (!Muted) Buffer.Write(pcm);
                    break;
                case MessageType.Mute:
                    Muted = MessageJson.Decode(frame, MessageJson.Default.MuteMessage).Muted;
                    Buffer.SetMuted(Muted);
                    _delivery.Restart();
                    changed();
                    break;
                default:
                    throw new ProtocolException($"Unexpected {frame.Type} message.");
            }
        }

        public override void Abort(string reason)
        {
            Buffer.Clear();
            base.Abort(reason);
        }
    }
}
