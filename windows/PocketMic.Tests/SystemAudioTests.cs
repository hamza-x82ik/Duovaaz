using System.Diagnostics;
using System.Runtime.InteropServices;
using NAudio.Wave;
using PocketMic.Core.Audio;
using PocketMic.Core.Speaker;
using Xunit;

namespace PocketMic.Tests;

/// <summary>From the sound of any device to the frames for the phone. No real device is opened.</summary>
public class SystemAudioTests
{
    private static float[] Convert<T>(WaveFormat format, params T[] samples) where T : struct
    {
        var converter = SampleFormat.From(format);
        var bytes = MemoryMarshal.AsBytes(samples.AsSpan());
        var pairs = new float[bytes.Length / converter.BytesPerFrame * 2];
        converter.ToPairs(bytes, pairs);
        return pairs;
    }

    [Fact]
    public void Usual_formats_become_left_and_right()
    {
        Assert.Equal([0.5f, -0.25f], Convert(WaveFormat.CreateIeeeFloatWaveFormat(48000, 2), 0.5f, -0.25f));
        Assert.Equal([0.5f, -0.25f], Convert(new WaveFormat(44100, 16, 2), (short)16384, (short)-8192));
        Assert.Equal([0.5f, -0.25f], Convert(new WaveFormat(96000, 32, 2), 1 << 30, -(1 << 29)));
        Assert.Equal([0.5f, -0.25f], Convert(new WaveFormat(48000, 24, 2), (byte)0, (byte)0, (byte)0x40, (byte)0, (byte)0, (byte)0xE0));
        Assert.Equal([0.5f, 0.5f], Convert(WaveFormat.CreateIeeeFloatWaveFormat(48000, 1), 0.5f));
        Assert.Equal([0f, 0f], Convert(WaveFormat.CreateIeeeFloatWaveFormat(48000, 2), float.NaN, float.PositiveInfinity));
    }

    [Fact]
    public void Surround_sound_keeps_its_sides_and_leaves_out_the_bass()
    {
        // left, right, center, bass, back left, back right
        var format = new WaveFormatExtensible(48000, 32, 6, true, 32, 0x3F);
        float half = 0.7071f;
        Assert.Equal([1f, 0f], Convert(format, 1f, 0, 0, 0, 0, 0));
        Assert.Equal([0f, 1f], Convert(format, 0f, 1, 0, 0, 0, 0));
        Assert.Equal([half, half], Convert(format, 0f, 0, 1, 0, 0, 0));
        Assert.Equal([0f, 0f], Convert(format, 0f, 0, 0, 1, 0, 0));
        Assert.Equal([half, 0f], Convert(format, 0f, 0, 0, 0, 1, 0));
        Assert.Equal([0f, half], Convert(format, 0f, 0, 0, 0, 0, 1));
        // 7.1 with side speakers, the usual home theater layout
        var home = new WaveFormatExtensible(48000, 32, 8, true, 32, 0x63F);
        Assert.Equal([half, 0f], Convert(home, 0f, 0, 0, 0, 0, 0, 1, 0));
        Assert.Equal([0f, half], Convert(home, 0f, 0, 0, 0, 0, 0, 0, 1));
    }

    [Fact]
    public void Unknown_formats_are_refused_instead_of_guessed()
    {
        Assert.Throws<NotSupportedException>(() => SampleFormat.From(new WaveFormat(48000, 8, 2)));
        Assert.Throws<NotSupportedException>(() => SampleFormat.From(new WaveFormat(48000, 16, 12)));
        Assert.Throws<NotSupportedException>(() => SampleFormat.From(new WaveFormat(4000, 16, 2)));
    }

    private static (float[] Left, float[] Right) Run(int rate, float level, float amplitude, out FrameMaker maker)
    {
        var frames = new List<short[]>();
        maker = new FrameMaker(rate, () => level, frames.Add);
        var random = new Random(1);
        for (long sample = 0; sample < rate;)
        {
            var part = new float[random.Next(1, 700) * 2];     // Windows delivers pieces of any size
            for (int i = 0; i < part.Length / 2; i++, sample++)
            {
                part[i * 2] = amplitude * (float)Math.Sin(2 * Math.PI * 1020 * sample / rate);
                part[i * 2 + 1] = amplitude * (float)Math.Sin(2 * Math.PI * 510 * sample / rate);
            }
            maker.Add(part);
        }
        Assert.InRange(frames.Count, 98, 101);
        var all = frames.Skip(5).SelectMany(f => f).Select(v => v / 32768f).ToArray();
        return (all.Where((_, i) => i % 2 == 0).ToArray(), all.Where((_, i) => i % 2 == 1).ToArray());
    }

