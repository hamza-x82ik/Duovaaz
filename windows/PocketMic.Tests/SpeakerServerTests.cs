using System.Buffers.Binary;
using System.Text.Json;
using PocketMic.Core.Audio;
using PocketMic.Core.Protocol;
using PocketMic.Core.Security;
using PocketMic.Core.Server;
using PocketMic.Core.Speaker;
using Xunit;

namespace PocketMic.Tests;

/// <summary>Speaker mode over real TCP and TLS. Only the phone and the sound are synthetic.</summary>
public sealed class SpeakerServerTests : IAsyncLifetime
{
    private const string Session = "0123456789abcdef0123456789abcdef";
    private readonly TempFolder _folder = new();
    private readonly CancellationTokenSource _stop = new();
    private readonly PairingManager _pairing = new(TimeProvider.System);
    private readonly FakeOutput _output = new();
    private readonly FakeAudio _audio = new();
    private DeviceStore _devices = null!;
    private ReceiverIdentity _identity = null!;
    private SpeakerSharing _sharing = null!;
    private ReceiverServer _server = null!;
    private TcpTransport _tcp = null!;
    private Task _running = Task.CompletedTask;
    private string _credential = "";

    public async ValueTask InitializeAsync()
    {
        _identity = ReceiverIdentity.LoadOrCreate(_folder.Path);
        _devices = new DeviceStore(_folder.Path);
        _credential = _devices.Pair("p", "Phone")!;
        _sharing = new SpeakerSharing(_audio, _ => { });
        _server = new ReceiverServer(_identity, _devices, _pairing, new SoundControl(new PlaybackPipeline(), _output), _ => { }, _sharing)
        {
            OutputProblem = () => "No virtual cable.",         // Speaker mode must not care
        };
        _tcp = new TcpTransport(_server, _identity.Fingerprint, 0, _ => { });
        _running = _tcp.RunAsync(_stop.Token);
        await Until(() => _tcp.Problem is null);
    }

    public async ValueTask DisposeAsync()
    {
        _sharing.Dispose();
        await _stop.CancelAsync();
        await _running.WaitAsync(TimeSpan.FromSeconds(5));
        _folder.Dispose();
    }

    private static async Task Until(Func<bool> condition)
    {
        for (int i = 0; i < 500 && !condition(); i++) await Task.Delay(10);
        Assert.True(condition(), "timed out");
    }

    private async Task<Phone> Hello(string kind = "credential", string? value = null, string? mode = "speaker", int version = 2, int? port = null, string? resume = null, int receiveBuffer = 0, bool blocking = false)
    {
        var phone = await Phone.OpenAsync(port ?? _tcp.Port, _identity.Fingerprint, receiveBuffer, blocking);
        phone.SpeakerMode = true;
        var hello = new HelloMessage(version, "p", "Test phone", new AuthInfo(kind, value ?? _credential), "pcm16", 48000, 1, 10, false)
            { Mode = mode, Resume = resume };
        await phone.Send(MessageType.Hello, hello, MessageJson.Default.HelloMessage);
        return phone;
    }

    private async Task<Phone> Connect(string? resume = null, int receiveBuffer = 0, bool blocking = false)
    {
        var phone = await Hello(resume: resume, receiveBuffer: receiveBuffer, blocking: blocking);
        var ready = await phone.Expect(MessageType.Ready, MessageJson.Default.SpeakerReadyMessage);
        Assert.Equal((2, "speaker"), (ready.Version, ready.Mode));
        await Until(() => _sharing.Status.PhoneReachable);
        return phone;
    }

