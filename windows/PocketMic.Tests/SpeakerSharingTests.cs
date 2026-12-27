using PocketMic.Core.Protocol;
using PocketMic.Core.Speaker;
using Xunit;

namespace PocketMic.Tests;

/// <summary>Who may start the capture, and when it has to end. The phone is only a list of messages here.</summary>
public sealed class SpeakerSharingTests : IDisposable
{
    private sealed class Clock : TimeProvider
    {
        private long _now = 1;
        public override long TimestampFrequency => 1000;
        public override long GetTimestamp() => Interlocked.Read(ref _now);
        public void Advance(int seconds) => AdvanceMs(seconds * 1000L);
        public void AdvanceMs(long ms) => Interlocked.Add(ref _now, ms);
    }

    private sealed class Link : ISpeakerLink
    {
        public Outbox Out { get; } = new();

        /// <summary>Everything that would have been sent until now.</summary>
        public Task<List<Frame>> Sent() => Task.Run(() =>
        {
            var frames = new List<Frame>();
            using var soon = new CancellationTokenSource(50);
            try
            {
                while (true)
                {
                    byte[] data = Out.Take(soon.Token);
                    frames.Add(new Frame((MessageType)data[4], data.AsMemory(5)));
                }
            }
            catch (OperationCanceledException) { }
            return frames;
        });
    }

    private const string PhoneSession = "0123456789abcdef0123456789abcdef", Other = "ffffffffffffffffffffffffffffffff";
    private readonly FakeAudio _audio = new();
    private readonly Clock _clock = new();
    private readonly SpeakerSharing _sharing;
    private readonly Link _link = new();

    public SpeakerSharingTests() => _sharing = new SpeakerSharing(_audio, _ => { }, _clock);
    public void Dispose() => _sharing.Dispose();

    private static async Task Until(Func<bool> condition)
    {
        for (int i = 0; i < 300 && !condition(); i++) await Task.Delay(10);
        Assert.True(condition(), "timed out");
    }

    private void Phone<T>(MessageType type, T message, System.Text.Json.Serialization.Metadata.JsonTypeInfo<T> info, Link? link = null) =>
        _sharing.Receive(link ?? _link, new Frame(type, MessageJson.Encode(type, message, info).AsMemory(5)));

    private void Ask(string session = PhoneSession) => Phone(MessageType.Ask, new SessionMessage(session), MessageJson.Default.SessionMessage);
    private void Accept(string session) => Phone(MessageType.Accept, new SessionMessage(session), MessageJson.Default.SessionMessage);
    private void EndFromPhone(string session) => Phone(MessageType.End, new ReasonMessage(session, "stopped"), MessageJson.Default.ReasonMessage);
    private void Report(string state, string? session = null, Link? link = null) => Phone(MessageType.Report,
        new ReportMessage(session ?? _sharing.Status.Session!, state, state == "muted", "speaker", 65, 0, 0, 0, 0, 0, 0, 0), MessageJson.Default.ReportMessage, link);

    private SharingPhase Phase => _sharing.Status.Phase;

    private async Task Share()
    {
        _sharing.Connected(_link, null);
        Ask();
        Report("opening");
        Assert.True(_sharing.Approve(PhoneSession, FakeAudio.Speakers));
        await Until(() => _audio.Open == 1);
        Report("playing");
        Assert.Equal(SharingPhase.Sharing, Phase);
    }

    private static string Reason(Frame frame) => MessageJson.Decode(frame, MessageJson.Default.ReasonMessage).Reason;

    /// <summary>Waits a moment and proves that nobody listened to any device.</summary>
    private async Task NothingWasCaptured()
    {
        await Task.Delay(100);
        Assert.Empty(_audio.Opened);
    }

    [Fact]
    public async Task A_connection_alone_captures_nothing()
    {
        _sharing.Connected(_link, null);
        await NothingWasCaptured();
        Assert.Equal(SharingPhase.Idle, Phase);
        Assert.Empty(await _link.Sent());
    }

    [Fact]
    public async Task A_request_waits_for_the_approval_and_for_a_phone_that_can_play()
    {
        _sharing.Connected(_link, null);
        Ask();
        Report("opening");
        Assert.Equal(SharingPhase.Asked, Phase);
        await NothingWasCaptured();

        Assert.True(_sharing.Approve(PhoneSession, FakeAudio.Headset));
        await Until(() => _audio.Open == 1);
        Assert.Equal(["usb"], _audio.Opened);
        Assert.Equal(SharingPhase.Connecting, Phase);           // the phone has not confirmed anything yet
        Report("playing");
        Assert.Equal(SharingPhase.Sharing, Phase);

        await Until(() => _link.Out.Frames > 3);
        var sent = await _link.Sent();
        Assert.Equal(MessageType.Start, sent[0].Type);
        Assert.Contains(sent, f => f.Type == MessageType.Sound);
    }

