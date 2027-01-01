using System.Buffers.Binary;
using PocketMic.Core.Audio;
using Xunit;

namespace PocketMic.Tests;

/// <summary>
/// Plays ten minutes of the phone's microphone over simulated networks, without a clock. TCP keeps the
/// order, so a pause holds back everything behind it and then delivers it at once.
/// tests/audio/README.md explains the patterns. The phone tests (NetworkTest.kt) use the same ones.
/// </summary>
public class NetworkTests
{
    private const int Seconds = 600;

    private readonly record struct Result(long Gaps, int SilentMs, double LostMs, double DelayMs, double TargetMs);

    /// <summary>Measured on a real laptop while Windows searched for other networks: eight pauses, 0.4 s apart.</summary>
    private static readonly int[] Search = [104, 73, 103, 86, 98, 81, 61, 106];

    private static List<(int At, int Length)> Every(int seconds)
    {
        var pauses = new List<(int, int)>();
        for (int s = 10; s < Seconds; s += seconds)
            for (int i = 0; i < Search.Length; i++) pauses.Add((s * 1000 + i * 400, Search[i]));
        return pauses;
    }

    private static List<(int At, int Length)> Weak()
    {
        var pauses = new List<(int, int)>();
        var random = new Random(7);
        for (int at = 5000; at < Seconds * 1000; at += 3000 + random.Next(12000)) pauses.Add((at, 60 + random.Next(130)));
        return pauses;
    }

    private static Result Play(List<(int At, int Length)> pauses, JitterOptions options)
    {
        var random = new Random(5);
        var buffer = new JitterBuffer(48000, options);
        var pipeline = new PlaybackPipeline();
        pipeline.Attach(buffer);
        var pcm = new byte[960];
        for (int i = 0; i < 480; i++) BinaryPrimitives.WriteInt16LittleEndian(pcm.AsSpan(i * 2), 8000);
        var block = new float[480];
        int next = 0, last = 0, silent = 0;
        double depth = 0;
        int Arrival(int n)
        {
            int at = n * 10 + 3 + random.Next(10);
            foreach (var (start, length) in pauses) if (at >= start && at < start + length) at = start + length;
            return last = Math.Max(last, at);
        }
        int due = Arrival(0);
        for (int tick = 0; tick < Seconds * 100; tick++)
        {
            while (due <= tick * 10)
            {
                buffer.Write(pcm);
                due = Arrival(++next);
            }
            pipeline.Read(block);
            if (tick > 10 && block.All(v => Math.Abs(v) < 0.01f)) silent += 10;
            depth += buffer.Stats.DepthMs;
        }
        var s = buffer.Stats;
        return new Result(s.Underflows, silent, s.DroppedSamples / 48.0, depth / (Seconds * 100), s.TargetMs);
    }

    /// <summary>Not a test. It fails on purpose, so that the numbers of the old code appear in the log.</summary>
    [Fact]
    public void Numbers_of_the_old_code() => Assert.Fail(string.Join("\n", new[]
    {
        $"NUMBERS good: {Play([], JitterOptions.WiFi)}", $"NUMBERS search 60: {Play(Every(60), JitterOptions.WiFi)}",
        $"NUMBERS search 120: {Play(Every(120), JitterOptions.WiFi)}", $"NUMBERS weak: {Play(Weak(), JitterOptions.WiFi)}",
    }));
}
