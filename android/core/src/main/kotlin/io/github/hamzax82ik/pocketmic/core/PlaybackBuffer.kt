package io.github.hamzax82ik.pocketmic.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * How much sound the phone holds back to hide uneven delivery, in milliseconds.
 * More would only add delay, less would crackle.
 */
class BufferOptions(val startMs: Int = 50, val maxTargetMs: Int = 160, val extraMs: Int = 120) {
    companion object {
        /** For real networks. The reserve only gets this big if pauses of that length really happen. */
        val LEARNING = BufferOptions(maxTargetMs = 250)
    }
}

class BufferStats(
    val depthMs: Int, val targetMs: Int, val underflows: Long, val lostFrames: Long, val droppedMs: Int, val playedPairs: Long,
)

/**
 * The sound between the network thread ([write]) and the playback thread ([read]). It waits until
 * enough is stored, plays, and waits again when it runs dry. When too much piles up it throws
 * away the OLDEST sound, so the delay stays below [BufferOptions.maxTargetMs] + [BufferOptions.extraMs].
 *
 * It learns from the network. After a gap it holds back as much as would have hidden that gap. Every
 * minute it looks how much of the reserve was not needed for three minutes, and gives half of that back.
 *
 * It is also the gate for Mute and Stop. While the gate is closed nothing is stored, and closing
 * it removes everything. So sound from a muted time cannot be heard later. Every stream has its
 * own buffer, and frames of another stream are ignored.
 */
class PlaybackBuffer(private val stream: Long, open: Boolean, private val options: BufferOptions = BufferOptions()) {
    private val ring = FloatArray(pairs(options.maxTargetMs + options.extraMs) * 2)
    private var head = 0
    private var count = 0                       // pairs
    private var target = pairs(options.startMs)
    private var playing = false
    private var fadeIn = 0
    private var lastLeft = 0f
    private var lastRight = 0f
    private var expected = 0L
    private var underflows = 0L
    private var lost = 0L
    private var dropped = 0L
    private var played = 0L
    private var calm = 0L
    private var sinceStart = 0L
    private var afterGap = false                // it ran dry, and nothing has arrived since
    private var dry = 0                         // pairs of silence since then
    private var targetBefore = 0                // the reserve that was not enough
    private val lowest = LowestOfMinutes()

    /** Only while the gate is open, sound comes in and out. */
    @Volatile var isOpen = open
        private set
    private var ended = false

    /** Grows whenever everything old was thrown away. The player then empties the hardware as well. */
    @Volatile var resets = 0
        private set

    /** Removes everything and refuses everything until [open]. */
    @Synchronized fun close() {
        isOpen = false
        clear()
    }

    @Synchronized fun open() {
        if (!ended) isOpen = true
    }

    /** Closes for good. */
    @Synchronized fun end() {
        ended = true
        close()
    }

    @Synchronized fun write(frame: SoundFrame) {
        if (frame.stream != stream) return
        // Frames that the laptop had to leave out are also counted while the phone is muted.
        val gap = (frame.sequence - expected) and 0xFFFFFFFF
        if (gap in 1..0x7FFFFFFF) lost += gap
        expected = (frame.sequence + 1) and 0xFFFFFFFF
        if (!isOpen) return
        learn()
        val n = frame.samples.size / 2
        if (count + n > target + pairs(options.extraMs)) {
            // Back to the target in one step instead of dropping a bit every time.
            val drop = minOf(count, count + n - target)
            skip(drop)
            dropped += drop
            fadeIn = FADE
        }
        var tail = (head + count) * 2 % ring.size
        for (sample in frame.samples) {
            ring[tail] = sample / 32768f
            if (++tail == ring.size) tail = 0
        }
        count += n
    }

    /** Always fills the whole array, left and right in turn. Missing sound becomes silence. */
    @Synchronized fun read(output: FloatArray, offset: Int = 0, length: Int = output.size) {
        var i = offset
        val end = offset + length
        if (!playing && count >= target) {
            playing = true
            fadeIn = FADE
        }
        if (playing) {
            val n = minOf(length / 2, count)
            var at = head * 2
            repeat(n) {
                val gain = if (fadeIn > 0) 1f - fadeIn-- / FADE.toFloat() else 1f
                lastLeft = ring[at] * gain
                lastRight = ring[at + 1] * gain
                output[i++] = lastLeft
                output[i++] = lastRight
                at += 2
                if (at == ring.size) at = 0
            }
            skip(n)
            played += n
            calm += n
            sinceStart += n
            lowest.add(count)
            if (i < end) {
                // Ran dry. Wait for more, and hold back a little more next time.
                playing = false
                underflows++
                calm = 0
                lowest.clear()
                targetBefore = target
                // Right after the start both programs are still warming up. That says nothing about the network.
                afterGap = sinceStart > WARM_UP
                target = minOf(pairs(options.maxTargetMs), target + pairs(10))
            } else if (calm > MINUTE) {
                calm = 0
                val unused = lowest.endMinute() - pairs(10)
                if (unused > 0) target = maxOf(pairs(options.startMs), target - unused / 2)
            }
        }
        if (afterGap) dry += (end - i) / 2
        // Fade the last sample to zero instead of jumping there.
        while (i < end) {
            lastLeft = faded(lastLeft)
            lastRight = faded(lastRight)
            output[i++] = lastLeft
            output[i++] = lastRight
        }
    }

