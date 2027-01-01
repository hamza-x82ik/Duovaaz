package io.github.hamzax82ik.pocketmic.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

enum class SoundPreset {
    /** Exactly what the laptop sent. */
    ORIGINAL,

    /** Everything louder, by [SoundSetting.boostDb]. */
    BOOST,

    /** Quiet speech louder, loud effects quieter. */
    MOVIE,
}

/** What the user chose for the output that is in use. */
data class SoundSetting(
    val preset: SoundPreset = SoundPreset.ORIGINAL, val boostDb: Int = DEFAULT_BOOST_DB,
    /** The sound goes to headphones, and not to the loudspeaker of the phone. */
    val headphones: Boolean = false,
) {
    val maxBoostDb get() = if (headphones) MAX_HEADPHONE_BOOST_DB else MAX_BOOST_DB

    /** What is really used, whatever was stored. */
    val usedBoostDb get() = if (preset == SoundPreset.BOOST) boostDb.coerceIn(0, maxBoostDb) else 0

    companion object {
        const val DEFAULT_BOOST_DB = 6

        /** More than this is hardly louder, because the limiter takes it away again. See docs/audio. */
        const val MAX_BOOST_DB = 12

        /** Headphones are close to the ear, and the phone's own volume is enough for most of them. */
        const val MAX_HEADPHONE_BOOST_DB = 6
    }
}

/**
 * Makes the sound louder or speech clearer, 10 ms at a time. Used by one thread, the player's.
 *
 *     sound -> [Movie] -> gain -> [Limiter] -> sound
 *
 * With ORIGINAL nothing is calculated and the samples stay bit for bit the same. Changes are blended,
 * so that they never click, and the gain goes up slowly and down quickly. It works on samples only:
 * the volume of the phone and its hearing protection stay in charge of how loud it is in the end.
 */
class SoundShaper {
    private val movie = Movie()
    private val limiter = Limiter()
    private val wet = FloatArray(SoundFrame.PAIRS * 2)
    private val plain = FloatArray(SoundFrame.PAIRS * 2)
    private var amount = 0f                     // 0 is the original, 1 is completely shaped
    private var movieAmount = 0f
    private var gainDb = 0f

    /** Forgets every sample and every level. After Mute, Stop or another output nothing old may be left. */
    fun reset() {
        movie.reset()
        limiter.reset()
        amount = 0f
        movieAmount = 0f
        gainDb = 0f
    }

    fun process(block: FloatArray, setting: SoundSetting) {
        val wanted = if (setting.preset == SoundPreset.ORIGINAL) 0f else 1f
        if (wanted == 0f && amount == 0f) return
        block.copyInto(wet)
        movieAmount = blendMovie(if (setting.preset == SoundPreset.MOVIE) 1f else 0f)
        applyGain(setting.usedBoostDb.toFloat())
        limiter.process(wet)
        val start = amount
        amount = towards(start, wanted, BLEND)
        for (i in block.indices) {
            val share = start + (amount - start) * (i / 2) / SoundFrame.PAIRS
            block[i] += (wet[i] - block[i]) * share
        }
        if (amount == 0f) reset()
    }

    private fun blendMovie(wanted: Float): Float {
        if (wanted == 0f && movieAmount == 0f) return 0f
        wet.copyInto(plain)
        movie.process(wet)
        val end = towards(movieAmount, wanted, BLEND)
        for (i in wet.indices) {
            val share = movieAmount + (end - movieAmount) * (i / 2) / SoundFrame.PAIRS
            wet[i] = plain[i] + (wet[i] - plain[i]) * share
        }
        if (end == 0f) movie.reset()
        return end
    }

    private fun applyGain(wanted: Float) {
        val end = if (wanted > gainDb) minOf(wanted, gainDb + UP) else maxOf(wanted, gainDb - DOWN)
        val first = gain(gainDb)
        val step = (gain(end) - first) / SoundFrame.PAIRS
        for (i in wet.indices) wet[i] *= first + step * (i / 2)
        gainDb = end
    }

    private fun towards(from: Float, to: Float, step: Float) = if (to > from) minOf(to, from + step) else maxOf(to, from - step)

    private companion object {
        const val BLEND = 0.25f                 // 40 ms from one sound to the other
        const val UP = 0.2f                     // dB in 10 ms: 12 dB need 0.6 s
        const val DOWN = 3f                     // 12 dB need 0.04 s
    }
}

