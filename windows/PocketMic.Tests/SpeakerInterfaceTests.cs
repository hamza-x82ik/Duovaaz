using System.Runtime.ExceptionServices;
using PocketMic.App;
using PocketMic.App.Ui;
using PocketMic.Core.Protocol;
using PocketMic.Core.Server;
using PocketMic.Core.Speaker;
using Xunit;

namespace PocketMic.Tests;

/// <summary>What the window says in Speaker mode.</summary>
public class SpeakerFactsTests
{
    private static readonly SpeakerFacts Ready = new(SharingPhase.Idle, "Phone", "Speakers (Test)", 85);
    private static readonly SpeakerFacts Sharing = Ready with { Phase = SharingPhase.Sharing, PhoneState = "playing", PhoneOutput = "speaker", PhoneVolume = 65 };

    [Fact]
    public void OnlyAConfirmedPlaybackLooksLikeSharing()
    {
        foreach (var phase in Enum.GetValues<SharingPhase>())
        {
            var facts = Sharing with { Phase = phase };
            bool real = phase == SharingPhase.Sharing;
            Assert.Equal(real, facts.Title == "Sharing");
            Assert.Equal(real, facts.Mood == Mood.Live);
            Assert.Equal(real, facts.IconName == "speaker-live");
            Assert.Equal(real, facts.PhoneDetail == "Receiving audio");
            Assert.Equal(real, facts.OutputDetail == "Playing on the phone");
        }
    }

    [Fact]
    public void EveryKindOfSilenceHasItsOwnName()
    {
        Assert.Equal("Muted", (Sharing with { Muted = true, PhoneState = "muted" }).Title);
        Assert.Contains("still on", (Sharing with { Muted = true }).Detail);
        Assert.Equal("Volume off", (Sharing with { PhoneVolume = 0 }).Title);
        Assert.Equal("Level at zero", (Sharing with { SendLevel = 0, PhoneState = "quiet" }).Title);
        Assert.Equal("Quiet", (Sharing with { PhoneState = "quiet" }).Title);
        Assert.Equal("Silent, nothing to play", (Sharing with { PhoneState = "quiet" }).OutputDetail);
    }

    [Fact]
    public void AnUnexpectedEndIsExplainedAndNeverAsOutOfReachIfItWasNot()
    {
        SpeakerFacts Ended(string why, SharingPhase during) => Ready with { Ended = why, EndedIn = during };
        Assert.Contains("out of reach for 60 seconds", Ended("timeout", SharingPhase.Reconnecting).Detail);
        foreach (var facts in new[] { Ended("timeout", SharingPhase.Invited), Ended("timeout", SharingPhase.Asked), Ended("declined", SharingPhase.Invited) })
        {
            Assert.Equal("Stopped", facts.Title);
            Assert.EndsWith("Nothing was shared.", facts.Detail);
        }
        Assert.Equal("Ready", Ready.Title);
    }

    [Fact]
    public void TheCountdownIsOnlyThereWhileThePhoneIsAway()
    {
        Assert.Equal("Stops trying in 0:09", (Ready with { Phase = SharingPhase.Reconnecting, SecondsLeft = 9 }).MeterNote);
        Assert.Equal("", (Sharing with { SecondsLeft = 9 }).MeterNote);
    }

    [Fact]
    public void AMissingSourceNeverOffersToStart()
    {
        foreach (var facts in new[] { Ready with { SourceMissing = true }, Ready with { Source = null }, Ready with { Phase = SharingPhase.NeedsSource, SourceMissing = true } })
        {
            Assert.Equal("&Choose source", facts.NextStep);
            Assert.Equal("Unavailable", facts.SourceName);
            Assert.Equal(Mood.Attention, facts.Mood);
        }
        Assert.Equal("&Start sharing", Ready.NextStep);
    }