    /// <summary>The threads that all tasks share are often busy for a moment. The sound must not notice it.</summary>
    [Fact]
    public async Task Busy_shared_threads_do_not_delay_the_sound()
    {
        await using var phone = await Connect(blocking: true);
        await Share(phone);
        ThreadPool.GetMinThreads(out int workers, out _);
        using var release = new ManualResetEventSlim();
        var clock = System.Diagnostics.Stopwatch.StartNew();
        var heard = new List<(uint Sequence, long Ms)>();
        var listening = new Thread(() =>
        {
            try
            {
                for (int i = 0; i < 50; i++)
                    heard.Add((SoundHeader.Parse(phone.Next().GetAwaiter().GetResult().Payload.Span, 960, out var _).Sequence, clock.ElapsedMilliseconds));
            }
            catch (Exception e) when (e is IOException or ObjectDisposedException) { }   // too few frames fail below
        }) { IsBackground = true };
        listening.Start();
        try
        {
            for (int i = 0; i < workers * 4; i++) ThreadPool.UnsafeQueueUserWorkItem(_ => release.Wait(5000), null);
            // On purpose without await: nothing shared may be needed while these threads are busy.
            Assert.True(listening.Join(3000), "the sound stopped while the shared threads were busy");
        }
        finally { release.Set(); }
        string arrived = string.Join(" ", heard.Select(h => $"{h.Sequence}@{h.Ms}"));
        Assert.True(heard.Select(h => (int)h.Sequence).SequenceEqual(Enumerable.Range(0, 50)), arrived);
        Assert.Equal(0, _sharing.Status.Numbers.Dropped);
    }

    /// <summary>A phone that vanishes in the middle of a write must not hold the laptop.</summary>
    [Fact]
    public async Task A_phone_that_stops_reading_can_be_disconnected()
    {
        await using var phone = await Connect(receiveBuffer: 4096);
        await Share(phone);
        await Until(() => _sharing.Status.Numbers.Dropped > 5);   // all buffers are full, so the write waits
        var clock = System.Diagnostics.Stopwatch.StartNew();
        _server.ForgetDevice();
        await Until(() => !_sharing.Status.PhoneReachable);
        Assert.InRange(clock.ElapsedMilliseconds, 0, 3000);
        Assert.Equal(0, _audio.Open);
    }

    private static async Task<string> ErrorOf(Phone phone)
    {
        string code = (await phone.Expect(MessageType.Error, MessageJson.Default.ErrorMessage)).Code;
        await phone.DisposeAsync();
        return code;
    }

    private static Task Report(Phone phone, string state = "opening") => phone.Send(MessageType.Report,
        new ReportMessage(Session, state, false, "speaker", 65, 0, 0, 0, 0, 0, 0, 0), MessageJson.Default.ReportMessage);

    private async Task<StartMessage> Share(Phone phone)
    {
        await phone.Send(MessageType.Ask, new SessionMessage(Session), MessageJson.Default.SessionMessage);
        await Report(phone);
        await Until(() => _sharing.Status is { Phase: SharingPhase.Asked, Phone: not null });
        Assert.Empty(_audio.Opened);
        Assert.True(_sharing.Approve(Session, FakeAudio.Speakers));
        return await phone.Expect(MessageType.Start, MessageJson.Default.StartMessage);
    }

    [Fact]
    public async Task The_sound_arrives_complete_and_clean()
    {
        await using var phone = await Connect();
        var start = await Share(phone);
        Assert.Equal(new StartMessage(Session, 1, "pcm16", 48000, 2, 10), start);
        var left = new List<float>();
        for (uint i = 0; i < 100; i++)
        {
            var frame = await phone.Next();
            Assert.Equal(MessageType.Sound, frame.Type);
            var header = SoundHeader.Parse(frame.Payload.Span, 960, out var pcm);
            Assert.Equal(new SoundHeader(1, i, i * 480ul), header);
            for (int s = 0; s < 480; s++) left.Add(BinaryPrimitives.ReadInt16LittleEndian(pcm[(s * 4)..]) / 32768f);
        }
        var tone = left.Skip(4800).ToArray();
        Assert.True(ToneAnalyzer.Purity(tone, 1020, 48000) > 0.99);
        Assert.InRange(AudioLevel.ToDb((float)ToneAnalyzer.Level(tone, 1020, 48000)), -21.6, -21.2);   // -20 dB at 85 %

        await Report(phone, "playing");
        await Until(() => _sharing.Status.Phase == SharingPhase.Sharing);
        var numbers = _sharing.Status.Numbers;
        Assert.True(numbers is { Frames: >= 100, FirstFrameMs: > 0, FirstPlayingMs: > 0, CaptureOpenMs: >= 0 });
        Assert.False(_output.Active);                          // the microphone's output stays closed
    }