internal fun gain(db: Float) = 10f.pow(db / 20)
internal fun toPowerDb(square: Float) = if (square < 1e-10f) -100f else 10 * log10(square)

/** How fast a follower moves: after this time, 63 % of the way is done. */
private fun speed(seconds: Double) = (1 - exp(-1 / (seconds * SoundFrame.RATE))).toFloat()

/**
 * Keeps every sample below the ceiling without cutting it off. It sees peaks 5 ms before they are
 * played and has turned the sound down by then. Both sides get the same gain, so nothing moves in the
 * stereo picture. The lowest gain of the last 5 ms is averaged over 5 ms: that is why it can never be late.
 */
internal class Limiter {
    private val sound = FloatArray(AHEAD * 2)
    private val needed = FloatArray(AHEAD) { 1f }
    private val averaged = FloatArray(AHEAD) { 1f }
    private var at = 0
    private var lowest = 1f
    private var released = 1f
    private var slow = 1f
    private var sum = AHEAD.toDouble()

    fun reset() {
        sound.fill(0f)
        needed.fill(1f)
        averaged.fill(1f)
        at = 0
        lowest = 1f
        released = 1f
        slow = 1f
        sum = AHEAD.toDouble()
    }

    fun process(block: FloatArray) {
        for (i in block.indices step 2) {
            val left = block[i]
            val right = block[i + 1]
            val peak = maxOf(abs(left), abs(right))
            val leaving = needed[at]
            val new = if (peak > CEILING) CEILING / peak else 1f
            needed[at] = new
            // All of them have to be compared again only when the lowest one leaves.
            if (new <= lowest) lowest = new
            else if (leaving == lowest) lowest = needed.min()
            // Two speeds: one short peak is forgotten quickly, constantly loud sound is held down evenly.
            slow += (lowest - slow) * SLOW
            val goal = minOf(1f, slow + ROOM)
            released = minOf(lowest, released + (goal - released).coerceAtLeast(0f) * RELEASE)
            sum += released - averaged[at]
            averaged[at] = released
            val next = if (at + 1 == AHEAD) 0 else at + 1
            val now = (sum / AHEAD).toFloat()
            // The ring holds exactly 5 ms, so the next place is the oldest sample.
            sound[at * 2] = left
            sound[at * 2 + 1] = right
            block[i] = sound[next * 2] * now
            block[i + 1] = sound[next * 2 + 1] * now
            at = next
        }
    }

    companion object {
        const val AHEAD = 240                   // 5 ms
        val CEILING = gain(-1f)                 // the converter of the phone may swing a little higher than the samples
        private val RELEASE = speed(0.12)
        private val SLOW = speed(0.5)
        private const val ROOM = 0.15f
    }
}

/**
 * For films. Speech is usually in the middle and between 300 Hz and 6 kHz, so
 *  1. the sound is split at 300 Hz, and explosions below cannot push the voices down,
 *  2. quiet passages come up slowly, and loud ones come down at once,
 *  3. the middle gets clearer around 2.5 kHz, where consonants are, and the sides a little quieter.
 *
 * It cannot tell a voice from a violin. What is in the middle and in that range gets clearer.
 */
internal class Movie {
    private val split = Array(2) { Split() }
    private val clear = Peaking(2500.0, 4.0, 0.7)
    private var slowSpeech = 0f
    private var fastSpeech = 0f
    private var fastLow = 0f
    private var liftDb = 0f
    private var speechGain = 1f
    private var lowGain = 1f
    private var tick = 0

    fun reset() {
        split.forEach { it.reset() }
        clear.reset()
        slowSpeech = 0f
        fastSpeech = 0f
        fastLow = 0f
        liftDb = 0f
        speechGain = 1f
        lowGain = 1f
        tick = 0
    }

    private var speechGoal = 1f
    private var lowGoal = 1f

    fun process(block: FloatArray) {
        for (i in block.indices step 2) {
            split[0].add(block[i])
            split[1].add(block[i + 1])
            val middle = (split[0].high + split[1].high) / 2
            val side = (split[0].high - split[1].high) / 2
            val speech = (split[0].high * split[0].high + split[1].high * split[1].high) / 2
            val low = (split[0].low * split[0].low + split[1].low * split[1].low) / 2
            slowSpeech += (speech - slowSpeech) * SLOW
            fastSpeech += (speech - fastSpeech) * if (speech > fastSpeech) ATTACK else RELEASE
            fastLow += (low - fastLow) * if (low > fastLow) ATTACK else RELEASE
            if (tick++ % 48 == 0) decide()
            speechGain += (speechGoal - speechGain) * SMOOTH
            lowGain += (lowGoal - lowGain) * SMOOTH
            val m = clear.add(middle)
            val s = side * SIDES
            block[i] = (m + s) * speechGain + split[0].low * lowGain
            block[i + 1] = (m - s) * speechGain + split[1].low * lowGain
        }
    }

