package io.github.hamzax82ik.pocketmic.core

import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Made-up sound for measurements, left and right in turn. No recording of anybody is used. */
internal object Scenes {
    const val RATE = 48000

    /** Something like a voice: a 120 Hz buzz shaped like vowels, four syllables per second, pauses and hissing consonants. */
    fun voice(seconds: Int, rmsDb: Float, seed: Long = 1): FloatArray {
        val random = Random(seed)
        val out = FloatArray(seconds * RATE)
        val vowels = listOf(listOf(700.0, 1200.0, 2600.0), listOf(300.0, 2300.0, 3000.0), listOf(500.0, 900.0, 2500.0))
        val amplitudes = vowels.map { v ->
            DoubleArray(40) { h ->
                val f = (h + 1) * 120.0
                v.sumOf { 1 / (1 + ((f - it) / 120).pow(2)) } / (1 + f / 800)
            }
        }
        var hiss = 0.0
        for (i in out.indices) {
            val t = i.toDouble() / RATE
            val syllable = (t * 4).toInt()
            val part = t * 4 - syllable
            if (syllable % 14 >= 11) continue                    // a pause after a sentence
            val envelope = sin(PI * part).pow(0.7)
            var v = 0.0
            val a = amplitudes[syllable % 3]
            for (h in a.indices) if (a[h] > 0.002) v += a[h] * sin(2 * PI * 120 * (h + 1) * t)
            val noise = random.nextGaussian()
            hiss = noise - 0.7 * hiss                                 // mostly high frequencies
            out[i] = (v * envelope + if (part < 0.2) hiss * 0.12 else 0.0).toFloat()
        }
        return out.scaledTo(rmsDb)
    }

    /** Wide music: a changing chord with a beat, not the same on both sides. */
    fun music(seconds: Int, rmsDb: Float): FloatArray {
        val out = FloatArray(seconds * RATE * 2)
        val notes = listOf(110.0, 220.0, 277.2, 329.6, 440.0, 659.3, 1318.5, 2637.0)
        for (i in 0 until seconds * RATE) {
            val t = i.toDouble() / RATE
            val beat = 0.55 + 0.45 * exp(-((t * 2) % 1) * 4)
            val move = 2.0.pow(((t / 2).toInt() % 4) * 2 / 12.0)
            var left = 0.0
            var right = 0.0
            notes.forEachIndexed { n, f ->
                left += sin(2 * PI * f * move * t + n) / (n + 1.5)
                right += sin(2 * PI * f * move * t + n * 2.1) / (n + 1.5)
            }
            out[i * 2] = (left * beat).toFloat()
            out[i * 2 + 1] = (right * beat).toFloat()
        }
        return out.scaledTo(rmsDb)
    }

    /** A deep rumble that begins at once and fades. */
    fun explosion(seconds: Int, peak: Float): FloatArray {
        val random = Random(9)
        var a = 0.0
        var b = 0.0
        val mono = FloatArray(seconds * RATE) { i ->
            a += (random.nextGaussian() - a) * 0.02
            b += (a - b) * 0.05
            ((b * 3 + a * 0.4) * exp(-i / (RATE * 1.2))).toFloat()
        }
        val highest = mono.maxOf { abs(it) }
        return FloatArray(mono.size * 2) { mono[it / 2] * peak / highest }
    }

    fun both(mono: FloatArray) = FloatArray(mono.size * 2) { mono[it / 2] }

    fun noise(seconds: Int, rmsDb: Float): FloatArray {
        val random = Random(4)
        return FloatArray(seconds * RATE * 2) { random.nextGaussian().toFloat() }.scaledTo(rmsDb)
    }

    fun tone(seconds: Int, hz: Double, peak: Float) = FloatArray(seconds * RATE * 2) { (peak * sin(2 * PI * hz * (it / 2) / RATE)).toFloat() }

    /**
     * 40 seconds: quiet talk, talk during an explosion, loud music, quiet talk again.
     * The parts begin at 0, 12, 16 and 28 seconds.
     */
    fun film(): FloatArray {
        val talk = both(voice(12, -38f))
        val loud = both(voice(4, -32f, 2))
        val bang = explosion(4, 0.95f)
        return mix(talk, noise(12, -62f)) + mix(loud, bang) + music(12, -17f) + mix(talk, noise(12, -62f))
    }

    fun mix(a: FloatArray, b: FloatArray) = FloatArray(a.size) { a[it] + b[it] }

    private fun FloatArray.scaledTo(db: Float): FloatArray {
        val now = 20 * log10(sqrt(sumOf { it.toDouble() * it } / size))
        val factor = 10.0.pow((db - now) / 20).toFloat()
        return FloatArray(size) { this[it] * factor }
    }
}

/** Measures sound the way broadcasters do. */
internal object Measure {
    private class Precise(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double) {
        var z1 = 0.0
        var z2 = 0.0
        fun add(x: Double): Double {
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            return y
        }
    }

    /** Loudness in LUFS after ITU-R BS.1770, with both gates. Ten LU more sound about twice as loud. */
    fun loudness(sound: FloatArray, fromSecond: Double = 0.0, toSecond: Double = sound.size / 96000.0): Double {
        val powers = ArrayList<Double>()
        val filters = List(2) {
            listOf(
                Precise(1.53512485958697, -2.69169618940638, 1.19839281085285, -1.69065929318241, 0.73248077421585),
                Precise(1.0, -2.0, 1.0, -1.99004745483398, 0.99007225036621),
            )
        }
        val tenths = ArrayList<Double>()
        var sum = 0.0
        val first = (fromSecond * 48000).toInt()
        val last = (toSecond * 48000).toInt()
        for (i in first until last) {
            for (side in 0..1) sum += filters[side].fold(sound[i * 2 + side].toDouble()) { x, f -> f.add(x) }.pow(2)
            if ((i - first + 1) % 4800 == 0) {
                tenths += sum / 4800
                sum = 0.0
                if (tenths.size >= 4) powers += tenths.takeLast(4).average()
            }
        }
        fun db(p: Double) = -0.691 + 10 * log10(maxOf(p, 1e-12))
        val audible = powers.filter { db(it) > -70 }
        if (audible.isEmpty()) return -100.0
        val gate = db(audible.average()) - 10
        return db(audible.filter { db(it) > gate }.average())
    }

    fun peak(sound: FloatArray) = sound.maxOf { abs(it) }

    /** Everything that is not the tone, in percent of the tone. */
    fun distortion(sound: FloatArray, hz: Double, fromSecond: Int): Double {
        var a = 0.0
        var b = 0.0
        var all = 0.0
        val first = fromSecond * 48000
        val n = (sound.size / 2 - first) / 4800 * 4800
        for (i in 0 until n) {
            val v = sound[(first + i) * 2].toDouble()
            val w = 2 * PI * hz * i / 48000
            a += v * sin(w)
            b += v * kotlin.math.cos(w)
            all += v * v
        }
        val tone = (a * a + b * b) * 2 / n
        return 100 * sqrt(maxOf(0.0, all - tone) / tone)
    }

    fun shaped(sound: FloatArray, setting: SoundSetting, shaper: SoundShaper = SoundShaper()): FloatArray {
        val out = FloatArray(sound.size)
        val block = FloatArray(960)
        for (at in 0 until sound.size / 960 * 960 step 960) {
            sound.copyInto(block, 0, at, at + 960)
            shaper.process(block, setting)
            block.copyInto(out, at)
        }
        return out
    }
}