    [Fact]
    public async Task An_approval_without_a_report_from_the_phone_captures_nothing()
    {
        _sharing.Connected(_link, null);
        Ask();
        Assert.True(_sharing.Approve(PhoneSession, FakeAudio.Speakers));
        await NothingWasCaptured();
        Report("call");
        await NothingWasCaptured();
        Assert.Equal(SharingPhase.Paused, Phase);
    }

    [Fact]
    public async Task An_invitation_waits_for_the_phone()
    {
        _sharing.Invite(FakeAudio.Speakers);                    // the phone is not connected yet
        _sharing.Connected(_link, null);
        var ask = Assert.Single(await _link.Sent());
        Assert.Equal(MessageType.Ask, ask.Type);
        Report("opening");                                      // a report is not an answer
        await NothingWasCaptured();

        Accept(_sharing.Status.Session!);
        Report("opening");
        await Until(() => _audio.Open == 1);
        Assert.Equal(["speakers"], _audio.Opened);
    }

    [Fact]
    public async Task Late_answers_never_touch_a_newer_session()
    {
        _sharing.Connected(_link, null);
        _sharing.Invite(FakeAudio.Speakers);
        string old = _sharing.Status.Session!;
        _sharing.Stop();
        _sharing.Invite(FakeAudio.Headset);
        Accept(old);                                            // the phone's answer was on its way
        var last = (await _link.Sent())[^1];
        Assert.Equal((MessageType.End, "unknown"), (last.Type, Reason(last)));
        Assert.Equal(SharingPhase.Invited, Phase);

        Ask();                                                  // now the laptop's user is asked
        Ask(Other);                                             // and the phone starts over
        Report("opening", Other);
        Assert.False(_sharing.Approve(PhoneSession, FakeAudio.Speakers));
        Assert.False(_sharing.Approve(old, FakeAudio.Speakers));
        Assert.False(_sharing.Approve(null, FakeAudio.Speakers));
        _sharing.Decline(PhoneSession);
        EndFromPhone(PhoneSession);
        Assert.Equal((SharingPhase.Asked, Other), (Phase, _sharing.Status.Session));
        await NothingWasCaptured();
    }

    [Fact]
    public async Task Decline_and_Stop_cancel_everything_that_waits()
    {
        _sharing.Connected(_link, null);
        Ask();
        Report("opening");
        _sharing.Decline(PhoneSession);
        var end = Assert.Single(await _link.Sent());
        Assert.Equal((MessageType.End, "declined"), (end.Type, Reason(end)));
        Assert.False(_sharing.Approve(PhoneSession, FakeAudio.Speakers));

        _sharing.Invite(FakeAudio.Speakers);
        string session = _sharing.Status.Session!;
        _sharing.Stop();
        Accept(session);
        Report("opening", session);
        await NothingWasCaptured();
        Assert.Equal(SharingPhase.Idle, Phase);
    }

    [Fact]
    public async Task Stop_ends_the_capture_and_no_sound_follows()
    {
        await Share();
        await Until(() => _link.Out.Frames > 3);
        _sharing.Stop();
        Assert.Equal(0, _link.Out.Frames);
        await _sharing.Released.WaitAsync(TimeSpan.FromSeconds(2), TestContext.Current.CancellationToken);
        Assert.Equal(0, _audio.Open);
        await Task.Delay(100, TestContext.Current.CancellationToken);
        var sent = await _link.Sent();
        Assert.Equal(MessageType.End, sent[^1].Type);
        Assert.DoesNotContain(sent, f => f.Type == MessageType.Sound);
    }

    [Fact]
    public async Task Questions_expire_after_a_minute()
    {
        _sharing.Connected(_link, null);
        Ask();
        Report("opening");
        _clock.Advance(59);
        _sharing.CheckTime();
        Assert.Equal(SharingPhase.Asked, Phase);
        _clock.Advance(2);
        _sharing.CheckTime();
        Assert.Equal((SharingPhase.Idle, "timeout"), (Phase, _sharing.Status.Ended));
        Assert.False(_sharing.Approve(PhoneSession, FakeAudio.Speakers));
        await NothingWasCaptured();
    }