    /** The first sound after a gap shows how long the gap was. One that is too long to hide teaches nothing. */
    private fun learn() {
        val needed = targetBefore + dry
        if (afterGap && needed <= pairs(options.maxTargetMs)) target = maxOf(target, needed)
        afterGap = false
        dry = 0
    }

    /** Stored pairs minus the wanted number, or null while nothing plays. */
    @get:Synchronized val depthError: Int? get() = if (playing) count - target else null

    @get:Synchronized val stats get() = BufferStats(
        count / PER_MS, target / PER_MS, underflows, lost, (dropped / PER_MS).toInt(), played,
    )

    private fun faded(value: Float) = (value * 0.95f).let { if (abs(it) < 1e-5f) 0f else it }

    private fun clear() {
        skip(count)
        lastLeft = 0f                           // no soft end here, because that would still be the old sound
        lastRight = 0f
        playing = false
        calm = 0
        sinceStart = 0
        afterGap = false                        // silence after Mute says nothing about the network
        dry = 0
        lowest.clear()
        resets++
    }

    private fun skip(n: Int) {
        head = (head + n) % (ring.size / 2)
        count -= n
    }

    private companion object {
        const val PER_MS = SoundFrame.RATE / 1000
        const val FADE = 96                     // 2 ms, removes clicks
        const val MINUTE = 60L * SoundFrame.RATE
        const val WARM_UP = 2L * SoundFrame.RATE

        fun pairs(ms: Int) = ms * PER_MS
    }
}

/** How close the buffer came to running dry in each of the last three minutes. */
internal class LowestOfMinutes {
    private val minutes = ArrayDeque<Int>()
    private var now = Int.MAX_VALUE

    fun add(count: Int) { now = minOf(now, count) }

    /** @return the lowest count of the last three minutes, or 0 as long as they are not complete. */
    fun endMinute(): Int {
        if (minutes.size == 3) minutes.removeFirst()
        minutes.addLast(now)
        now = Int.MAX_VALUE
        return if (minutes.size == 3) minutes.min() else 0
    }

    fun clear() {
        minutes.clear()
        now = Int.MAX_VALUE
    }
}

/**
 * Plays slightly faster or slower than the sound arrives. The laptop and the phone have separate
 * clocks, and without this the delay would slowly grow or the sound would run dry. It is a
 * windowed-sinc filter, the same one that the laptop uses for the microphone.
 */
class SpeedFilter {
    private var input = FloatArray(4096)
    private var available = HALF                // pairs. Starts with a little silence
    private var position = 0.0

    /** For example 0.001 plays 0.1 % faster. */
    var correction = 0.0

    fun reset() {
        input.fill(0f)
        available = HALF
        position = 0.0
    }

    /** @param source fills an array from an offset with a number of values. */
    fun read(output: FloatArray, source: (FloatArray, Int, Int) -> Unit) {
        val step = 1 + correction
        val pairs = output.size / 2
        val needed = (position + step * pairs).toInt() + TAPS + 1
        if (needed * 2 > input.size) input = input.copyOf(needed * 4)
        if (needed > available) {
            source(input, available * 2, (needed - available) * 2)
            available = needed
        }
        var at = position
        for (i in 0 until pairs) {
            val index = at.toInt()
            val phase = (at - index) * PHASES
            val row = phase.toInt()
            val blend = (phase - row).toFloat()
            var left = 0f
            var right = 0f
            var a = row * TAPS
            var p = index * 2
            repeat(TAPS) {
                val weight = table[a] + (table[a + TAPS] - table[a]) * blend
                left += input[p] * weight
                right += input[p + 1] * weight
                a++
                p += 2
            }
            output[i * 2] = left
            output[i * 2 + 1] = right
            at += step
        }
        val used = at.toInt()
        input.copyInto(input, 0, used * 2, available * 2)
        available -= used
        position = at - used
    }

    private companion object {
        const val HALF = 16
        const val TAPS = HALF * 2
        const val PHASES = 256
        const val CUTOFF = 0.95

        val table = FloatArray((PHASES + 1) * TAPS).also { table ->
            for (p in 0..PHASES) {
                var sum = 0.0
                for (t in 0 until TAPS) {
                    val x = t - (HALF - 1) - p.toDouble() / PHASES
                    val sinc = if (x == 0.0) CUTOFF else sin(PI * CUTOFF * x) / (PI * x)
                    val window = if (abs(x) >= HALF) 0.0 else 0.42 + 0.5 * cos(PI * x / HALF) + 0.08 * cos(2 * PI * x / HALF)
                    table[p * TAPS + t] = (sinc * window).toFloat()
                    sum += sinc * window
                }
                for (t in 0 until TAPS) table[p * TAPS + t] = (table[p * TAPS + t] / sum).toFloat()
            }
        }
    }
}