    [Theory]
    [InlineData(48000), InlineData(44100), InlineData(96000), InlineData(192000), InlineData(16000)]
    public void Tone_stays_clean_and_on_its_side_at_every_sample_rate(int rate)
    {
        var (left, right) = Run(rate, 1, 0.1f, out _);
        Assert.True(ToneAnalyzer.Purity(left, 1020, 48000) > 0.999, "left is not clean");
        Assert.True(ToneAnalyzer.Purity(right, 510, 48000) > 0.999, "right is not clean");
        Assert.InRange(AudioLevel.ToDb((float)ToneAnalyzer.Level(left, 1020, 48000)), -20.1, -19.9);
    }

    [Fact]
    public void Send_level_changes_only_what_is_sent()
    {
        var (left, _) = Run(48000, 0.5f, 0.2f, out var maker);
        Assert.InRange(left.Max(), 0.099f, 0.101f);
        var (source, sent) = maker.TakeLevels();
        Assert.InRange(source.Peak, 0.199f, 0.201f);
        Assert.InRange(sent.Peak, 0.099f, 0.101f);
        Assert.Equal(0, maker.TakeLevels().Source.Peak);

        var (silent, _) = Run(48000, 0, 0.2f, out _);
        Assert.Equal(0, silent.Max(Math.Abs));
        var (loud, _) = Run(48000, 1, 3f, out _);
        Assert.InRange(loud.Max(Math.Abs), 0.9f, 1f);          // bent, never wrapped around
    }

    private static async Task Until(Func<bool> condition)
    {
        for (int i = 0; i < 500 && !condition(); i++) await Task.Delay(10);
        Assert.True(condition(), "timed out");
    }

    [Fact]
    public async Task A_quiet_laptop_sends_silence_at_the_normal_speed_and_then_the_sound_again()
    {
        var audio = new FakeAudio { Playing = false };
        var frames = new List<short[]>();
        var clock = Stopwatch.StartNew();
        var capture = new SoundCapture(audio, "speakers", () => 1, (_, f) => { lock (frames) frames.Add(f); }, (_, _) => { });
        await Task.Delay(2000, TestContext.Current.CancellationToken);
        lock (frames)
        {
            // One frame for every 10 ms that really passed. A busy machine can wake this test later than
            // asked. Fewer frames are fine if the machine paused, but there is never more sound than time.
            double time = clock.Elapsed.TotalMilliseconds / 10;
            Assert.InRange(frames.Count, time - 50, time + 1);
            Assert.All(frames, f => Assert.All(f, v => Assert.Equal(0, v)));
        }
        audio.Playing = true;
        await Until(() => { lock (frames) return frames[^1].Max() > 3000; });
        Assert.InRange(capture.TakeLevels().Source.Peak, 0.09f, 0.11f);
        capture.Stop();
        await capture.Released.WaitAsync(TimeSpan.FromSeconds(2), TestContext.Current.CancellationToken);
        Assert.Equal(0, audio.Open);
    }

    /// <summary>Like clicks and messages: short sounds with pauses. 10 ms too much for each pause would soon be a long delay.</summary>
    [Fact]
    public async Task Many_pauses_do_not_add_up_to_a_delay()
    {
        var audio = new FakeAudio { Playing = false };
        int frames = 0;
        var clock = Stopwatch.StartNew();
        var capture = new SoundCapture(audio, "speakers", () => 1, (_, _) => Interlocked.Increment(ref frames), (_, _) => { });
        for (int i = 0; i < 40; i++)
        {
            audio.Playing = i % 2 == 0;
            await Task.Delay(80, TestContext.Current.CancellationToken);
        }
        double ahead = Volatile.Read(ref frames) * 10 - clock.Elapsed.TotalMilliseconds;
        capture.Stop();
        await capture.Released.WaitAsync(TimeSpan.FromSeconds(2), TestContext.Current.CancellationToken);
        Assert.True(ahead < 40, $"{ahead:F0} ms more sound than time after 20 pauses");
    }

    [Fact]
    public async Task An_interrupted_device_is_opened_again_but_a_removed_one_is_not_replaced()
    {
        var audio = new FakeAudio();
        CaptureException? end = null;
        int frames = 0;
        var capture = new SoundCapture(audio, "speakers", () => 1, (_, _) => Interlocked.Increment(ref frames), (_, e) => end = e);
        await Until(() => Volatile.Read(ref frames) > 5);
        audio.Interrupt = true;
        await Until(() => audio.Opened.Count == 2);
        int before = Volatile.Read(ref frames);
        await Until(() => Volatile.Read(ref frames) > before + 5);
        Assert.Null(end);

        audio.Present["speakers"] = false;
        await Until(() => end is not null);
        await capture.Released.WaitAsync(TimeSpan.FromSeconds(2), TestContext.Current.CancellationToken);
        Assert.All(audio.Opened, id => Assert.Equal("speakers", id));
        Assert.Equal(0, audio.Open);
    }
}
