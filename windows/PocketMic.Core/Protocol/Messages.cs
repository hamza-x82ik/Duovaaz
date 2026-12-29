using System.Text.Json;
using System.Text.Json.Serialization;
using System.Text.Json.Serialization.Metadata;

namespace PocketMic.Core.Protocol;

// These records are the JSON messages from protocol/v1.md, sections 3 and 6.

public sealed record AuthInfo(string Kind, string Value)
{
    /// <summary>Hides the secret if a message is ever printed.</summary>
    public override string ToString() => $"AuthInfo {{ Kind = {Kind} }}";
}

public sealed record HelloMessage(
    int Version, string DeviceId, string DeviceName, AuthInfo Auth,
    string Codec, int SampleRate, int Channels, int FrameMs, bool Muted)
{
    /// <summary>"speaker" in version 2. Version 1 is always the microphone.</summary>
    [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] public string? Mode { get; init; }

    /// <summary>Version 2: the session that was interrupted.</summary>
    [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] public string? Resume { get; init; }
}

public sealed record ReadyMessage(
    int Version, string ReceiverName, string Codec, int SampleRate, int Channels, int FrameMs,
    [property: JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] string? Credential)
{
    public override string ToString() => $"ReadyMessage {{ ReceiverName = {ReceiverName} }}";
}

public sealed record MuteMessage(bool Muted);
public sealed record StopMessage(string? Reason);
public sealed record PingMessage(long Id, bool Reply);
public sealed record ErrorMessage(string Code, string Message, bool Retry);

// Speaker mode, protocol/v2.md.

public sealed record SpeakerReadyMessage(int Version, string Mode, string ReceiverName);

/// <summary>ASK and ACCEPT.</summary>
public sealed record SessionMessage(string Session);
public sealed record StartMessage(string Session, uint Stream, string Codec, int SampleRate, int Channels, int FrameMs);
public sealed record MarkMessage(string Session, long Mark);

/// <summary>HOLD and END.</summary>
public sealed record ReasonMessage(string Session, string Reason);

/// <summary>What the phone does with the sound. The numbers are only for the diagnostics.</summary>
public sealed record ReportMessage(
    string Session, string State, bool Muted, string Output, int Volume,
    double BufferMs, double OutputMs, double FirstSoundMs, long Lost, long Underflows, double DroppedMs, double Ppm)
{
    /// <summary>The phone's hardware consumes sound, also if it is silent or muted.</summary>
    [JsonIgnore] public bool IsPlaying => State is "playing" or "quiet" or "muted";

    /// <summary>The phone cannot play now. Nothing may be captured meanwhile.</summary>
    [JsonIgnore] public bool IsPaused => State is "call" or "focus" or "no_output";
}

[JsonSourceGenerationOptions(PropertyNamingPolicy = JsonKnownNamingPolicy.CamelCase)]
[JsonSerializable(typeof(HelloMessage))]
[JsonSerializable(typeof(ReadyMessage))]
[JsonSerializable(typeof(MuteMessage))]
[JsonSerializable(typeof(StopMessage))]
[JsonSerializable(typeof(PingMessage))]
[JsonSerializable(typeof(ErrorMessage))]
[JsonSerializable(typeof(SpeakerReadyMessage))]
[JsonSerializable(typeof(SessionMessage))]
[JsonSerializable(typeof(StartMessage))]
[JsonSerializable(typeof(MarkMessage))]
[JsonSerializable(typeof(ReasonMessage))]
[JsonSerializable(typeof(ReportMessage))]
public sealed partial class MessageJson : JsonSerializerContext
{
    public static byte[] Encode<T>(MessageType type, T message, JsonTypeInfo<T> info) =>
        FrameWriter.Encode(type, JsonSerializer.SerializeToUtf8Bytes(message, info));

    public static T Decode<T>(Frame frame, JsonTypeInfo<T> info) where T : class
    {
        try
        {
            return JsonSerializer.Deserialize(frame.Payload.Span, info)
                ?? throw new ProtocolException($"{frame.Type} message is empty.");
        }
        catch (JsonException)
        {
            // The JSON error text can quote the message, so it is not passed on.
            throw new ProtocolException($"{frame.Type} message is not valid JSON.");
        }
    }
}

/// <summary>The audio format agreed in HELLO and READY.</summary>
public readonly record struct AudioFormat(int SampleRate)
{
    public const int FrameMs = 10;
    public int SamplesPerFrame => SampleRate / 100;

    public static AudioFormat? FromHello(HelloMessage hello) =>
        hello is { Codec: "pcm16", Channels: 1, FrameMs: FrameMs, SampleRate: 48000 or 44100 or 16000 }
            ? new AudioFormat(hello.SampleRate)
            : null;
}
