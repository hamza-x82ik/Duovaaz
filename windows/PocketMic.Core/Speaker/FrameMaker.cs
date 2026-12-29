using PocketMic.Core.Audio;

namespace PocketMic.Core.Speaker;

/// <summary>
/// Turns sound of any sample rate into the frames of protocol/v2.md: 10 ms, 48 kHz, left and
/// right. It also applies the send level and measures the sound before and after that.
/// Only the capture thread uses it, except for the levels.
/// </summary>
public sealed class FrameMaker(int inputRate, Func<float> sendLevel, Action<short[]> onFrame)
{
    public const int Rate = 48000, Pairs = Rate / 100;

    private readonly Resampler? _left = inputRate == Rate ? null : new(inputRate, Rate);
    private readonly Resampler? _right = inputRate == Rate ? null : new(inputRate, Rate);
    private readonly float[] _outLeft = new float[Pairs], _outRight = new float[Pairs];
    private readonly Lock _levels = new();
    private float[] _waiting = new float[8192];
    private int _count;                                         // pairs in _waiting
    private AudioLevel _source, _sent;

    public void Add(ReadOnlySpan<float> pairs)
    {
        Reserve(pairs.Length / 2);
        pairs.CopyTo(_waiting.AsSpan(_count * 2));
        _count += pairs.Length / 2;
        Produce();
    }

    public void AddSilence(int pairs)
    {
        Reserve(pairs);
        _waiting.AsSpan(_count * 2, pairs * 2).Clear();
        _count += pairs;
        Produce();
    }

    private void Reserve(int pairs)
    {
        if ((_count + pairs) * 2 > _waiting.Length) Array.Resize(ref _waiting, (_count + pairs) * 4);
    }

    private void Produce()
    {
        while (true)
        {
            int needed = _left?.Needed(Pairs) ?? Pairs;
            if (_count < needed) return;
            if (_left is null)
            {
                for (int i = 0; i < Pairs; i++) (_outLeft[i], _outRight[i]) = (_waiting[i * 2], _waiting[i * 2 + 1]);
            }
            else
            {
                _left.Read(_outLeft, part => Take(part, 0));
                _right!.Read(_outRight, part => Take(part, 1));
            }
            _count -= needed;
            _waiting.AsSpan(needed * 2, _count * 2).CopyTo(_waiting);
            Finish();
        }
    }

    private void Take(Span<float> part, int side)
    {
        for (int i = 0; i < part.Length; i++) part[i] = _waiting[i * 2 + side];
    }

    private void Finish()
    {
        float level = sendLevel(), sourcePeak = 0, sentPeak = 0, sourceSum = 0, sentSum = 0;
        bool clipped = false;
        var frame = new short[Pairs * 2];
        for (int i = 0; i < frame.Length; i++)
        {
            float v = i % 2 == 0 ? _outLeft[i / 2] : _outRight[i / 2];
            sourcePeak = Math.Max(sourcePeak, Math.Abs(v));
            sourceSum += v * v;
            v *= level;
            clipped |= Math.Abs(v) >= 1;
            v = PlaybackPipeline.SoftLimit(v);
            sentPeak = Math.Max(sentPeak, Math.Abs(v));
            sentSum += v * v;
            frame[i] = (short)MathF.Round(v * 32767);
        }
        lock (_levels)
        {
            _source = Louder(_source, sourcePeak, sourceSum / frame.Length, false);
            _sent = Louder(_sent, sentPeak, sentSum / frame.Length, clipped);
        }
        onFrame(frame);
    }

    private static AudioLevel Louder(AudioLevel old, float peak, float square, bool clipped) =>
        new(Math.Max(old.Peak, peak), Math.Max(old.Rms, MathF.Sqrt(square)), old.Clipped || clipped);

    /// <summary>The loudest level before and after the send level, since the last call.</summary>
    public (AudioLevel Source, AudioLevel Sent) TakeLevels()
    {
        lock (_levels)
        {
            var result = (_source, _sent);
            _source = _sent = default;
            return result;
        }
    }
}
