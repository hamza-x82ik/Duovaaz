using System.Runtime.InteropServices;
using NAudio.CoreAudioApi;
using NAudio.Wave;
using PocketMic.Core.Audio;

namespace PocketMic.Core.Speaker;

/// <summary>The playback device cannot be captured. The text is for the user.</summary>
/// <param name="gone">The device was removed, not only interrupted.</param>
public sealed class CaptureException(string message, bool gone = false) : Exception(message)
{
    public bool Gone => gone;
}

/// <summary>One open recording of what a playback device plays.</summary>
public interface ILoopback : IDisposable
{
    int SampleRate { get; }

    /// <summary>Waits until there may be sound, but not longer than this.</summary>
    void Wait(int milliseconds);

    /// <summary>Returns the next piece as left and right in turn, or nothing if there is no sound now.</summary>
    /// <exception cref="CaptureException">The device is gone or its format changed.</exception>
    ReadOnlySpan<float> Read();
}

/// <summary>The playback devices of this computer. Tests replace it with synthetic sound.</summary>
public interface ISystemAudio
{
    IReadOnlyList<AudioDevice> Sources();

    /// <summary>What Windows plays into at the moment. Only a suggestion for the user.</summary>
    string? DefaultSourceId();

    bool IsAvailable(string id);

    /// <summary>Starts recording. Only allowed after the user agreed to share this device.</summary>
    /// <exception cref="CaptureException">The device cannot be recorded.</exception>
    ILoopback Open(string id);
}

/// <summary>
/// Records what a playback device plays, with the loopback function of Windows. It needs no
/// driver, changes no setting, and everybody still hears the sound on the laptop.
/// </summary>
public sealed class WindowsAudio : ISystemAudio
{
    public IReadOnlyList<AudioDevice> Sources() => AudioDevices.Playback();

    public string? DefaultSourceId()
    {
        try
        {
            using var enumerator = new MMDeviceEnumerator();
            if (!enumerator.TryGetDefaultAudioEndpoint(DataFlow.Render, Role.Multimedia, out var device)) return null;
            using (device) return device!.ID;
        }
        catch (COMException) { return null; }
    }

    public bool IsAvailable(string id)
    {
        try
        {
            using var enumerator = new MMDeviceEnumerator();
            using var device = enumerator.GetDevice(id);
            return device.State == DeviceState.Active;
        }
        catch (Exception e) when (e is COMException or ArgumentException or InvalidCastException) { return false; }
    }

    public ILoopback Open(string id)
    {
        if (!IsAvailable(id)) throw new CaptureException("The selected output is disconnected or disabled.", gone: true);
        try { return new Loopback(id); }
        catch (Exception e) when (e is COMException or ArgumentException or InvalidOperationException or InvalidCastException or NotSupportedException)
        {
            throw Describe(e);
        }
    }

    private static CaptureException Describe(Exception e) => (uint)e.HResult switch
    {
        0x88890004 => new("The selected output was removed or its format changed."),
        0x8889000A => new("Another program is using this output exclusively, so its sound cannot be shared."),
        0x88890008 => new("The sound format of this output is not supported."),
        0x88890010 => new("The Windows audio service is not running."),
        0x80070490 => new("The selected output no longer exists.", gone: true),
        _ => new(e is NotSupportedException ? e.Message : $"The sound of this output cannot be shared (0x{e.HResult:X8})."),
    };

    private sealed class Loopback : ILoopback
    {
        private const long BufferTime = 200 * 10_000;          // 200 ms, in units of 100 ns

        private readonly MMDevice _device;
        private readonly AudioClient _client;
        private readonly AudioCaptureClient _capture;
        private readonly AutoResetEvent _ready = new(false);
        private readonly SampleFormat _format;
        private float[] _pairs = new float[4096];

        public Loopback(string id)
        {
            using var enumerator = new MMDeviceEnumerator();
            _device = enumerator.GetDevice(id);
            try
            {
                _client = _device.CreateAudioClient();
                var mix = _client.MixFormat;
                _format = SampleFormat.From(mix);
                SampleRate = mix.SampleRate;
                _client.Initialize(AudioClientShareMode.Shared,
                    AudioClientStreamFlags.Loopback | AudioClientStreamFlags.EventCallback, BufferTime, 0, mix, Guid.Empty);
                _client.SetEventHandle(_ready.SafeWaitHandle.DangerousGetHandle());
                _capture = _client.AudioCaptureClient;
                _client.Start();
            }
            catch
            {
                Dispose();
                throw;
            }
        }

        public int SampleRate { get; }

        public void Wait(int milliseconds) => _ready.WaitOne(milliseconds);

