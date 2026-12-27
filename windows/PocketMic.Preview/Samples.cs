using PocketMic.App.Ui;
using PocketMic.Core.Audio;
using PocketMic.Core.Security;
using PocketMic.Core.Server;
using PocketMic.Core.Speaker;

namespace PocketMic.Preview;

/// <summary>Every state of the window with made-up values. The pictures have the names of the pictures of the design.</summary>
internal static class Samples
{
    private const string Cable = "CABLE Input (VB-Audio Virtual Cable)";

    public static readonly MainFacts Paired = new(ReceiverState.Waiting, "Galaxy A32", false, Cable, 0);

    // Speaker mode
    private static readonly AudioDevice[] Sources = [new("1", "Speakers (Realtek Audio)", ""), new("2", "USB audio device", "")];
    private static readonly SpeakerFacts Ready = new(SharingPhase.Idle, "Galaxy A32", Sources[0].Name, 85) { PhoneOutput = "speaker", PhoneVolume = 65 };
    public static readonly SpeakerFacts Sharing = Ready with { Phase = SharingPhase.Sharing, PhoneState = "playing", PhoneReachable = true };

    private static readonly OutputOption[] Outputs =
    [
        new("1", Cable, "Use this one for calls", true),
        new("2", "CABLE In 16 Ch (VB-Audio Virtual Cable)", "Similar name, 16 channels. Choose CABLE Input unless you know you need this.", true),
        new("3", "Headphones (Realtek(R) Audio)", "You would hear yourself. Call apps can\u2019t use it.", false),
        new("4", "Speakers (Realtek(R) Audio)", "You would hear yourself. Call apps can\u2019t use it.", false),
    ];

    // Addresses and names from the ranges for examples, not from a real network.
    private static readonly string[] Addresses = ["192.0.2.24 (Wi-Fi)", "198.51.100.7 (Ethernet)"];
    private static readonly string[] Print = "7C1E 09A4 D35B 88F2 41C0 6E9D B217 3FA8 5D60 E4C3 902B 17FE A86D 0B39 C75A 24D1".Split(' ');
    private static readonly string Uri = PairingUri.Build(["192.0.2.24", "198.51.100.7"], 8765, new byte[32], "EXAMPLEEXAMPLEEXAMPLE1", "EXAMPLE-LAPTOP", null);

    private static PairFacts Pair(bool valid) => new(Uri, valid ? TimeSpan.FromMinutes(5) : null, "042617", valid ? TimeSpan.FromMinutes(2) : null, Addresses, 8765, Print);

    // The two states that the real app cannot know yet. See BACKEND_REQUIREMENTS.md. They exist only here.
    private sealed record RestartNeeded(MainFacts Like) : MainFacts(Like)
    {
        public override string Detail => "The virtual cable is installed. Restart Windows to finish.";
        public override string? NextStep => "&Restart Windows";
    }

    private sealed record WithCountdown(MainFacts Like) : MainFacts(Like)
    {
        public override string LinkDetail => "Lost. Session closes in 0:43";
    }

