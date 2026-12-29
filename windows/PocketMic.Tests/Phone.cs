using System.Net;
using System.Net.Security;
using System.Net.Sockets;
using System.Security.Cryptography;
using PocketMic.Core.Protocol;
using Xunit;

namespace PocketMic.Tests;

/// <summary>A minimal phone. It pins the certificate like the real app.</summary>
internal sealed class Phone(TcpClient tcp, SslStream tls, bool blocking = false) : IAsyncDisposable
{
    private readonly FrameReader _reader = new(blocking ? new BlockingReads(tls) : tls);

    public static async Task<Phone> OpenAsync(int port, byte[] fingerprint, int receiveBuffer = 0, bool blocking = false)
    {
        var tcp = new TcpClient { NoDelay = true };
        if (receiveBuffer > 0) tcp.ReceiveBufferSize = receiveBuffer;
        await tcp.ConnectAsync(IPAddress.Loopback, port);
        var tls = new SslStream(tcp.GetStream(), false,
            (_, cert, _, _) => SHA256.HashData(cert!.GetRawCertData()).SequenceEqual(fingerprint));
        await tls.AuthenticateAsClientAsync("pocketmic");
        return new Phone(tcp, tls, blocking);
    }

    /// <summary>Accepts the messages of protocol/v2.md.</summary>
    public bool SpeakerMode { set => _reader.SpeakerMode = value; }

    /// <summary>The next frame that is not a ping. The payload is a copy.</summary>
    public async Task<Frame> Next(int timeoutMs = 5000)
    {
        using var timeout = new CancellationTokenSource(timeoutMs);
        while (await _reader.ReadAsync(timeout.Token) is { } frame)
            if (frame.Type != MessageType.Ping) return new Frame(frame.Type, frame.Payload.ToArray());
        throw new EndOfStreamException("The server closed the connection.");
    }

    public Task Send<T>(MessageType type, T message, System.Text.Json.Serialization.Metadata.JsonTypeInfo<T> info) =>
        tls.WriteAsync(MessageJson.Encode(type, message, info)).AsTask();

    public Task SendAudio(uint sequence, int samples, short value)
    {
        var pcm = new short[samples];
        Array.Fill(pcm, value);
        return tls.WriteAsync(FrameWriter.Encode(MessageType.Audio,
            AudioHeader.Encode(sequence, sequence * (ulong)samples, pcm))).AsTask();
    }

    public async Task<T> Expect<T>(MessageType type, System.Text.Json.Serialization.Metadata.JsonTypeInfo<T> info) where T : class
    {
        using var timeout = new CancellationTokenSource(5000);
        while (await _reader.ReadAsync(timeout.Token) is { } frame)
        {
            if (frame.Type == MessageType.Ping && type != MessageType.Ping) continue;
            Assert.Equal(type, frame.Type);
            return MessageJson.Decode(frame, info);
        }
        throw new EndOfStreamException("The server closed the connection.");
    }

    public async ValueTask DisposeAsync()
    {
        await tls.DisposeAsync();
        tcp.Dispose();
    }
}

/// <summary>
/// Reads on the thread that asks, and never needs one of the shared threads. A real phone keeps reading
/// too, however busy the laptop is.
/// </summary>
internal sealed class BlockingReads(Stream inner) : Stream
{
    public override ValueTask<int> ReadAsync(Memory<byte> buffer, CancellationToken cancellationToken = default) => new(inner.Read(buffer.Span));
    public override int Read(byte[] buffer, int offset, int count) => inner.Read(buffer, offset, count);
    public override bool CanRead => true;
    public override bool CanSeek => false;
    public override bool CanWrite => false;
    public override long Length => throw new NotSupportedException();
    public override long Position { get => throw new NotSupportedException(); set => throw new NotSupportedException(); }
    public override void Flush() { }
    public override long Seek(long offset, SeekOrigin origin) => throw new NotSupportedException();
    public override void SetLength(long value) => throw new NotSupportedException();
    public override void Write(byte[] buffer, int offset, int count) => throw new NotSupportedException();
}
