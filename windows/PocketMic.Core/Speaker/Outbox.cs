namespace PocketMic.Core.Speaker;

/// <summary>
/// What still has to be sent to the phone. Messages always go first. Sound waits in a short queue:
/// when the network is too slow the OLDEST sound is dropped, so the delay cannot grow.
/// </summary>
public sealed class Outbox
{
    public const int MaxFrames = 10;                            // 100 ms

    private readonly Lock _lock = new();
    private readonly Queue<byte[]> _messages = new();
    private readonly LinkedList<(byte[] Data, bool IsMark)> _sound = new();
    private readonly SemaphoreSlim _signal = new(0);
    private int _frames;
    private long _dropped;

    public long Dropped => Interlocked.Read(ref _dropped);
    public int Frames { get { lock (_lock) return _frames; } }

    public void Message(byte[] data)
    {
        lock (_lock) _messages.Enqueue(data);
        _signal.Release();
    }

    public void Sound(byte[] frame)
    {
        lock (_lock)
        {
            if (_frames == MaxFrames)
            {
                for (var node = _sound.First; node is not null; node = node.Next)
                {
                    if (node.Value.IsMark) continue;            // a mark is never lost
                    _sound.Remove(node);
                    break;
                }
                _frames--;
                Interlocked.Increment(ref _dropped);
            }
            _sound.AddLast((frame, false));
            _frames++;
        }
        _signal.Release();
    }

    /// <summary>Puts a mark behind all sound that is waiting now. An older mark is not needed anymore.</summary>
    public void Mark(byte[] data)
    {
        lock (_lock)
        {
            for (var node = _sound.First; node is not null; node = node.Next)
            {
                if (!node.Value.IsMark) continue;
                _sound.Remove(node);
                break;
            }
            _sound.AddLast((data, true));
        }
        _signal.Release();
    }

    public void ClearSound()
    {
        lock (_lock)
        {
            _sound.Clear();
            _frames = 0;
        }
    }

    /// <summary>Waits for the next piece to send.</summary>
    public async Task<byte[]> TakeAsync(CancellationToken ct)
    {
        while (true)
        {
            await _signal.WaitAsync(ct).ConfigureAwait(false);
            lock (_lock)
            {
                if (_messages.TryDequeue(out var message)) return message;
                if (_sound.First is not { } first) continue;    // was dropped or cleared
                _sound.RemoveFirst();
                if (!first.Value.IsMark) _frames--;
                return first.Value.Data;
            }
        }
    }
}