        public ReadOnlySpan<float> Read()
        {
            try
            {
                if (_capture.GetNextPacketSize() == 0) return [];
                using var packet = _capture.GetBufferLease(_format.BytesPerFrame);
                int length = packet.FrameCount * 2;
                if (_pairs.Length < length) _pairs = new float[length];
                var pairs = _pairs.AsSpan(0, length);
                if (packet.Flags.HasFlag(AudioClientBufferFlags.Silent)) pairs.Clear();
                else _format.ToPairs(packet.Buffer, pairs);
                return pairs;
            }
            catch (COMException e) { throw Describe(e); }
        }

        public void Dispose()
        {
            try { _client?.Stop(); }
            catch (COMException) { }                            // the device is already gone
            _capture?.Dispose();
            _client?.Dispose();
            _device.Dispose();
            _ready.Dispose();
        }
    }
}

/// <summary>Turns the samples of any usual sound device into left and right.</summary>
public sealed class SampleFormat
{
    private enum Kind { Float32, Int16, Int24, Int32 }

    private static readonly Guid FloatFormat = new("00000003-0000-0010-8000-00aa00389b71");
    private static readonly Guid IntegerFormat = new("00000001-0000-0010-8000-00aa00389b71");

    private readonly Kind _kind;
    private readonly int _channels, _sampleBytes;
    private readonly float[] _left, _right;                     // how much of each channel goes to each side

    private SampleFormat(Kind kind, int channels, int mask)
    {
        (_kind, _channels) = (kind, channels);
        _sampleBytes = kind switch { Kind.Int16 => 2, Kind.Int24 => 3, _ => 4 };
        (_left, _right) = Mix(channels, mask);
    }

    public int BytesPerFrame => _channels * _sampleBytes;

    /// <exception cref="NotSupportedException">The format is unknown. Guessing could produce loud noise.</exception>
    public static SampleFormat From(WaveFormat format)
    {
        var extensible = format as WaveFormatExtensible;
        bool isFloat = format.Encoding == WaveFormatEncoding.IeeeFloat || extensible?.SubFormat == FloatFormat;
        bool isInteger = format.Encoding == WaveFormatEncoding.Pcm || extensible?.SubFormat == IntegerFormat;
        Kind? kind = (isFloat, isInteger, format.BitsPerSample) switch
        {
            (true, _, 32) => Kind.Float32,
            (_, true, 16) => Kind.Int16,
            (_, true, 24) => Kind.Int24,
            (_, true, 32) => Kind.Int32,
            _ => null,
        };
        if (kind is null || format.Channels is < 1 or > 8 || format.SampleRate is < 8000 or > 384000
            || format.BlockAlign != format.Channels * format.BitsPerSample / 8)
            throw new NotSupportedException("The sound format of this output is not supported.");
        return new SampleFormat(kind.Value, format.Channels, (int)(extensible?.ChannelMask ?? 0));
    }

    /// <summary>The usual way to fold surround sound into two channels. The bass channel is left out.</summary>
    private static (float[] Left, float[] Right) Mix(int channels, int mask)
    {
        var left = new float[channels];
        var right = new float[channels];
        if (channels == 1) return ([1], [1]);
        // Bits of the Windows channel mask: 1 left, 2 right, 4 center, 8 bass, then backs and sides.
        const int Lefts = 0x1 | 0x10 | 0x40 | 0x200, Rights = 0x2 | 0x20 | 0x80 | 0x400, Fronts = 0x1 | 0x2;
        if (int.PopCount(mask) != channels) mask = channels switch { 2 => 0x3, 4 => 0x33, 6 => 0x3F, 8 => 0x63F, _ => 0x3 };
        const float Half = 0.7071f;
        for (int channel = 0, bit = 1; channel < channels; bit <<= 1)
        {
            if (bit > mask) break;
            if ((mask & bit) == 0) continue;
            float share = (bit & Fronts) != 0 ? 1 : Half;
            if ((bit & Lefts) != 0) left[channel] = share;
            else if ((bit & Rights) != 0) right[channel] = share;
            else if (bit is 0x4 or 0x100) left[channel] = right[channel] = Half;
            channel++;
        }
        return (left, right);
    }

    public void ToPairs(ReadOnlySpan<byte> data, Span<float> pairs)
    {
        for (int frame = 0, at = 0; frame < pairs.Length / 2; frame++)
        {
            float left = 0, right = 0;
            for (int channel = 0; channel < _channels; channel++, at += _sampleBytes)
            {
                float value = Sample(data[at..]);
                left += value * _left[channel];
                right += value * _right[channel];
            }
            pairs[frame * 2] = left;
            pairs[frame * 2 + 1] = right;
        }
    }

    private float Sample(ReadOnlySpan<byte> data) => _kind switch
    {
        Kind.Float32 => MemoryMarshal.Read<float>(data) is var v && float.IsFinite(v) ? v : 0,
        Kind.Int16 => MemoryMarshal.Read<short>(data) / 32768f,
        Kind.Int24 => ((data[0] << 8 | data[1] << 16 | data[2] << 24) >> 8) / 8388608f,
        _ => MemoryMarshal.Read<int>(data) / 2147483648f,
    };
}
