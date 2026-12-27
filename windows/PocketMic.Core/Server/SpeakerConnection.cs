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
    /// Sound is sent by a thread of its own. The threads that Windows shares between all tasks can
    /// be busy for longer than the 100 ms that <see cref="Outbox"/> holds, and then sound would be lost.
    /// </summary>
    protected override Task SendLoopAsync(CancellationToken ct) =>
        Task.Factory.StartNew(() => SendLoop(ct), CancellationToken.None, TaskCreationOptions.LongRunning, TaskScheduler.Default);

    private void SendLoop(CancellationToken ct)
    {
        Thread.CurrentThread.Priority = ThreadPriority.Highest;
        try
        {
            while (true) SendAsync(Out.Take(ct), ct).GetAwaiter().GetResult();
        }
        catch (Exception e) when (IsClosed(e)) { }
        // Reading has to end as well. Otherwise a half-broken connection would look healthy.
        Abort(CloseReason);
    }
}