    /// <summary>No test below calls CheckTime. The decision itself has to look at the clock.</summary>
    [Theory]
    [InlineData(59_999, true), InlineData(60_000, false), InlineData(60_001, false)]
    public async Task An_approval_counts_only_before_the_deadline(int ms, bool counts)
    {
        _sharing.Connected(_link, null);
        Ask();
        Report("opening");
        _clock.AdvanceMs(ms);
        Assert.Equal(counts, _sharing.Approve(PhoneSession, FakeAudio.Speakers));
        if (counts)
        {
            await Until(() => _audio.Open == 1);
            Assert.Null(_sharing.Status.TimeLeft);
            return;
        }
        Assert.Equal((SharingPhase.Idle, "timeout"), (Phase, _sharing.Status.Ended));
        var end = Assert.Single(await _link.Sent());
        Assert.Equal((MessageType.End, "timeout"), (end.Type, Reason(end)));
        await NothingWasCaptured();
        Ask(Other);                                             // the old answer does not count for the next question
        Assert.False(_sharing.Approve(PhoneSession, FakeAudio.Speakers));
        Assert.Equal((SharingPhase.Asked, Other), (Phase, _sharing.Status.Session));
    }

    [Theory]
    [InlineData(59_999, true), InlineData(60_000, false), InlineData(60_001, false)]
    public async Task An_accepted_invitation_counts_only_before_the_deadline(int ms, bool counts)
    {
        _sharing.Connected(_link, null);
        _sharing.Invite(FakeAudio.Speakers);
        string session = _sharing.Status.Session!;
        await _link.Sent();
        _clock.AdvanceMs(ms);
        Accept(session);
        Report("opening", session);
        if (counts)
        {
            await Until(() => _audio.Open == 1);
            return;
        }
        Assert.Equal((SharingPhase.Idle, "timeout"), (Phase, _sharing.Status.Ended));
        Assert.Equal("timeout", Reason((await _link.Sent())[0]));
        await NothingWasCaptured();
    }

    [Theory]
    [InlineData(59_999, true), InlineData(60_000, false), InlineData(60_001, false)]
    public async Task A_lost_phone_may_return_only_before_the_deadline(int ms, bool counts)
    {
        await Share();
        _sharing.Disconnected(_link);
        await _sharing.Released.WaitAsync(TimeSpan.FromSeconds(2), TestContext.Current.CancellationToken);
        int opened = _audio.Opened.Count;
        _clock.AdvanceMs(ms);
        var second = new Link();
        _sharing.Connected(second, PhoneSession);
        Report("opening", PhoneSession, second);
        if (counts)
        {
            await Until(() => _audio.Open == 1);
            return;
        }
        Assert.Equal((SharingPhase.Idle, "timeout"), (Phase, _sharing.Status.Ended));
        var end = Assert.Single(await second.Sent());
        Assert.Equal((MessageType.End, "unknown"), (end.Type, Reason(end)));
        Assert.Equal(opened, _audio.Opened.Count);
    }

    [Fact]
    public async Task A_new_source_is_not_approved_for_a_phone_that_stayed_away_too_long()
    {
        await Share();
        _sharing.ReleaseSource();
        _sharing.Disconnected(_link);
        int opened = _audio.Opened.Count;
        _clock.AdvanceMs(60_000);
        Assert.False(_sharing.Approve(PhoneSession, FakeAudio.Headset));
        Assert.Equal((SharingPhase.Idle, "timeout"), (Phase, _sharing.Status.Ended));
        Assert.Equal(opened, _audio.Opened.Count);
    }

    [Fact]
    public void An_invitation_that_is_over_is_not_sent_to_a_phone_that_connects_later()
    {
        _sharing.Invite(FakeAudio.Speakers);
        _clock.AdvanceMs(60_000);
        _sharing.Connected(_link, null);
        Assert.Equal(SharingPhase.Idle, Phase);
        using var soon = new CancellationTokenSource(50);
        Assert.Throws<OperationCanceledException>(() => _link.Out.Take(soon.Token));
    }