    [Fact]
    public void SwitchingNeedsStopFirst()
    {
        foreach (var phase in Enum.GetValues<SharingPhase>())
        {
            Assert.Equal(phase == SharingPhase.Idle, (Ready with { Phase = phase }).CanSwitch);
            Assert.Equal(phase != SharingPhase.Idle, (Ready with { Phase = phase }).CanStop);
        }
        var microphone = new MainFacts(ReceiverState.Waiting, "Phone", false, "CABLE Input", 0);
        Assert.True(microphone.CanSwitch);
        Assert.False((microphone with { State = ReceiverState.Live }).CanSwitch);
        Assert.False((microphone with { State = ReceiverState.Muted }).CanSwitch);
        Assert.False((microphone with { Lost = true }).CanSwitch);
        Assert.False((microphone with { Phone = null }).HasModes);
        Assert.True((microphone with { Output = null, CableInstalled = false }).HasModes);   // paired, but no cable
    }
}

/// <summary>
/// The real window of the app with the real receiver behind it. The phone connects over TCP and
/// TLS. The playback devices are synthetic, so no sound of the computer is recorded.
/// </summary>
public class SpeakerWindowTests
{
    private const string Session = "0123456789abcdef0123456789abcdef";

    private sealed class Desk : IDisposable
    {
        private readonly TempFolder _folder = new();
        public Desk()
        {
            Host = new ReceiverHost(_folder.Path, 0, _ => new FakeOutput(), Audio);
            Host.SaveSettings(Host.Settings with { BluetoothEnabled = false });
            Credential = Host.Devices.Pair("p", "Phone")!;
            Form = new MainForm(Host) { ShowInTaskbar = false };
            Form.Show();
            Until(() => Host.WiFi.Problem is null);
        }

        public FakeAudio Audio { get; } = new();
        public ReceiverHost Host { get; }
        public MainForm Form { get; }
        public string Credential { get; }
        public SharingPhase Phase => Host.Sharing.Status.Phase;

        /// <summary>Lets the window work until something is true.</summary>
        public void Until(Func<bool> condition)
        {
            for (int i = 0; i < 1000 && !condition(); i++)
            {
                Application.DoEvents();
                Thread.Sleep(5);
            }
            Assert.True(condition(), "timed out");
        }

        public T Wait<T>(Task<T> task)
        {
            Until(() => task.IsCompleted);
            return task.GetAwaiter().GetResult();
        }

        public void Wait(Task task)
        {
            Until(() => task.IsCompleted);
            task.GetAwaiter().GetResult();
        }

        public void Pause(int ms)
        {
            var end = DateTime.UtcNow.AddMilliseconds(ms);
            while (DateTime.UtcNow < end) { Application.DoEvents(); Thread.Sleep(5); }
        }

        private static IEnumerable<Control> All(Control parent) => parent.Controls.Cast<Control>().SelectMany(c => All(c).Prepend(c));
        public bool Has(string text) => All(Form).Any(c => c is ButtonBase { Visible: true, Enabled: true } && c.Text.Replace("&", "") == text);
        public string Title => All(Form).OfType<StatusBand>().Single().AccessibleName!;

        public void Press(string text)
        {
            Until(() => Has(text));
            var button = All(Form).OfType<ButtonBase>().First(c => c.Visible && c.Enabled && c.Text.Replace("&", "") == text);
            if (button is RadioButton choice) choice.PerformClick(); else ((Button)button).PerformClick();
            Application.DoEvents();
        }

        public Phone Connect()
        {
            var phone = Wait(Phone.OpenAsync(Host.WiFi.Port, Host.Identity.Fingerprint));
            phone.SpeakerMode = true;
            Wait(phone.Send(MessageType.Hello, new HelloMessage(2, "p", "Phone", new AuthInfo("credential", Credential), "pcm16", 48000, 1, 10, false)
                { Mode = "speaker" }, MessageJson.Default.HelloMessage));
            Wait(phone.Expect(MessageType.Ready, MessageJson.Default.SpeakerReadyMessage));
            Until(() => Host.Sharing.Status.PhoneReachable);
            return phone;
        }

