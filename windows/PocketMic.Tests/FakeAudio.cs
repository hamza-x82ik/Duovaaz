using System.Collections.Concurrent;
using System.Diagnostics;
using PocketMic.Core.Audio;
using PocketMic.Core.Speaker;

namespace PocketMic.Tests;

/// <summary>Synthetic playback devices. It counts how often somebody listens to them.</summary>
internal sealed class FakeAudio : ISystemAudio
{
    public static readonly AudioDevice Speakers = new("speakers", "Speakers (Test)", "Test");
    public static readonly AudioDevice Headset = new("usb", "USB audio device", "Test");

    private int _open;
    public ConcurrentDictionary<string, bool> Present { get; } = new() { ["speakers"] = true, ["usb"] = true };
    public ConcurrentQueue<string> Opened { get; } = new();
    public int Open => Volatile.Read(ref _open);

    /// <summary>False: no program plays, so Windows delivers nothing.</summary>
    public volatile bool Playing = true;

    /// <summary>The next read fails once, like after a change of the sound format.</summary>
    public volatile bool Interrupt;
    public int Rate { get; init; } = 48000;

    public IReadOnlyList<AudioDevice> Sources() => [.. new[] { Speakers, Headset }.Where(d => Present[d.Id])];
    public string? DefaultSourceId() => Speakers.Id;
    public bool IsAvailable(string id) => Present[id];

    ILoopback ISystemAudio.Open(string id)
    {
        Opened.Enqueue(id);
        if (!Present[id]) throw new CaptureException("gone", gone: true);
        Interlocked.Increment(ref _open);
        return new Tone(this, id);
    }

    /// <summary>1020 Hz at -20 dB on the left and 510 Hz on the right, 10 ms at a time.</summary>
    private sealed class Tone(FakeAudio owner, string id) : ILoopback
    {
        private readonly Stopwatch _clock = Stopwatch.StartNew();
        private readonly float[] _packet = new float[owner.Rate / 100 * 2];
        private long _packets, _sample;

        public int SampleRate => owner.Rate;
        public void Wait(int milliseconds) => Thread.Sleep(1);

        public ReadOnlySpan<float> Read()
        {
            if (owner.Interrupt) { owner.Interrupt = false; throw new CaptureException("format changed"); }
            if (!owner.Present[id]) throw new CaptureException("removed");
            if ((_packets + 1) * 10 > _clock.ElapsedMilliseconds) return [];
            _packets++;
            if (!owner.Playing) return [];
            for (int i = 0; i < _packet.Length / 2; i++, _sample++)
            {
                _packet[i * 2] = 0.1f * MathF.Sin((float)(2 * Math.PI * (1020.0 * _sample / owner.Rate % 1)));
                _packet[i * 2 + 1] = 0.1f * MathF.Sin((float)(2 * Math.PI * (510.0 * _sample / owner.Rate % 1)));
            }
            return _packet;
        }

        public void Dispose() => Interlocked.Decrement(ref owner._open);
    }
}
