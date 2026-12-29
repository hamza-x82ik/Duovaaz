using System.Diagnostics;
using System.Net.Security;
using PocketMic.Core.Protocol;

namespace PocketMic.Core.Server;

/// <summary>
/// One accepted phone connection. This part is the same for both modes: it reads messages,
/// answers pings, measures the round trip and notices when the phone silently disappears.
/// </summary>
internal abstract class Connection(SslStream tls, string deviceId, string deviceName, TransportKind kind) : IDisposable
{
    private readonly SemaphoreSlim _writeLock = new(1);
    private readonly CancellationTokenSource _closing = new();
    private long _lastReceived = Stopwatch.GetTimestamp();
    private long _pingSentAt;
    private double _roundTripMs;

    protected SslStream Tls => tls;
    public string DeviceId => deviceId;
    public string DeviceName => deviceName;
    public TransportKind Transport => kind;
    public DateTimeOffset ConnectedAt { get; } = DateTimeOffset.Now;
    public double RoundTripMs => Volatile.Read(ref _roundTripMs);

    /// <summary>Cancelled when the connection has to end.</summary>
    public CancellationToken Closing => _closing.Token;
    public string CloseReason { get; private set; } = "connection lost";

    /// <summary>Handles a message of this mode. Throws <see cref="ProtocolException"/> for any other.</summary>
    protected abstract void Receive(Frame frame);

    /// <summary>Runs beside the reading until the connection ends.</summary>
    protected virtual Task SendLoopAsync(CancellationToken ct) => Task.CompletedTask;

    /// <summary>Reads until the connection ends and returns the reason.</summary>
    public virtual async Task<string> RunAsync(FrameReader reader, CancellationToken ct)
    {
        using var linked = CancellationTokenSource.CreateLinkedTokenSource(ct, _closing.Token);
        var watchdog = WatchAsync(linked.Token);
        var sending = SendLoopAsync(linked.Token);
        try
        {
            while (await reader.ReadAsync(linked.Token).ConfigureAwait(false) is { } frame)
            {
                Volatile.Write(ref _lastReceived, Stopwatch.GetTimestamp());
                switch (frame.Type)
                {
                    case MessageType.Ping:
                        var ping = MessageJson.Decode(frame, MessageJson.Default.PingMessage);
                        if (ping.Reply)
                            await SendPingAsync(ping.Id, false, linked.Token).ConfigureAwait(false);
                        else if (ping.Id == Volatile.Read(ref _pingSentAt))
                            Volatile.Write(ref _roundTripMs, Stopwatch.GetElapsedTime(ping.Id).TotalMilliseconds);
                        break;
                    case MessageType.Stop:
                        return "stopped on the phone";
                    case MessageType.Error:
                        return "the phone reported an error";
                    default:
                        Receive(frame);
                        break;
                }
            }
            return CloseReason;
        }
        finally
        {
            await linked.CancelAsync().ConfigureAwait(false);
            await watchdog.ConfigureAwait(false);
            await sending.ConfigureAwait(false);
        }
    }

    /// <summary>Measures the round trip and notices when the phone silently disappears.</summary>
    private async Task WatchAsync(CancellationToken ct)
    {
        try
        {
            for (int tick = 0; ; tick++)
            {
                await Task.Delay(500, ct).ConfigureAwait(false);
                if (Stopwatch.GetElapsedTime(Volatile.Read(ref _lastReceived)) > ReceiverServer.LinkTimeout)
                {
                    Abort("nothing received for 6 seconds");
                    return;
                }
                if (tick % 4 != 0) continue;
                // The id is the send time, so the answer alone gives the round trip.
                long now = Stopwatch.GetTimestamp();
                Volatile.Write(ref _pingSentAt, now);
                await SendPingAsync(now, true, ct).ConfigureAwait(false);
            }
        }
        catch (Exception e) when (IsClosed(e)) { }
    }

    /// <summary>The ways in which a connection that is ending can fail.</summary>
    protected static bool IsClosed(Exception e) =>
        e is OperationCanceledException or IOException or ObjectDisposedException or InvalidOperationException;

    private Task SendPingAsync(long id, bool reply, CancellationToken ct) =>
        SendAsync(MessageJson.Encode(MessageType.Ping, new PingMessage(id, reply), MessageJson.Default.PingMessage), ct);

    public virtual async Task SendAsync(byte[] frame, CancellationToken ct)
    {
        await _writeLock.WaitAsync(ct).ConfigureAwait(false);
        try { await tls.WriteAsync(frame, ct).ConfigureAwait(false); }
        finally { _writeLock.Release(); }
    }

    public void RequestStop(string reason) => _ = Task.Run(async () =>
    {
        try
        {
            using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(1));
            await SendAsync(MessageJson.Encode(MessageType.Stop, new StopMessage(reason),
                MessageJson.Default.StopMessage), timeout.Token).ConfigureAwait(false);
            await Task.Delay(200).ConfigureAwait(false);
        }
        catch (Exception e) when (IsClosed(e)) { }
        Abort(reason);
    });

    public virtual void Abort(string reason)
    {
        CloseReason = reason;
        try { _closing.Cancel(); }
        catch (ObjectDisposedException) { }
    }

    public void Dispose() => _closing.Dispose();
}
