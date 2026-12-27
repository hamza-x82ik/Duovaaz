package io.github.hamzax82ik.pocketmic.core

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The age of sound, on a pretend Android with a clock that only the test moves. */
class BufferReaderTest {
    private class Setup(rate: Int, val phone: PretendAndroid = PretendAndroid(rate)) {
        val reader = BufferReader(phone.source) { phone.now }.also { it.started() }
        private val block = ShortArray(rate / 100)

        /** Reads 10 ms. Returns by how many ms the claim is older than the oldest sample. Never negative, or muted sound gets through. */
        fun read(): Double {
            phone.times.clear()
            assertEquals(block.size, reader.read(block))
            return (phone.times.min() - reader.recordedSince) / 1e6
        }
    }

    private fun assertSafe(what: String, tooOldByMs: Double) =
        // The device counts in whole nanoseconds, so one of them may be missing.
        assertTrue("$what: claimed to be $tooOldByMs ms newer than it is", tooOldByMs > -0.00001)

    private fun Setup.settle() = repeat(20) { assertSafe("a quiet phone", read()) }

    @Test
    fun `sound is never older than claimed, whatever the phone does`() {
        var reads = 0
        var lost = 0L
        for (rate in RATES) for (seed in 1..200) {
            val random = Random(seed)
            val s = Setup(rate, PretendAndroid(rate, rate * listOf(40, 80, 200).random(random) / 1000, listOf(5, 10, 20, 23).random(random) * 1_000_000L))
            repeat(300) { step ->
                when (random.nextInt(12)) {
                    0 -> s.phone.delayNs = random.nextLong(600_000_000)
                    1 -> s.phone.tellsTime = !s.phone.tellsTime
                    2 -> s.phone.pass(random.nextLong(400_000_000))        // the reader is held up
                    3 -> if (random.nextInt(8) == 0) { s.phone.restart(); s.reader.started() }
                    else -> s.phone.pass(random.nextLong(3_000_000))
                }
                assertSafe("$rate Hz, seed $seed, step $step", s.read())
                reads++
            }
            lost += s.phone.lost
        }
        println("AGE reads=$reads lostSamples=$lost")
        assertTrue("the test has to lose sound too", lost > 0)
    }

    @Test
    fun `any delay is believed, however long it is`() {
        for (rate in RATES) for (delay in listOf(0, 1, 9, 10, 11, 31, 99, 100, 101, 249, 250, 251, 311, 1000, 5000)) {
            val s = Setup(rate)
            s.settle()
            s.phone.delayNs = delay * 1_000_000L
            repeat(20) { assertSafe("$rate Hz, $delay ms", s.read()) }
            assertTrue("$rate Hz, $delay ms: the claim does not catch up", s.read() <= 20.1)
        }
    }

    @Test
    fun `without a time the last proof stays`() {
        for (rate in RATES) {
            val s = Setup(rate)
            s.settle()
            val last = s.reader.recordedSince
            s.phone.tellsTime = false
            s.phone.pass(20_000_000)
            repeat(50) { assertSafe("$rate Hz", s.read()) }
            assertTrue("$rate Hz: nothing new is proven", s.reader.recordedSince - last <= 20_000_000)
            s.phone.tellsTime = true
            repeat(6) { s.read() }
            assertTrue("$rate Hz: the time is back", s.read() <= 20.1)
        }
    }

    @Test
    fun `a device that never tells the time proves only its start`() {
        for (rate in RATES) {
            val s = Setup(rate).apply { phone.tellsTime = false }
            val start = s.phone.now
            repeat(30) { assertSafe("$rate Hz", s.read()) }
            assertEquals(start, s.reader.recordedSince)
            s.phone.restart()
            s.reader.started()
            val again = s.phone.now
            assertSafe("$rate Hz, after a new start", s.read())
            assertEquals(again, s.reader.recordedSince)
        }
    }

    @Test
    fun `sound that was still on its way at a new start keeps its age`() {
        for (rate in RATES) for (delay in listOf(5, 60, 149, 151, 320, 1000)) {
            val s = Setup(rate)
            s.phone.delayNs = delay * 1_000_000L
            repeat(20) { s.read() }
            s.phone.restart(hardwareGoesOn = true)
            s.reader.started()
            repeat(20) { assertSafe("$rate Hz, $delay ms", s.read()) }
        }
    }

    @Test
    fun `a time counts only if the buffer was empty while the device answered`() {
        // Sound arrives between the look into the buffer and the question, and some was lost in between.
        var ms = 1000L
        var arrived = 0
        val reader = BufferReader(object : SoundBuffer {
            override fun take(into: ShortArray, offset: Int, count: Int, wait: Boolean) =
                if (wait) count.also { ms += 10 } else minOf(count, arrived).also { arrived -= it }
            override fun recordedAt(sample: Long): Long { arrived = 200; return 1005 * 1_000_000L }
        }) { ms * 1_000_000 }
        reader.started()
        reader.read(ShortArray(480))
        assertEquals("only the start is proven", 1000L, reader.recordedSince / 1_000_000)
    }

    @Test
    fun `after a full buffer the time counts only when it is right again`() {
        for (rate in RATES) {
            val s = Setup(rate)
            s.settle()
            s.phone.pass(500_000_000)
            assertTrue("$rate Hz: nothing was lost", s.phone.lost > 0)
            repeat(40) { assertSafe("$rate Hz", s.read()) }
            assertTrue("$rate Hz: the claim does not catch up", s.read() <= 20.1)
        }
    }

    @Test
    fun `an impossible time from the future proves nothing`() {
        val block = ShortArray(480)
        var ms = 1000L
        var told = 900L
        val reader = BufferReader(object : SoundBuffer {
            override fun take(into: ShortArray, offset: Int, count: Int, wait: Boolean) = if (wait) count.also { ms += 10 } else 0
            override fun recordedAt(sample: Long) = told * 1_000_000
        }) { ms * 1_000_000 }
        reader.read(block)
        assertEquals(900L, reader.recordedSince / 1_000_000)
        told = 5000
        reader.read(block)
        assertEquals(900L, reader.recordedSince / 1_000_000)
    }

    @Test
    fun `an error is passed on`() {
        for (failing in 1..3) {
            var calls = 0
            val reader = BufferReader(object : SoundBuffer {
                override fun take(into: ShortArray, offset: Int, count: Int, wait: Boolean) = if (++calls == failing) -6 else 0
                override fun recordedAt(sample: Long): Long? = null
            })
            assertEquals(-6, reader.read(ShortArray(480)))
        }
    }

    private companion object { val RATES = listOf(16000, 44100, 48000) }
}