        public void Say(Phone phone, string session, string state, bool muted = false) => Wait(phone.Send(MessageType.Report,
            new ReportMessage(session, state, muted, "speaker", 65, 0, 0, 0, 0, 0, 0, 0), MessageJson.Default.ReportMessage));

        public void Asks(Phone phone, string session)
        {
            Wait(phone.Send(MessageType.Ask, new SessionMessage(session), MessageJson.Default.SessionMessage));
            Say(phone, session, "opening");
            Until(() => Phase == SharingPhase.Asked && Title.StartsWith("Share audio?"));
        }

        public void Dispose()
        {
            Form.Dispose();
            Host.Dispose();
            _folder.Dispose();
        }
    }

    private static void OnDesk(Action<Desk> test)
    {
        ExceptionDispatchInfo? error = null;
        var thread = new Thread(() =>
        {
            try
            {
                using var desk = new Desk();
                test(desk);
            }
            catch (Exception e) { error = ExceptionDispatchInfo.Capture(e); }
        });
        thread.SetApartmentState(ApartmentState.STA);
        thread.Start();
        Assert.True(thread.Join(TimeSpan.FromSeconds(60)), "The window did not answer.");
        error?.Throw();
    }

    private static void Close(Phone phone) => phone.DisposeAsync().AsTask().Wait(1000);

    [Fact]
    public void ChoosingAModeIsRememberedAndRecordsNothing() => OnDesk(desk =>
    {
        Assert.Equal(UseMode.Microphone, desk.Host.Settings.Mode);
        desk.Press("Speaker");
        Assert.StartsWith("Ready.", desk.Title);
        Assert.Equal(UseMode.Speaker, desk.Host.Settings.Mode);
        desk.Pause(300);
        Assert.Equal(SharingPhase.Idle, desk.Phase);
        Assert.Empty(desk.Audio.Opened);
        desk.Press("Microphone");
        Assert.Equal(UseMode.Microphone, desk.Host.Settings.Mode);
        Assert.NotEmpty(desk.Host.Devices.Device!.Name);     // the pairing stays
    });

    [Fact]
    public void TheLaptopInvitesOnlyAfterItsUserAgreed() => OnDesk(desk =>
    {
        var phone = desk.Connect();
        desk.Press("Speaker");
        desk.Press("Start sharing");                         // only opens the question
        Assert.NotNull(desk.Form.OpenDialog);
        Assert.Equal(SharingPhase.Idle, desk.Phase);
        desk.Press("Cancel");
        Assert.Equal(SharingPhase.Idle, desk.Phase);

        desk.Press("Start sharing");
        desk.Press("Start sharing");                         // the button of the question
        desk.Until(() => desk.Title.StartsWith("Waiting."));
        Assert.Empty(desk.Audio.Opened);                     // the phone has not accepted yet
        Assert.Equal("speakers", desk.Host.Settings.SourceId);
        string session = desk.Wait(phone.Expect(MessageType.Ask, MessageJson.Default.SessionMessage)).Session;
        desk.Wait(phone.Send(MessageType.Accept, new SessionMessage(session), MessageJson.Default.SessionMessage));
        desk.Say(phone, session, "opening");
        desk.Until(() => desk.Audio.Open == 1);
        Assert.False(desk.Title.StartsWith("Sharing"), "The phone has not confirmed that it plays.");
        desk.Say(phone, session, "playing");
        desk.Until(() => desk.Title.StartsWith("Sharing."));
        Assert.False(desk.Has("Microphone"));                // Stop comes first
        desk.Say(phone, session, "muted", muted: true);
        desk.Until(() => desk.Title.StartsWith("Muted."));
        Assert.Equal(1, desk.Audio.Open);                    // mute on the phone is not Stop
        desk.Press("Stop sharing");
        Assert.Equal(SharingPhase.Idle, desk.Phase);
        desk.Until(() => desk.Audio.Open == 0);
        Assert.True(desk.Has("Microphone"));
        Close(phone);
    });