    /// <param name="save">Saves a picture under this name.</param>
    /// <param name="wait">Moves the clock of the animations.</param>
    public static void SaveAll(MicWindow window, Action<string> save, Action<double> wait)
    {
        void Main(string name, MainFacts facts, Dialog? dialog = null, float level = 0)
        {
            window.ShowPage(window.View);
            window.View.Show(facts);
            window.ShowState(facts.IconName);
            wait(10);
            for (int i = 0; i < 60; i++) window.View.ShowLevel(new AudioLevel(level, level, false), facts.BoostDb, 0.03);
            window.Ask(dialog);
            wait(0.5);
            save(name);
            window.Ask(null);
        }

        static void Nothing() { }
        var live = Paired with { State = ReceiverState.Live };
        var setup = Paired with { Phone = null, Output = null, CableInstalled = false };

        Main("Virtual cable needed", setup);
        Main("Restart needed, preview only", new RestartNeeded(setup));
        Main("No output chosen", setup with { CableInstalled = true });
        Main("Saved output gone, not paired", Paired with { Phone = null, OutputProblem = "The output device you chose before, \"CABLE Input\", is not available. Connect it again or choose another one.", OutputMissing = true });
        Main("No phone paired", Paired with { Phone = null });
        Main("Forget incomplete", Paired with { Phone = null, ForgetIncomplete = true, PairingProblem = "The forgotten phone could connect again after a restart. Press Forget phone once more." });
        Main("Waiting", Paired);
        Main("Waiting, loudspeakers", Paired with { Output = "Speakers (Realtek(R) Audio)", IsCable = false });
        Main("Live", live, level: 0.1f);
        Main("Live over Bluetooth, loud", live with { Bluetooth = true, BoostDb = 12 }, level: 0.98f);
        Main("Live without sound", live with { Silent = true });
        Main("Muted", Paired with { State = ReceiverState.Muted });
        Main("Connection lost", Paired with { Lost = true });
        Main("Connection lost, muted, preview only countdown", new WithCountdown(Paired with { Lost = true, WasMuted = true }));
        Main("Output locked by another app", live with { OutputProblem = "Another program is using the output device exclusively." }, level: 0.05f);
        Main("Output missing while live", live with { OutputProblem = "gone", OutputMissing = true }, level: 0.1f);
        Main("Output missing while waiting", Paired with { OutputProblem = "gone", OutputMissing = true });
        Main("Long name", live with { Phone = "The very long name of somebody\u2019s telephone" }, level: 0.1f);

        Main("Output chooser", Paired, Dialogs.Outputs(Outputs, "1", null, _ => { }, Nothing));
        Main("Speakers warning", Paired, Dialogs.Outputs(Outputs, "4", null, _ => { }, Nothing));
        Main("Output chooser, saved one missing", Paired with { OutputProblem = "gone", OutputMissing = true }, Dialogs.Outputs(Outputs[2..], null, Cable, _ => { }, Nothing));
        Main("Output chooser during setup", setup with { CableInstalled = true }, Dialogs.Outputs(Outputs, null, null, _ => { }, Nothing));
        Main("Test before", Paired, Dialogs.TestQuestion(Cable, true, Nothing, Nothing));
        Main("Test running", Paired with { Testing = true }, Dialogs.TestRunning(true, Nothing));
        Main("Test passed", Paired, Dialogs.TestPassed("CABLE Input", "CABLE Output", -18, true, Nothing));
        Main("Test failed", Paired, Dialogs.TestFailed("The tone didn\u2019t come back",
            "CABLE Output stayed silent. Check it isn\u2019t disabled or muted in Windows sound settings. If you just installed the cable, restart Windows.", Nothing, Nothing, Nothing));
        Main("Forget phone", Paired, Dialogs.Forget("Galaxy A32", false, Nothing, Nothing));
        Main("Forget failed", Paired, Dialogs.ForgetFailed("Galaxy A32", Nothing, Nothing));

        window.View.ShowReadings([
            new("Wi-Fi", "Ready on port 8765"), new("Address", Addresses[0]), new("Address", Addresses[1]), new("Bluetooth", "Ready"),
            new("Last disconnect", "None this session"), new("Transport", "Wi-Fi"), new("Sample rate", "48 kHz"),
            new("Buffer, now and target", "38 of 40 ms"), new("Output device delay, estimate", "22 ms"), new("Missing frames", "0"),
            new("Gaps", "0"), new("Skipped audio", "0 ms"), new("Round trip (not mic-to-call delay)", "9 ms"), new("Clock correction", "-4 ppm"),
        ]);
        window.View.ShowDiagnostics(true);
        Main("Diagnostics open", live, level: 0.1f);
        window.View.ShowDiagnostics(false);

        SaveSpeaker(window, save, wait);

        window.Pairing.Show(Pair(true));
        window.ShowPage(window.Pairing);
        save("Pair phone");
        window.Pairing.ShowTyping(true);
        save("Typed pairing details");
        window.Pairing.ShowTyping(false);
        window.Pairing.Show(Pair(false));
        save("Pairing code expired");
        window.Pairing.ShowTyping(true);
        save("Typed pairing, expired");
        window.ShowPage(window.View);
    }

