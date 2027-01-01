namespace PocketMic.Core.Audio;

/// <summary>How often and how long no sound arrived. Only numbers, never sound.</summary>
/// <param name="Network">The network held the sound back and then brought all of it at once.</param>
/// <param name="Sender">Nothing was made up for afterwards, so the phone did not record or send.</param>
public sealed record DeliveryPauses(int Network = 0, int LongestNetworkMs = 0, int Sender = 0, int LongestSenderMs = 0);

/// <summary>
/// Finds out where a pause comes from. Every 10 ms one frame is sent. If 100 ms are missing and then
/// ten frames arrive together, the network was slow. If only one arrives, they were never sent.
/// Only the receiving thread calls it. <see cref="Pauses"/> can be read by any thread.
/// </summary>
public sealed class DeliveryWatch
{
    private const int PauseMs = 40, JudgeMs = 20;              // in 20 ms only two frames arrive normally

    private double? _last;
    private double _since;
    private int _pause, _arrived;
    private volatile DeliveryPauses _pauses = new();

    public DeliveryPauses Pauses => _pauses;

    /// <summary>The time until the next frame is not a pause, for example after Mute.</summary>
    public void Restart() => (_last, _pause) = (null, 0);

    public void Arrived(double nowMs)
    {
        int ms = (int)(nowMs - (_last ?? nowMs));
        _last = nowMs;
        if (_pause > 0 && nowMs - _since > JudgeMs) Judge();
        if (ms >= PauseMs)
        {
            if (_pause > 0) Judge();
            (_pause, _since, _arrived) = (ms, nowMs, 0);
        }
        _arrived++;
    }

    private void Judge()
    {
        var p = _pauses;
        _pauses = _arrived * 10 >= _pause / 2
            ? p with { Network = p.Network + 1, LongestNetworkMs = Math.Max(p.LongestNetworkMs, _pause) }
            : p with { Sender = p.Sender + 1, LongestSenderMs = Math.Max(p.LongestSenderMs, _pause) };
        _pause = 0;
    }
}