    [Fact]
    public async Task Only_the_paired_phone_gets_in_and_a_pairing_code_does_not_open_this_mode()
    {
        Assert.Equal("auth_failed", await ErrorOf(await Hello(value: "wrong")));
        Assert.Equal("auth_failed", await ErrorOf(await Hello("token", _pairing.Open().Token)));
        Assert.True(_pairing.IsOpen);
        Assert.Equal("bad_version", await ErrorOf(await Hello(mode: null)));
        Assert.Equal("bad_version", await ErrorOf(await Hello(mode: "duplex")));
        Assert.Equal("bad_version", await ErrorOf(await Hello(version: 3)));
        Assert.Equal(SharingPhase.Idle, _sharing.Status.Phase);
        Assert.Empty(_audio.Opened);
    }

    [Fact]
    public async Task Bluetooth_is_refused()
    {
        var bluetooth = new BluetoothTransport(_server, _ => { });
        using var listener = new Windows.Networking.Sockets.StreamSocketListener();
        listener.ConnectionReceived += (sender, e) => _ = bluetooth.HandleAsync(e.Socket, _stop.Token);
        await listener.BindEndpointAsync(new Windows.Networking.HostName("127.0.0.1"), "");
        Assert.Equal("bad_version", await ErrorOf(await Hello(port: int.Parse(listener.Information.LocalPort))));
    }

    [Fact]
    public async Task Each_mode_accepts_only_its_own_messages()
    {
        await using (var phone = await Connect())
        {
            await phone.SendAudio(0, 480, 1);
            Assert.Equal("protocol", await ErrorOf(phone));
        }
        _server.OutputProblem = () => null;
        await using var microphone = await Hello(mode: null, version: 1);
        await microphone.Expect(MessageType.Ready, MessageJson.Default.ReadyMessage);
        await microphone.Send(MessageType.Ask, new SessionMessage(Session), MessageJson.Default.SessionMessage);
        Assert.Equal("protocol", await ErrorOf(microphone));
        Assert.Equal(SharingPhase.Idle, _sharing.Status.Phase);
    }

    [Fact]
    public async Task The_microphone_ends_the_sharing_and_never_runs_beside_it()
    {
        await using var phone = await Connect();
        await Share(phone);
        await Until(() => _audio.Open == 1);
        _server.OutputProblem = () => null;
        await using var microphone = await Hello(mode: null, version: 1);
        await microphone.Expect(MessageType.Ready, MessageJson.Default.ReadyMessage);
        Assert.Equal(SharingPhase.Idle, _sharing.Status.Phase);
        await Until(() => _audio.Open == 0);
        Assert.Equal(ReceiverState.Live, _server.State);

        // And back again: the older microphone connection is closed.
        await using var again = await Connect();
        Assert.Equal(ReceiverState.Waiting, _server.State);
        Assert.False(_output.Active);
    }

    [Fact]
    public async Task Forget_ends_the_sharing_at_once()
    {
        await using var phone = await Connect();
        await Share(phone);
        await Until(() => _audio.Open == 1);
        _server.ForgetDevice();
        Assert.Equal(SharingPhase.Idle, _sharing.Status.Phase);
        await Until(() => _audio.Open == 0);
        Assert.Equal("auth_failed", await ErrorOf(await Hello()));
    }

    [Fact]
    public async Task A_broken_connection_stops_the_capture_and_continues_after_the_return()
    {
        await using (var phone = await Connect())
        {
            await Share(phone);
            await Until(() => _audio.Open == 1);
        }
        await Until(() => _sharing.Status.Phase == SharingPhase.Reconnecting && _audio.Open == 0);
        await using var again = await Connect(Session);
        await Report(again);
        Assert.Equal(2u, (await again.Expect(MessageType.Start, MessageJson.Default.StartMessage)).Stream);
        Assert.Equal(MessageType.Sound, (await again.Next()).Type);
    }