    /// <summary>The names are those of the pictures in the design, with "Speaker" before them.</summary>
    private static void SaveSpeaker(MicWindow window, Action<string> save, Action<double> wait)
    {
        void Speaker(string name, SpeakerFacts facts, Dialog? dialog = null, float level = 0)
        {
            window.ShowPage(window.View);
            window.View.Show(facts);
            window.ShowState(facts.IconName);
            wait(10);
            for (int i = 0; i < 60; i++) window.View.ShowSharedLevels(new AudioLevel(level, level, false), new AudioLevel(level * 0.4f, level * 0.4f, false), 0.03);
            window.Ask(dialog);
            wait(0.5);
            save("Speaker, " + name);
            window.Ask(null);
        }

        static void Nothing() { }
        const float music = 0.3f;
        var away = Sharing with { Phase = SharingPhase.Reconnecting, SecondsLeft = 60, PhoneReachable = false };
        var paused = Sharing with { Phase = SharingPhase.Paused };
        var asked = Ready with { Phase = SharingPhase.Asked, PhoneReachable = true };

        Speaker("Pairing", Ready with { Phone = null, PhoneOutput = null });
        Speaker("Ready", Ready);
        Speaker("Timed out", Ready with { Ended = "timeout", EndedIn = SharingPhase.Reconnecting });
        Speaker("Invitation from Windows", Ready with { Phase = SharingPhase.Invited, PhoneReachable = true });
        Speaker("Request from phone", asked);
        Speaker("Approval", asked, Dialogs.Share("Galaxy A32", Sources[0].Name, Nothing, Nothing));
        Speaker("Connecting", Ready with { Phase = SharingPhase.Connecting, PhoneReachable = true });
        Speaker("Playing", Sharing, level: music);
        Speaker("Headphones", Sharing with { PhoneOutput = "headphones" }, level: music);
        Speaker("Muted", Sharing with { Muted = true, PhoneState = "muted" }, level: music);
        Speaker("Volume off", Sharing with { PhoneVolume = 0 }, level: music);
        Speaker("Level at zero", Sharing with { SendLevel = 0, PhoneState = "quiet" });
        Speaker("Quiet laptop", Sharing with { PhoneState = "quiet" });
        Speaker("Reconnecting", away);
        Speaker("Reconnecting while muted", away with { Muted = true });
        Speaker("Incoming call", paused with { PhoneState = "call" });
        Speaker("Headphones unplugged", paused with { PhoneState = "no_output", PhoneOutput = "headphones" });
        Speaker("Source missing", Sharing with { Phase = SharingPhase.NeedsSource, SourceMissing = true });
        Speaker("Source chooser", Sharing, Dialogs.Sources(Sources, "1", _ => { }, Nothing), music);
        Speaker("Stop and quit", Sharing, Dialogs.StopAndQuit("Galaxy A32", Nothing, Nothing), music);
        var readings = new Readings { Behind = Dialog.OnCard };
        readings.Show([
            new("Session", "Sharing"), new("Phone", "Galaxy A32"), new("Transport", "Wi-Fi, ready on port 8765"), new("Address", Addresses[0]),
            new("Source", Sources[0].Name), new("Phone output", "Phone speaker"), new("Phone volume", "65%"),
            new("Sent, dropped before sending", "42 s, 0 ms"), new("Buffer on the phone", "48 ms"), new("Phone output delay, estimate", "40 ms"),
            new("Lost, gaps, skipped", "0, 0, 0 ms"), new("Round trip", "9 ms"), new("Clock correction", "12 ppm"),
        ]);
        Speaker("Diagnostics", Sharing, Dialogs.Diagnostics(readings, Nothing, Nothing), music);
        Speaker("Long name", Sharing with { Phone = "The very long name of somebody\u2019s telephone", Source = "Loudspeakers of a very long name (Realtek High Definition Audio)" }, level: music);
        Main("Speaker, Microphone mode without a cable", Paired with { Output = null, CableInstalled = false });

        void Main(string name, MainFacts facts)
        {
            window.View.Show(facts);
            window.ShowState(facts.IconName);
            wait(10);
            save(name);
        }
    }
}
