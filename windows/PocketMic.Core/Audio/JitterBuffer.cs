using System.Buffers.Binary;

namespace PocketMic.Core.Audio;

/// <summary>How much audio the receiver holds back to hide uneven network delivery.</summary>
public sealed record JitterOptions(int StartMs, int MaxTargetMs, int CapMs)
{
    /// <summary>Roadmap values: start with 40 ms and never queue more than 100 ms.</summary>
    public static readonly JitterOptions WiFi = new(40, 80, 100);

    /// <summary>Bluetooth delivers in larger bursts, so it gets more room.</summary>
    public static readonly JitterOptions Bluetooth = new(60, 140, 200);

    /// <summary>For real Wi-Fi. It starts with the same 40 ms, and holds back more only after pauses of that length happened.</summary>
    public static readonly JitterOptions LearningWiFi = new(40, 200, 300);
}

public readonly record struct JitterStats(
    double DepthMs, double TargetMs, long Underflows, long DroppedSamples, long PlayedSamples);

/// <summary>
/// A queue between the network thread (Write) and the audio thread (Read).
/// It waits until enough audio is stored, plays, and starts waiting again when
/// it runs dry. When too much piles up it throws away the OLDEST audio, so the
/// delay can never grow without limit.
///
/// It learns from the network. After a gap it holds back as much as would have hidden that gap. Every
/// minute it looks how much was not needed for three minutes, and gives half of that back.
/// </summary>
public sealed class JitterBuffer
{
    private const int FadeSamples = 96;        // 2 ms at 48 kHz, removes clicks
    private const int Minute = 60;
    private const int WarmUp = 2;              // seconds

    private readonly Lock _lock = new();
    private readonly float[] _ring;
    private readonly int _sampleRate;
    private readonly int _startTarget, _maxTarget, _cap;

    private int _head, _count, _target;
    private bool _playing, _muted;
    private int _fadeIn;
    private float _last;
    private long _underflows, _dropped, _played, _samplesInMinute, _samplesSinceStart;
    private bool _afterGap;                    // it ran dry, and nothing has arrived since
    private int _dry;                          // samples of silence since then
    private int _targetBefore;                 // the reserve that was not enough
    private readonly LowestOfMinutes _lowest = new();
    private volatile int _resets;

    public JitterBuffer(int sampleRate, JitterOptions options)
    {
        _sampleRate = sampleRate;
        _startTarget = _target = Samples(options.StartMs);
        _maxTarget = Samples(options.MaxTargetMs);
        _cap = Samples(options.CapMs);
        _ring = new float[_cap];
    }

    public int SampleRate => _sampleRate;
    private int Samples(int ms) => _sampleRate * ms / 1000;

    public void Write(ReadOnlySpan<byte> pcm16)
    {
        int n = pcm16.Length / 2;
        lock (_lock)
        {
            if (_muted) return;                // late frames must not leak after a mute
            LearnLocked();
            if (_count + n > _cap)
            {
                // Go back to the target in one step instead of dropping a bit every frame.
                int drop = Math.Min(_count, _count + n - _target);
                Skip(drop);
                _dropped += drop;
                _fadeIn = FadeSamples;
            }
            int tail = (_head + _count) % _ring.Length;
            for (int i = 0; i < n; i++)
            {
                _ring[tail] = BinaryPrimitives.ReadInt16LittleEndian(pcm16[(i * 2)..]) / 32768f;
                if (++tail == _ring.Length) tail = 0;
            }
            _count += n;
        }
    }

    /// <summary>Always fills the whole span. Missing audio becomes silence.</summary>
    public void Read(Span<float> output)
    {
        lock (_lock)
        {
            int i = 0;
            if (!_playing && _count >= _target && _count > 0)
            {
                _playing = true;
                _fadeIn = FadeSamples;
            }
            if (_playing)
            {
                int n = Math.Min(output.Length, _count);
                for (; i < n; i++)
                {
                    float s = _ring[_head];
                    if (++_head == _ring.Length) _head = 0;
                    if (_fadeIn > 0) s *= 1f - (float)_fadeIn-- / FadeSamples;
                    output[i] = _last = s;
                }
                _count -= n;
                _played += n;
                _samplesInMinute += n;
                _samplesSinceStart += n;
                _lowest.Add(_count);

                if (i < output.Length)
                {
                    // Ran dry. Wait for more, and hold back a little more next time.
                    _playing = false;
                    _underflows++;
                    _samplesInMinute = 0;
                    _lowest.Clear();
                    _targetBefore = _target;
                    // Right after the start both programs are still warming up. That says nothing about the network.
                    _afterGap = _samplesSinceStart > WarmUp * _sampleRate;
                    _target = Math.Min(_maxTarget, _target + Samples(10));
                }
                else if (_samplesInMinute > Minute * _sampleRate)
                {
                    _samplesInMinute = 0;
                    int unused = _lowest.EndMinute() - Samples(10);
                    if (unused > 0) _target = Math.Max(_startTarget, _target - unused / 2);
                }
            }
            if (_afterGap) _dry += output.Length - i;
            // Fade the last sample to zero instead of jumping there.
            for (; i < output.Length; i++)
            {
                _last *= 0.95f;
                if (Math.Abs(_last) < 1e-5f) _last = 0;
                output[i] = _last;
            }
        }
    }

    /// <summary>The first sound after a gap shows how long the gap was. One that is too long to hide teaches nothing.</summary>
    private void LearnLocked()
    {
        int needed = _targetBefore + _dry;
        if (_afterGap && needed <= _maxTarget) _target = Math.Max(_target, needed);
        _afterGap = false;
        _dry = 0;
    }

    /// <summary>Grows whenever everything old was discarded. The pipeline then discards its own rest.</summary>
    public int Resets => _resets;

    /// <summary>Muting discards queued speech at once. The next <see cref="Read"/> is completely silent.</summary>
    public void SetMuted(bool muted)
    {
        lock (_lock)
        {
            _muted = muted;
            if (muted) ClearLocked();
        }
    }

    public void Clear()
    {
        lock (_lock) ClearLocked();
    }

    public JitterStats Stats
    {
        get
        {
            lock (_lock)
                return new JitterStats(_count * 1000.0 / _sampleRate, _target * 1000.0 / _sampleRate,
                    _underflows, _dropped, _played);
        }
    }

    /// <summary>Queued samples minus the wanted amount, or null while not playing.</summary>
    public int? DepthError
    {
        get { lock (_lock) return _playing ? _count - _target : null; }
    }

    private void ClearLocked()
    {
        Skip(_count);
        _last = 0;                             // no soft fade here, because it would still be speech
        _resets++;
        _playing = false;
        _afterGap = false;                     // silence after Mute says nothing about the network
        _samplesInMinute = _samplesSinceStart = _dry = 0;
        _lowest.Clear();
    }

    private void Skip(int n)
    {
        _head = (_head + n) % _ring.Length;
        _count -= n;
    }
}

/// <summary>How close the buffer came to running dry in each of the last three minutes.</summary>
internal sealed class LowestOfMinutes
{
    private readonly Queue<int> _minutes = new();
    private int _now = int.MaxValue;

    public void Add(int count) => _now = Math.Min(_now, count);

    /// <summary>The lowest count of the last three minutes, or 0 as long as they are not complete.</summary>
    public int EndMinute()
    {
        if (_minutes.Count == 3) _minutes.Dequeue();
        _minutes.Enqueue(_now);
        _now = int.MaxValue;
        return _minutes.Count == 3 ? _minutes.Min() : 0;
    }

    public void Clear()
    {
        _minutes.Clear();
        _now = int.MaxValue;
    }
}
