using System.Net.Security;
using PocketMic.Core.Protocol;
using PocketMic.Core.Speaker;

namespace PocketMic.Core.Server;

/// <summary>
/// A phone in Speaker mode. It only transports. What may be shared, and when, is decided in
/// <see cref="SpeakerSharing"/>.
/// </summary>
internal sealed class SpeakerConnection(SslStream tls, string deviceId, string deviceName, string? resume, SpeakerSharing sharing)
    : Connection(tls, deviceId, deviceName, TransportKind.WiFi), ISpeakerLink
{
    public Outbox Out { get; } = new();

    public override async Task<string> RunAsync(FrameReader reader, CancellationToken ct)
    {
        sharing.Connected(this, resume);
        try { return await base.RunAsync(reader, ct).ConfigureAwait(false); }
        finally { sharing.Disconnected(this); }
    }

    protected override void Receive(Frame frame) => sharing.Receive(this, frame);

    /// <summary>
    /// Everything is sent by one thread of its own, also READY and pings. The threads that Windows shares
    /// between all tasks can be busy for longer than the 100 ms that <see cref="Outbox"/> holds, and then
    /// sound would be lost. That is why nothing here may wait for one of them, not even in the middle of a write.
    /// </summary>
    public override Task SendAsync(byte[] frame, CancellationToken ct)
    {
        Out.Message(frame);
        return Task.CompletedTask;
    }

    protected override async Task SendLoopAsync(CancellationToken ct)
    {
        var sending = Task.Factory.StartNew(() => SendLoop(ct), CancellationToken.None, TaskCreationOptions.LongRunning, TaskScheduler.Default);
        // The thread ends with the connection. But a write to a phone that has vanished can wait
        // for minutes, and only closing the connection ends it.
        try { await sending.WaitAsync(ct).ConfigureAwait(false); }
        catch (OperationCanceledException) { }
        if (await Task.WhenAny(sending, Task.Delay(500, CancellationToken.None)).ConfigureAwait(false) != sending) await Tls.DisposeAsync().ConfigureAwait(false);
        await sending.ConfigureAwait(false);
    }

    private void SendLoop(CancellationToken ct)
    {
        Thread.CurrentThread.Priority = ThreadPriority.Highest;
        try
        {
            while (true) Tls.Write(Out.Take(ct));
        }
        catch (Exception e) when (IsClosed(e)) { }
        // Reading has to end as well. Otherwise a half-broken connection would look healthy.
        Abort(CloseReason);
    }
}
