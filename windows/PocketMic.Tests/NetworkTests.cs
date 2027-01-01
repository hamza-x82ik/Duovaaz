using System.Buffers.Binary;
using PocketMic.Core.Audio;
using Xunit;

namespace PocketMic.Tests;

/// <summary>
/// Plays ten minutes of the phone's microphone over simulated networks, without a clock. TCP keeps the
/// order, so a pause holds back everything behind it and then delivers it at once.
/// tests/audio/README.md explains the patterns. The phone tests (NetworkTest.kt) use the same ones.
/// </summary>
public class NetworkTests(ITestOutputHelper log)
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

    private static Result Play(List<(int At, int Length)> pauses, JitterOptions options, int seconds = Seconds)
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
        for (int tick = 0; tick < seconds * 100; tick++)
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
        return new Result(s.Underflows, silent, s.DroppedSamples / 48.0, depth / (seconds * 100), s.TargetMs);
    }

    [Fact]
    public void A_good_network_keeps_the_short_delay()
    {
        var result = Play([], JitterOptions.LearningWiFi);
        Assert.Equal(0, result.Gaps);
        Assert.Equal(0, result.LostMs);
        Assert.Equal(40, result.TargetMs, 1);
        Assert.InRange(result.DelayMs, 0, 40);
    }

    [Theory]
    [InlineData(60), InlineData(120)]
    public void Pauses_that_come_back_are_heard_only_until_the_buffer_has_learned_them(int seconds)
    {
        var now = Play(Every(seconds), JitterOptions.LearningWiFi);
        log.WriteLine($"MEASURED search every {seconds} s. {now}");
        Assert.InRange(now.Gaps, 0, 4);
        Assert.InRange(now.SilentMs, 0, 120);
        Assert.Equal(0, now.LostMs);
        Assert.InRange(now.DelayMs, 0, 120);
    }

    [Fact]
    public void A_weak_network_has_few_gaps_and_a_bounded_delay()
    {
        var now = Play(Weak(), JitterOptions.LearningWiFi);
        log.WriteLine($"MEASURED weak. {now}");
        Assert.InRange(now.Gaps, 0, 12);
        Assert.InRange(now.TargetMs, 40, 200);
    }

    [Fact]
    public void A_pause_that_is_too_long_to_hide_does_not_raise_the_delay_for_nothing()
    {
        var result = Play([(60_000, 1500)], JitterOptions.LearningWiFi);
        Assert.Equal(1, result.Gaps);
        Assert.InRange(result.TargetMs, 40, 50);
    }

    [Fact]
    public void The_delay_goes_back_after_one_bad_moment()
    {
        var result = Play([(10_000, 190)], JitterOptions.LearningWiFi);
        Assert.Equal(1, result.Gaps);
        Assert.InRange(result.TargetMs, 40, 50);
    }

    /// <summary>Both programs are still warming up then. Found by the end-to-end test, which allows at most 100 ms.</summary>
    [Fact]
    public void A_hiccup_right_after_the_start_does_not_raise_the_delay_for_minutes()
    {
        var result = Play([(300, 100)], JitterOptions.LearningWiFi, seconds: 30);
        Assert.Equal(1, result.Gaps);
        Assert.InRange(result.TargetMs, 40, 50);
        Assert.InRange(result.DelayMs, 0, 60);
        log.WriteLine($"MEASURED a hiccup at the start. {result}");
    }

    [Fact]
    public void A_pause_is_blamed_on_the_right_side()
    {
        var watch = new DeliveryWatch();
        double now = 0;
        void Frames(int count, double apart) { for (int i = 0; i < count; i++) watch.Arrived(now += apart); }
        Frames(100, 10);
        Assert.Equal(new DeliveryPauses(), watch.Pauses);
        now += 110;                                            // 120 ms late, and then everything at once
        Frames(12, 0.1);
        Frames(50, 10);
        Assert.Equal(1, watch.Pauses.Network);
        Assert.InRange(watch.Pauses.LongestNetworkMs, 105, 125);
        now += 70;                                             // nothing is made up for
        Frames(50, 10);
        Assert.Equal(1, watch.Pauses.Sender);
        Assert.InRange(watch.Pauses.LongestSenderMs, 75, 85);
        watch.Restart();                                       // muted for five seconds
        now += 5000;
        Frames(50, 10);
        Assert.Equal((1, 1), (watch.Pauses.Network, watch.Pauses.Sender));
    }

    [Fact]
    public void Silence_after_Mute_is_not_mistaken_for_a_pause_of_the_network()
    {
        var buffer = new JitterBuffer(48000, JitterOptions.LearningWiFi);
        var pcm = new byte[960];
        Array.Fill(pcm, (byte)16);
        var block = new float[480];
        for (int i = 0; i < 4; i++) buffer.Write(pcm);
        for (int i = 0; i < 300; i++) { buffer.Read(block); buffer.Write(pcm); }   // after the start, where pauses are learned
        for (int i = 0; i < 6; i++) buffer.Read(block);          // runs dry, so the reserve becomes 50 ms
        buffer.SetMuted(true);
        buffer.SetMuted(false);
        for (int i = 0; i < 15; i++) buffer.Read(block);
        buffer.Write(pcm);
        Assert.Equal(50, buffer.Stats.TargetMs, 1);
        Assert.All(block, v => Assert.Equal(0, v));
    }
}
