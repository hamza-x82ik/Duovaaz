using System.Diagnostics;
using System.Text.Json;
using PocketMic.Core.Audio;
using PocketMic.Core.Server;
using PocketMic.Core.Speaker;

namespace PocketMic.Cli;

/// <summary>
/// Playback devices that exist only in this program, for tests/e2e/speaker.mjs. They play a
/// tone of 1020 Hz on the left and 520 Hz on the right at -20 dB. Nothing of the real computer is recorded.
/// </summary>
internal sealed class TestTone(Action<string> print) : ISystemAudio
{
    private static readonly AudioDevice[] All = [new("a", "Test speakers", "Test"), new("b", "Test headset", "Test")];
    private volatile string? _unplugged;
    private volatile bool _on = true;
    private volatile int _pulses;

    /// <summary>False is like a laptop on which nothing plays: Windows delivers nothing.</summary>
    public bool On { set => _on = value; }
    public string? Unplugged { set => _unplugged = value; }

    /// <summary>Half a second of silence and half a second of sound, this often, to measure the delay.</summary>
    public int Pulses { set => _pulses = value; }

    public IReadOnlyList<AudioDevice> Sources() => [.. All.Where(d => d.Id != _unplugged)];
    public string? DefaultSourceId() => "a";
    public bool IsAvailable(string id) => id != _unplugged;

    public ILoopback Open(string id)
    {
        if (!IsAvailable(id)) throw new CaptureException("The selected output was disconnected.", gone: true);
        print("CAPTURE open " + id);
        return new Loopback(this, id, print);
    }

    private sealed class Loopback(TestTone owner, string id, Action<string> print) : ILoopback
    {
        private const int Pairs = 480;                       // 10 ms, like most devices
        private readonly long _began = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        private readonly Stopwatch _clock = Stopwatch.StartNew();
        private readonly float[] _packet = new float[Pairs * 2];
        private long _packets, _sample;
        private int _phase;

        public int SampleRate => 48000;
        public void Wait(int milliseconds) => Thread.Sleep(1);

        public ReadOnlySpan<float> Read()
        {
            if (!owner.IsAvailable(id)) throw new CaptureException("The selected output was disconnected.", gone: true);
            // A loopback delivers a packet after its sound was played.
            if ((_packets + 1) * 10 > _clock.ElapsedMilliseconds) return [];
            long played = _began + _packets * 10;
            _packets++;
            bool on = owner._on;
            if (owner._pulses > 0)
            {
                on = _phase >= 50;
                if (_phase == 50) print($"PULSE {played}");
                if (++_phase == 100) (_phase, owner._pulses) = (0, owner._pulses - 1);
            }
            if (!on) return [];
            for (int i = 0; i < Pairs; i++, _sample++)
            {
                _packet[i * 2] = 0.1f * MathF.Sin((float)(2 * Math.PI * (1020.0 * _sample / 48000 % 1)));
                _packet[i * 2 + 1] = 0.1f * MathF.Sin((float)(2 * Math.PI * (520.0 * _sample / 48000 % 1)));
            }
            return _packet;
        }

        public void Dispose() => print("CAPTURE close " + id);
    }
}

/// <summary>Stands in for the user of the laptop: the test writes one command per line.</summary>
internal static class SpeakerTest
{
    public static void Run(ReceiverHost host, TestTone tone, Action<string> print, CancellationToken ct)
    {
        host.Sharing.Changed += () => Report("SHARE");
        _ = Task.Run(async () =>
        {
            while (!ct.IsCancellationRequested)
            {
                await Task.Delay(1000, ct);
                Report("SHARE");
            }
        }, ct);
        new Thread(() =>
        {
            while (Console.ReadLine() is { } line)
            {
                string[] words = line.Split(' ');
                AudioDevice Source() => tone.Sources().First(d => d.Id == words[1]);
                switch (words[0])
                {
                    case "invite": host.Sharing.Invite(Source()); break;
                    case "approve": host.Sharing.Approve(host.Sharing.Status.Session, Source()); break;
                    case "decline": host.Sharing.Decline(host.Sharing.Status.Session); break;
                    case "stop": host.Sharing.Stop(); break;
                    case "release": host.Sharing.ReleaseSource(); break;
                    case "unplug": tone.Unplugged = words[1]; break;
                    case "tone": tone.On = words[1] == "on"; break;
                    case "pulses": tone.Pulses = int.Parse(words[1]); break;
                }
                print($"DID {line} {DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()}");
            }
        }) { IsBackground = true }.Start();

        void Report(string word)
        {
            var status = host.Sharing.Status;
            var process = Process.GetCurrentProcess();
            print($"{word} " + JsonSerializer.Serialize(new
            {
                phase = status.Phase.ToString(), phone = status.Phone, status.Ended, source = status.Source?.Id, status.Numbers,
                rttMs = host.Server.SpeakerRoundTripMs, cpuMs = Math.Round(process.TotalProcessorTime.TotalMilliseconds),
                memoryMb = Math.Round(process.WorkingSet64 / 1048576.0, 1), heapMb = Math.Round(GC.GetTotalMemory(false) / 1048576.0, 2),
                handles = process.HandleCount,
            }));
        }
    }
}
