using System.Diagnostics;
using PocketMic.Core.Audio;

namespace PocketMic.Core.Speaker;

/// <summary>
/// Records one playback device on its own thread until <see cref="Stop"/>. If Windows interrupts
/// the recording, for example because the format changed, it opens the SAME device again. It never
/// moves to another one.
/// </summary>
internal sealed class SoundCapture
{
    /// <summary>After this long without a packet no program is playing. Windows delivers nothing then.</summary>
    internal const int QuietAfterMs = 30;

    private static readonly TimeSpan ReopenFor = TimeSpan.FromSeconds(3);

    private readonly ISystemAudio _audio;
    private readonly string _sourceId;
    private readonly Func<float> _level;
    private readonly Action<SoundCapture, short[]> _onFrame;
    private readonly Action<SoundCapture, CaptureException> _onEnd;
    private readonly TaskCompletionSource _released = new(TaskCreationOptions.RunContinuationsAsynchronously);
    private volatile bool _stop;
    private volatile FrameMaker? _maker;

    public SoundCapture(ISystemAudio audio, string sourceId, Func<float> level,
        Action<SoundCapture, short[]> onFrame, Action<SoundCapture, CaptureException> onEnd)
    {
        (_audio, _sourceId, _level, _onFrame, _onEnd) = (audio, sourceId, level, onFrame, onEnd);
        new Thread(Run) { IsBackground = true, Name = "Duovaaz system audio", Priority = ThreadPriority.Highest }.Start();
    }

    /// <summary>How long Windows needed to open the device, or null while it is not open yet.</summary>
    public double? OpenedMs { get; private set; }

    /// <summary>Completes when the device was given back.</summary>
    public Task Released => _released.Task;

    public (AudioLevel Source, AudioLevel Sent) TakeLevels() => _maker?.TakeLevels() ?? default;

    /// <summary>Does not wait. The owner ignores every frame from now on.</summary>
    public void Stop() => _stop = true;

    private void Run()
    {
        CaptureException? failure = null;
        long failedSince = 0;
        try
        {
            while (!_stop)
            {
                try
                {
                    long started = Stopwatch.GetTimestamp();
                    using var loopback = _audio.Open(_sourceId);
                    OpenedMs ??= Stopwatch.GetElapsedTime(started).TotalMilliseconds;
                    var maker = new FrameMaker(loopback.SampleRate, _level, frame => { if (!_stop) _onFrame(this, frame); });
                    _maker = maker;
                    Record(loopback, maker, () => failure = null);
                }
                catch (CaptureException e)
                {
                    // Count from the first failure. Sound in between starts the count again.
                    if (failure is null) failedSince = Stopwatch.GetTimestamp();
                    failure = e;
                    if (e.Gone || !_audio.IsAvailable(_sourceId) || Stopwatch.GetElapsedTime(failedSince) > ReopenFor) break;
                    for (int i = 0; i < 10 && !_stop; i++) Thread.Sleep(20);
                }
            }
        }
        finally
        {
            _maker = null;
            _released.SetResult();
        }
        if (!_stop) _onEnd(this, failure!);
    }

    private void Record(ILoopback loopback, FrameMaker maker, Action works)
    {
        long lastSound = Stopwatch.GetTimestamp(), checkedAt = lastSound;
        long given = 0;                                         // pairs of silence since the last sound
        // The first packet after a pause also covers its own 10 ms, for which silence was already sent. The next
        // pause gets that much less silence. Otherwise every pause would add 10 ms of delay on the phone.
        long ahead = 0;
        while (!_stop)
        {
            loopback.Wait(10);
            int read = 0;
            while (!_stop && loopback.Read() is { Length: > 0 } pairs)
            {
                maker.Add(pairs);
                read += pairs.Length / 2;
            }
            long now = Stopwatch.GetTimestamp();
            if (read > 0)
            {
                if (given > 0) ahead += given + read - (long)(Stopwatch.GetElapsedTime(lastSound, now).TotalSeconds * loopback.SampleRate);
                (lastSound, given) = (now, 0);
                works();
                continue;
            }
            // The phone must know that it is only quiet here, and its clock needs a steady stream.
            var quiet = Stopwatch.GetElapsedTime(lastSound, now);
            if (quiet.TotalMilliseconds > QuietAfterMs)
            {
                long owed = (long)(quiet.TotalSeconds * loopback.SampleRate) - given - ahead;
                if (owed <= 0) continue;
                // After sleep there is no point in making up for hours.
                given += owed;
                maker.AddSilence((int)Math.Min(owed, loopback.SampleRate / 10));
            }
            if (Stopwatch.GetElapsedTime(checkedAt, now) > TimeSpan.FromSeconds(1))
            {
                // A device that plays nothing does not always say that it is gone.
                checkedAt = now;
                if (!_audio.IsAvailable(_sourceId)) throw new CaptureException("The selected output was disconnected.", gone: true);
            }
        }
    }
}