    /// <summary>The phone mutes and unmutes before START reached it. Its mark must stay behind the sound that is already waiting.</summary>
    [Fact]
    public async Task A_mark_before_the_first_sound_comes_back_behind_START()
    {
        _sharing.Connected(_link, null);
        Ask();
        Phone(MessageType.Mark, new MarkMessage(PhoneSession, 1), MessageJson.Default.MarkMessage);
        Assert.Empty(await _link.Sent());                       // nobody has approved yet, so the phone asks again after START
        Report("opening");
        Assert.True(_sharing.Approve(PhoneSession, FakeAudio.Speakers));
        Phone(MessageType.Mark, new MarkMessage(PhoneSession, 2), MessageJson.Default.MarkMessage);
        await Until(() => _link.Out.Frames > 2);
        var sent = await _link.Sent();
        Assert.Equal(MessageType.Start, sent[0].Type);
        Assert.Equal(2, MessageJson.Decode(Assert.Single(sent, f => f.Type == MessageType.Mark), MessageJson.Default.MarkMessage).Mark);
    }

    [Theory]
    [InlineData("call"), InlineData("focus"), InlineData("no_output")]
    public async Task Nothing_is_captured_while_the_phone_cannot_play(string state)
    {
        await Share();
        Report(state);
        Assert.Equal(SharingPhase.Paused, Phase);
        await _sharing.Released.WaitAsync(TimeSpan.FromSeconds(2), TestContext.Current.CancellationToken);
        Assert.Equal(0, _audio.Open);
        await _link.Sent();

        Report("opening");
        await Until(() => _audio.Open == 1);
        var start = MessageJson.Decode((await _link.Sent())[0], MessageJson.Default.StartMessage);
        Assert.Equal(2u, start.Stream);                         // so that no older frame can be played
    }

    [Fact]
    public async Task Mute_on_the_phone_is_not_a_stop()
    {
        await Share();
        Report("muted");
        Assert.Equal(SharingPhase.Sharing, Phase);
        Assert.Equal(1, _audio.Open);
        Assert.True(_sharing.Status.Phone!.Muted);
    }

    [Fact]
    public async Task A_removed_source_needs_a_new_approval_even_when_it_returns()
    {
        await Share();
        await _link.Sent();
        _audio.Present["speakers"] = false;
        await Until(() => Phase == SharingPhase.NeedsSource);
        Assert.True(_sharing.Status.SourceMissing);
        var hold = (await _link.Sent()).Last(f => f.Type != MessageType.Sound);
        Assert.Equal((MessageType.Hold, "source_missing"), (hold.Type, Reason(hold)));

        _audio.Present["speakers"] = true;
        Report("opening");
        await Task.Delay(200, TestContext.Current.CancellationToken);
        Assert.Equal(0, _audio.Open);
        Assert.Equal(["speakers"], _audio.Opened.Distinct());

        Assert.True(_sharing.Approve(PhoneSession, FakeAudio.Headset));
        await Until(() => _audio.Open == 1);
        Assert.Equal("usb", _audio.Opened.Last());
    }

    [Fact]
    public async Task Changing_the_source_stops_the_old_one_before_the_new_one_is_approved()
    {
        await Share();
        _sharing.ReleaseSource();
        await _sharing.Released.WaitAsync(TimeSpan.FromSeconds(2), TestContext.Current.CancellationToken);
        Assert.Equal((0, SharingPhase.NeedsSource, false), (_audio.Open, Phase, _sharing.Status.SourceMissing));
        Report("opening");
        await Task.Delay(100, TestContext.Current.CancellationToken);
        Assert.Equal(0, _audio.Open);
        Assert.True(_sharing.Approve(PhoneSession, FakeAudio.Headset));
        await Until(() => _audio.Open == 1);
    }

    [Fact]
    public async Task After_a_lost_link_the_same_session_continues_without_asking_again()
    {
        await Share();
        _sharing.Disconnected(_link);
        Assert.Equal(SharingPhase.Reconnecting, Phase);
        await _sharing.Released.WaitAsync(TimeSpan.FromSeconds(2), TestContext.Current.CancellationToken);
        Assert.Equal(0, _audio.Open);

        var second = new Link();
        _clock.Advance(50);
        _sharing.Connected(second, PhoneSession);
        await Task.Delay(100, TestContext.Current.CancellationToken);
        Assert.Equal(0, _audio.Open);                           // not before the phone says that it can play
        Report("opening", link: second);
        await Until(() => _audio.Open == 1);
        Assert.Equal(MessageType.Start, (await second.Sent())[0].Type);
        _sharing.Disconnected(_link);                           // the old connection is only closed now
        Assert.NotEqual(SharingPhase.Reconnecting, Phase);
    }

