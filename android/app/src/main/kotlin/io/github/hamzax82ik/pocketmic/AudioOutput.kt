package io.github.hamzax82ik.pocketmic

import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioRouting
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.os.Process
import io.github.hamzax82ik.pocketmic.core.SoundFrame
import io.github.hamzax82ik.pocketmic.core.SoundOut
import java.io.IOException

/** Plays sound with Android's AudioTrack. Opened and written to by one thread, the player's. */
internal class AudioOutput private constructor(private val track: AudioTrack) : SoundOut {
    private var written = 0L                         // pairs since the last flush
    private var before = 0L                          // pairs that were played before the last flush
    @Volatile override var underruns = 0
        private set
    private var counted = 0                          // by Android, since the last flush
    private var blocks = 0
    private val timestamp = AudioTimestamp()

    @Volatile override var delayMs = 0
        private set

    // Android counts in 32 bits. That is enough for a day, and the count starts again after a flush.
    override val playedPairs get() = before + position()
    private fun position() = track.playbackHeadPosition.toLong() and 0xFFFFFFFF

    fun prefer(device: AudioDeviceInfo?) { track.setPreferredDevice(device) }

    /** Tells where Android really plays it now, or null while it does not know. */
    fun onRouted(action: (AudioDeviceInfo?) -> Unit) = track.addOnRoutingChangedListener(
        AudioRouting.OnRoutingChangedListener { routing -> action(routing.routedDevice) }, Handler(Looper.getMainLooper()),
    )

    override fun write(samples: ShortArray) {
        var done = 0
        var last = System.nanoTime()
        while (done < samples.size) {
            // Not blocking, because a blocked thread could not be ended if the hardware hangs.
            val n = track.write(samples, done, samples.size - done, AudioTrack.WRITE_NON_BLOCKING)
            if (n < 0) throw IOException("The sound output stopped working. Press Start to try again.")
            if (n > 0) {
                done += n
                last = System.nanoTime()
            } else {
                if (System.nanoTime() - last > HANGS_NS) throw IOException("The sound output does not respond. Press Start to try again.")
                Thread.sleep(2)
            }
        }
        written += samples.size / 2
        if (++blocks % 20 == 0) measure()
    }

    /** Five times per second: how long sound needs to the loudspeaker, and whether Android ran dry. */
    private fun measure() {
        val now = track.underrunCount
        // A little more room each time, until it is enough for this phone.
        if (now > counted) {
            track.setBufferSizeInFrames(track.bufferSizeInFrames + SoundFrame.PAIRS)
            underruns += now - counted
        }
        counted = now
        val waiting = if (track.getTimestamp(timestamp)) {
            val since = (System.nanoTime() - timestamp.nanoTime) * SoundFrame.RATE / 1_000_000_000
            written - timestamp.framePosition - since
        } else written - position()
        delayMs = (waiting * 1000 / SoundFrame.RATE).toInt().coerceIn(0, 2000)
    }

    override fun setSilent(silent: Boolean) {
        track.setVolume(if (silent) 0f else 1f)
    }

    override fun flush() {
        before += position()
        written = 0
        track.pause()
        track.flush()
        track.play()
        counted = track.underrunCount
    }

    override fun close() {
        try {
            track.pause()
            track.flush()
        } catch (_: IllegalStateException) {
            // Android has taken the output away already.
        }
        track.release()
    }

    companion object {
        private const val HANGS_NS = 2_000_000_000L
        private const val PAIR_BYTES = 4

        /** Runs on the player's thread. */
        fun open(device: AudioDeviceInfo?): AudioOutput {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val smallest = AudioTrack.getMinBufferSize(SoundFrame.RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
            if (smallest <= 0) throw IOException("This phone cannot play the laptop\u2019s sound format.")
            val track = try {
                AudioTrack.Builder()
                    .setAudioAttributes(ATTRIBUTES)
                    .setAudioFormat(
                        AudioFormat.Builder().setSampleRate(SoundFrame.RATE).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build(),
                    )
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    .setBufferSizeInBytes(maxOf(smallest, 100 * SoundFrame.RATE / 1000 * PAIR_BYTES))
                    .build()
            } catch (_: UnsupportedOperationException) {
                throw IOException("The sound output is not available. Is a call going on?")
            }
            if (track.state != AudioTrack.STATE_INITIALIZED) {
                track.release()
                throw IOException("The sound output is not available. Is a call going on?")
            }
            // Room for 100 ms, but only 40 ms are used as long as that is enough.
            track.setBufferSizeInFrames(40 * SoundFrame.RATE / 1000)
            track.setVolume(0f)
            track.setPreferredDevice(device)
            track.play()
            return AudioOutput(track)
        }

        val ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    }
}
