package io.github.hamzax82ik.pocketmic.core

import java.io.IOException
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.log10

/** The loudspeaker or the headphones. The app uses Android's AudioTrack, the tests a pretend one. */
interface SoundOut {
    /** Takes 10 ms, left and right in turn. Waits while the hardware still has enough. */
    @Throws(IOException::class)
    fun write(samples: ShortArray)

    /** Can be called from any thread and works at once, also for sound that was already written. */
    fun setSilent(silent: Boolean)

    /** Throws away what was written but not heard yet. */
    fun flush()

    /** How many pairs the hardware has really played. This proves that it works. */
    val playedPairs: Long

    /** Estimated delay between writing and hearing. */
    val delayMs: Int

    /** How often the hardware ran dry, because this phone was too slow. */
    val underruns: Int get() = 0

    fun close()
}

/**
 * Plays a [PlaybackBuffer] on its own thread, from the constructor until [stop].
 * After [stop] nothing more is heard, even if the thread needs a moment to end.
 */
class SoundPlayer(
    private val buffer: PlaybackBuffer,
    private val open: () -> SoundOut,
    /** What the phone's volume lets through, from 0 to 1. The level meter must show what can be heard. */
    private val gain: () -> Float,
    /** How the user wants to hear it, for the output that is in use now. */
    private val setting: () -> SoundSetting,
    private val onProof: () -> Unit,
    private val onFailure: (IOException) -> Unit,
) {
    private val filter = SpeedFilter()
    private val shaper = SoundShaper()
    private val started = System.nanoTime()
    private val lock = Any()
    private var out: SoundOut? = null
    private var silent = true                       // what the hardware was told last
    @Volatile private var stopped = false
    @Volatile private var peak = 0f
    @Volatile private var lastSound = started

    /** Milliseconds until the hardware consumed the first sound, or null. */
    @Volatile var firstSoundMs: Int? = null
        private set
    @Volatile var ppm = 0
        private set
    @Volatile var delayMs = 0
        private set
    @Volatile var underruns = 0
        private set

    /** The hardware is consuming what this player writes. */
    val isProven get() = firstSoundMs != null

    /** Nothing but silence arrived for a while. */
    val isQuiet get() = System.nanoTime() - lastSound > QUIET_NS

    private val worker = thread(name = "duovaaz-play", isDaemon = true) { run() }

    /** The gate of the buffer has changed. Silence must not wait for the playback thread. */
    fun gateChanged() = synchronized(lock) {
        if (!buffer.isOpen) silence()
    }

    /** Only while the lock is held. */
    private fun silence() {
        silent = true
        peak = 0f
        out?.setSilent(true)
    }

    fun stop() {
        stopped = true
        synchronized(lock) { silence() }
    }

    /** Waits until the hardware was given back. */
    fun join(ms: Long) = worker.join(ms)

    /** The loudest sound since the last call after the volume, from 0 to 1. */
    fun takePeak(): Float = synchronized(lock) { peak.also { peak = 0f } }

    private fun run() {
        try {
            val device = open()
            try {
                synchronized(lock) {
                    out = device
                    device.setSilent(true)
                }
                play(device)
            } finally {
                synchronized(lock) { out = null }
                device.close()
            }
        } catch (e: IOException) {
            if (!stopped) onFailure(e)
        }
    }

    private fun play(device: SoundOut) {
        val block = FloatArray(SoundFrame.PAIRS * 2)
        val samples = ShortArray(block.size)
        var seen = buffer.resets
        var error = 0.0
        var sound = setting()
        while (!stopped) {
            val before = sound
            sound = setting()
            val resets = buffer.resets
            if (resets != seen) {
                // Everything from before must disappear from here to the hardware.
                seen = resets
                filter.reset()
                shaper.reset()
                device.flush()
            } else if (sound.headphones != before.headphones) {
                // What is louder for the loudspeaker must not come out of the headphones.
                shaper.reset()
                device.flush()
            }
            buffer.depthError?.let {
                // Follow the average depth, not every small jump (about 2 s smoothing).
                error += (it - error) / 200
                filter.correction = (error / SoundFrame.RATE * 0.1).coerceIn(-MAX_CORRECTION, MAX_CORRECTION)
                ppm = (filter.correction * 1e6).toInt()
            }
            filter.read(block, buffer::read)
            val arrived = loudest(block)
            shaper.process(block, sound)
            for (i in block.indices) {
                samples[i] = (block[i] * 32767f).coerceIn(-32768f, 32767f).toInt().toShort()
            }
            // Asking Android can take a moment, so it happens before the decision below.
            val heard = loudest(block) * gain()
            // The gate may have closed while this block was made. Then it is from the muted time.
            val allowed = synchronized(lock) {
                val open = buffer.isOpen && !stopped && buffer.resets == seen
                if (open && silent) {
                    silent = false
                    device.setSilent(false)
                }
                if (open) peak = maxOf(peak, heard)
                open
            }
            if (!allowed) samples.fill(0)
            if (allowed && arrived > AUDIBLE) lastSound = System.nanoTime()
            device.write(samples)
            delayMs = device.delayMs
            underruns = device.underruns
            if (firstSoundMs == null && device.playedPairs > 0) {
                firstSoundMs = ((System.nanoTime() - started) / 1_000_000).toInt()
                onProof()
            }
        }
    }

    private fun loudest(block: FloatArray): Float {
        var result = 0f
        for (v in block) result = maxOf(result, abs(v))
        return result
    }

    companion object {
        private const val MAX_CORRECTION = 0.005            // 0.5 %, too small to hear
        private const val AUDIBLE = 0.0001f                 // -80 dB
        private const val QUIET_NS = 1_500_000_000L

        fun toDb(value: Float): Float = if (value <= 1e-5f) -100f else 20 * log10(value)
    }
}