    [Fact]
    public async Task A_phone_that_returns_too_late_or_without_its_session_has_to_ask_again()
    {
        await Share();
        _sharing.Disconnected(_link);
        _clock.Advance(61);
        _sharing.CheckTime();
        Assert.Equal((SharingPhase.Idle, "timeout"), (Phase, _sharing.Status.Ended));
        var late = new Link();
        _sharing.Connected(late, PhoneSession);
        var end = Assert.Single(await late.Sent());
        Assert.Equal((MessageType.End, "unknown"), (end.Type, Reason(end)));

        int opened = _audio.Opened.Count;
        Phone(MessageType.Ask, new SessionMessage(Other), MessageJson.Default.SessionMessage, late);
        Report("opening", Other, late);
        Assert.True(_sharing.Approve(Other, FakeAudio.Speakers));
        await Until(() => _audio.Opened.Count == opened + 1);
        _sharing.Disconnected(late);
        _sharing.Connected(new Link(), null);                   // the app was restarted
        Assert.Equal(SharingPhase.Idle, Phase);
        await _sharing.Released.WaitAsync(TimeSpan.FromSeconds(2), TestContext.Current.CancellationToken);
        Assert.Equal(0, _audio.Open);
    }

    [Fact]
    public async Task If_both_ask_at_once_the_phone_counts_and_a_running_session_is_not_disturbed()
    {
        _sharing.Connected(_link, null);
        _sharing.Invite(FakeAudio.Headset);
        Ask();
        Report("opening");
        Assert.Equal((SharingPhase.Asked, PhoneSession), (Phase, _sharing.Status.Session));
        Assert.Null(_sharing.Status.Source);                    // the choice for the invitation is no approval
        await NothingWasCaptured();

        Assert.True(_sharing.Approve(PhoneSession, FakeAudio.Speakers));
        await Until(() => _audio.Open == 1);
        await _link.Sent();
        Ask(Other);
        var end = (await _link.Sent()).First(f => f.Type != MessageType.Sound);
        Assert.Equal((MessageType.End, "busy"), (end.Type, Reason(end)));
        Assert.Equal(PhoneSession, _sharing.Status.Session);
    }

    [Fact]
    public async Task A_mark_comes_back_behind_the_sound_that_was_waiting()
    {
        await Share();
        await Until(() => _link.Out.Frames > 2);
        Phone(MessageType.Mark, new MarkMessage(PhoneSession, 1), MessageJson.Default.MarkMessage);
        Phone(MessageType.Mark, new MarkMessage(PhoneSession, 2), MessageJson.Default.MarkMessage);
        Phone(MessageType.Mark, new MarkMessage(Other, 9), MessageJson.Default.MarkMessage);
        var sent = await _link.Sent();
        int at = sent.FindIndex(f => f.Type == MessageType.Mark);
        Assert.Equal(2, MessageJson.Decode(sent[at], MessageJson.Default.MarkMessage).Mark);
        Assert.Single(sent, f => f.Type == MessageType.Mark);
        Assert.True(sent.Take(at).Count(f => f.Type == MessageType.Sound) > 2, "the mark overtook the sound");
    }

    [Fact]
    public void A_slow_network_loses_the_oldest_sound_but_no_message()
    {
        var box = new Outbox();
        box.Sound([0]);
        box.Mark([100]);
        for (byte i = 1; i <= 25; i++) box.Sound([i]);
        box.Message([200]);
        Assert.Equal(16, box.Dropped);
        var order = new List<byte>();
        using var soon = new CancellationTokenSource(50);
        try { while (true) order.Add(box.Take(soon.Token)[0]); }
        catch (OperationCanceledException) { }
        Assert.Equal([200, 100, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25], order);
    }

    [Fact]
    public async Task Nothing_starts_after_the_program_was_closed()
    {
        _sharing.Connected(_link, null);
        Ask();
        Report("opening");
        _sharing.Dispose();
        Assert.False(_sharing.Approve(PhoneSession, FakeAudio.Speakers));
        _sharing.Invite(FakeAudio.Speakers);
        Ask(Other);
        Assert.Equal(SharingPhase.Idle, Phase);
        await NothingWasCaptured();
    }

    [Fact]
    public void Wrong_messages_and_names_are_protocol_errors()
    {
        _sharing.Connected(_link, null);
        Assert.Throws<ProtocolException>(() => Ask("short"));
        Assert.Throws<ProtocolException>(() => Ask(new string('X', 32)));
        Assert.Throws<ProtocolException>(() => _sharing.Receive(_link, new Frame(MessageType.Audio, new byte[12])));
        Assert.Throws<ProtocolException>(() => _sharing.Receive(_link, new Frame(MessageType.Start, "{}"u8.ToArray())));
    }
}