    [Fact]
    public async Task Another_phone_can_pair_while_the_first_one_only_waits_but_not_while_sound_flows()
    {
        await using var phone = await Connect();
        await Share(phone);
        var hello = new HelloMessage(1, "q", "Second phone", new AuthInfo("token", _pairing.Open().Token), "pcm16", 48000, 1, 10, true);
        await using (var refused = await Phone.OpenAsync(_tcp.Port, _identity.Fingerprint))
        {
            await refused.Send(MessageType.Hello, hello, MessageJson.Default.HelloMessage);
            Assert.Equal("busy", await ErrorOf(refused));
        }
        _sharing.Stop();
        await using var second = await Phone.OpenAsync(_tcp.Port, _identity.Fingerprint);
        await second.Send(MessageType.Hello, hello, MessageJson.Default.HelloMessage);
        Assert.NotNull((await second.Expect(MessageType.Ready, MessageJson.Default.ReadyMessage)).Credential);
    }

    [Fact]
    public async Task Fixtures_match_protocol_version_2()
    {
        var fixtures = JsonDocument.Parse(await File.ReadAllTextAsync(Path.Combine(AppContext.BaseDirectory, "speaker.json"), TestContext.Current.CancellationToken)).RootElement;
        int count = 0;
        foreach (var fixture in fixtures.GetProperty("frames").EnumerateArray())
        {
            byte[] bytes = Convert.FromHexString(fixture.GetProperty("hex").GetString()!);
            var frame = (await new FrameReader(new MemoryStream(bytes)) { SpeakerMode = true }.ReadAsync(TestContext.Current.CancellationToken))!.Value;
            Assert.Equal(fixture.GetProperty("type").GetInt32(), (int)frame.Type);
            if ((int)frame.Type > 7)
                await Assert.ThrowsAsync<ProtocolException>(async () => await new FrameReader(new MemoryStream(bytes)).ReadAsync());
            byte[] encoded = frame.Type switch
            {
                MessageType.Ready => Again(frame, MessageJson.Default.SpeakerReadyMessage),
                MessageType.Ask or MessageType.Accept => Again(frame, MessageJson.Default.SessionMessage),
                MessageType.Start => Again(frame, MessageJson.Default.StartMessage),
                MessageType.Report => Again(frame, MessageJson.Default.ReportMessage),
                MessageType.Mark => Again(frame, MessageJson.Default.MarkMessage),
                MessageType.Hold or MessageType.End => Again(frame, MessageJson.Default.ReasonMessage),
                MessageType.Sound => SoundAgain(frame, fixture),
                _ => bytes,
            };
            Assert.Equal(bytes, encoded);
            count++;
        }
        Assert.Equal(12, count);

        static byte[] Again<T>(Frame frame, System.Text.Json.Serialization.Metadata.JsonTypeInfo<T> info) where T : class =>
            MessageJson.Encode(frame.Type, MessageJson.Decode(frame, info), info);

        static byte[] SoundAgain(Frame frame, JsonElement fixture)
        {
            var header = SoundHeader.Parse(frame.Payload.Span, 960, out var pcm);
            Assert.Equal(fixture.GetProperty("stream").GetUInt32(), header.Stream);
            Assert.Equal(fixture.GetProperty("sequence").GetUInt32(), header.Sequence);
            Assert.Equal(fixture.GetProperty("sampleIndex").GetUInt64(), header.SampleIndex);
            var samples = new short[960];
            for (int i = 0; i < samples.Length; i++) samples[i] = BinaryPrimitives.ReadInt16LittleEndian(pcm[(i * 2)..]);
            return FrameWriter.Encode(MessageType.Sound, SoundHeader.Encode(header.Stream, header.Sequence, header.SampleIndex, samples));
        }
    }
}