    /** Once per millisecond: how much louder or quieter? */
    private fun decide() {
        val level = toPowerDb(slowSpeech)
        // Near silence there is only noise. It must not be pulled up.
        val sure = ((level - SILENCE_DB) / 10).coerceIn(0f, 1f)
        val wanted = ((TARGET_DB - level) * 0.75f).coerceIn(-6f, MAX_LIFT_DB) * sure
        liftDb = if (wanted > liftDb) minOf(wanted, liftDb + 0.008f) else maxOf(wanted, liftDb - 0.04f)
        speechGoal = gain(liftDb + down(toPowerDb(fastSpeech) + liftDb, LOUD_DB))
        val lowLift = minOf(liftDb, 2f)
        lowGoal = gain(lowLift + down(toPowerDb(fastLow) + lowLift, LOUD_LOW_DB))
    }

    /** Above the limit, 4 dB more at the input become 1 dB more at the output. */
    private fun down(level: Float, limit: Float) = if (level > limit) (limit - level) * 0.75f else 0f

    private companion object {
        const val TARGET_DB = -20f
        const val MAX_LIFT_DB = 15f
        const val SILENCE_DB = -62f
        const val LOUD_DB = -17f
        const val LOUD_LOW_DB = -20f
        const val SIDES = 0.8f
        val SLOW = speed(0.8)
        val ATTACK = speed(0.005)
        val RELEASE = speed(0.2)
        val SMOOTH = speed(0.002)
    }
}

/** One second-order filter, after the "Audio EQ Cookbook" of Robert Bristow-Johnson. */
internal open class Filter(private val b0: Float, private val b1: Float, private val b2: Float, private val a1: Float, private val a2: Float) {
    private var z1 = 0f
    private var z2 = 0f

    fun add(x: Float): Float {
        val y = b0 * x + z1
        z1 = b1 * x - a1 * y + z2
        z2 = b2 * x - a2 * y
        // Extremely small numbers make some processors slow.
        if (abs(z1) < 1e-20f) z1 = 0f
        if (abs(z2) < 1e-20f) z2 = 0f
        return y
    }

    fun reset() {
        z1 = 0f
        z2 = 0f
    }
}

/** Raises the range around one frequency. */
internal class Peaking private constructor(c: FloatArray) : Filter(c[0], c[1], c[2], c[3], c[4]) {
    constructor(hz: Double, db: Double, q: Double) : this(values(hz, db, q))

    private companion object {
        fun values(hz: Double, db: Double, q: Double): FloatArray {
            val a = 10.0.pow(db / 40)
            val w = 2 * PI * hz / SoundFrame.RATE
            val alpha = sin(w) / (2 * q)
            val a0 = 1 + alpha / a
            return doubleArrayOf((1 + alpha * a) / a0, -2 * cos(w) / a0, (1 - alpha * a) / a0, -2 * cos(w) / a0, (1 - alpha / a) / a0)
                .map { it.toFloat() }.toFloatArray()
        }
    }
}

/** Splits sound at 300 Hz. Both parts together are as loud as before at every frequency (Linkwitz-Riley). */
internal class Split {
    private val lows = Array(2) { part(high = false) }
    private val highs = Array(2) { part(high = true) }
    var low = 0f
        private set
    var high = 0f
        private set

    fun add(x: Float) {
        low = lows[1].add(lows[0].add(x))
        high = highs[1].add(highs[0].add(x))
    }

    fun reset() {
        lows.forEach { it.reset() }
        highs.forEach { it.reset() }
        low = 0f
        high = 0f
    }

    private companion object {
        fun part(high: Boolean): Filter {
            val w = 2 * PI * 300 / SoundFrame.RATE
            val alpha = sin(w) / sqrt(2.0)
            val a0 = 1 + alpha
            val b = (if (high) 1 + cos(w) else 1 - cos(w)) / 2 / a0
            return Filter(b.toFloat(), (if (high) -2 * b else 2 * b).toFloat(), b.toFloat(), (-2 * cos(w) / a0).toFloat(), ((1 - alpha) / a0).toFloat())
        }
    }
}