    [Fact]
    public void ARequestShowsItselfAndDeclineRecordsNothing() => OnDesk(desk =>
    {
        var phone = desk.Connect();
        desk.Asks(phone, Session);                           // the window was in Microphone mode
        desk.Press("Decline");
        Assert.Equal(SharingPhase.Idle, desk.Phase);
        Assert.StartsWith("Ready.", desk.Title);
        Assert.Empty(desk.Audio.Opened);

        desk.Asks(phone, Session.Replace('0', 'a'));
        desk.Press("Review request");
        desk.Press("Cancel");
        Assert.Equal(SharingPhase.Idle, desk.Phase);
        Assert.Empty(desk.Audio.Opened);
        Close(phone);
    });

    [Fact]
    public void AnOpenQuestionCannotAnswerANewerRequest() => OnDesk(desk =>
    {
        var phone = desk.Connect();
        desk.Asks(phone, Session);
        desk.Press("Review request");
        Assert.NotNull(desk.Form.OpenDialog);
        desk.Wait(phone.Send(MessageType.Ask, new SessionMessage(Session.Replace('0', 'b')), MessageJson.Default.SessionMessage));
        desk.Until(() => desk.Form.OpenDialog is null);
        desk.Until(() => desk.Has("Review request"));
        Assert.Equal(SharingPhase.Asked, desk.Phase);
        Assert.Empty(desk.Audio.Opened);
        Close(phone);
    });

    [Fact]
    public void AnotherSourceStopsTheOldOneAndNeedsANewAnswer() => OnDesk(desk =>
    {
        var phone = desk.Connect();
        desk.Asks(phone, Session);
        desk.Press("Review request");
        desk.Press("Start sharing");
        desk.Until(() => desk.Audio.Open == 1);
        desk.Say(phone, Session, "playing");
        desk.Until(() => desk.Title.StartsWith("Sharing."));

        desk.Press("Change");
        desk.Press("USB audio device");
        Assert.Equal(1, desk.Audio.Open);                    // only looking at the list changes nothing
        desk.Press("Done");
        desk.Until(() => desk.Audio.Open == 0);
        Assert.Equal(SharingPhase.NeedsSource, desk.Phase);
        Assert.Equal(["speakers"], desk.Audio.Opened);
        desk.Press("Start sharing");
        desk.Until(() => desk.Audio.Open == 1);
        Assert.Equal(["speakers", "usb"], desk.Audio.Opened);
        Close(phone);
    });

    [Fact]
    public void ALostSourceIsNeverReplaced() => OnDesk(desk =>
    {
        var phone = desk.Connect();
        desk.Asks(phone, Session);
        desk.Press("Review request");
        desk.Press("Start sharing");
        desk.Until(() => desk.Audio.Open == 1);
        desk.Say(phone, Session, "playing");
        desk.Audio.Present["speakers"] = false;
        desk.Until(() => desk.Title.StartsWith("Source missing."));
        desk.Pause(500);
        Assert.Equal(0, desk.Audio.Open);
        Assert.DoesNotContain("usb", desk.Audio.Opened);
        Assert.True(desk.Has("Choose source"));
        Close(phone);
    });

    [Fact]
    public void AllPartsFitInEveryState() => OnDesk(desk =>
    {
        using var window = new MicWindow { ShowInTaskbar = false };
        window.Show();
        var facts = new SpeakerFacts(SharingPhase.Idle, "The very long name of somebody\u2019s telephone", "Loudspeakers of a very long name (Realtek High Definition Audio)", 85);
        foreach (var phase in Enum.GetValues<SharingPhase>())
        {
            window.View.Show(facts with { Phase = phase, Muted = true });
            Application.DoEvents();
            Check(window.View);
        }

        static void Check(Control parent)
        {
            foreach (Control part in parent.Controls)
            {
                if (!part.Visible) continue;
                Assert.True(part.Left >= 0 && part.Right <= parent.ClientRectangle.Width, $"{part.GetType().Name} {part.Text} is too wide");
                Check(part);
            }
        }
    });
}
