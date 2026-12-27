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
                    3 -> if (random.nextInt(8) == 0) { s.phone.restart(hardwareGoesOn = random.nextBoolean()); s.reader.started() }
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
    fun `a device that never tells the time proves nothing, not even with a new start`() {
        for (rate in RATES) for (shared in listOf(false, true)) {
            val s = Setup(rate).apply { phone.tellsTime = false }
            repeat(30) { s.read() }
            assertNothingProven("$rate Hz", s.reader)
            s.phone.restart(hardwareGoesOn = shared)
            s.reader.started()
            repeat(30) { s.read() }
            assertNothingProven("$rate Hz, after a new start", s.reader)
        }
    }

    /** Older than anything that this test ever recorded. */
    private fun assertNothingProven(what: String, reader: BufferReader) =
        assertTrue("$what: ${reader.recordedSince} was claimed", reader.recordedSince < 0)

    @Test
    fun `after a new start, sound from before looks exactly like new sound`() {
        // Why no start can be a proof: the app sees the same in both cases. Only the real age differs.
        fun seen(delayMs: Long): Pair<List<Long>, Double> {
            val phone = PretendAndroid(48000).apply { delayNs = delayMs * 1_000_000; tellsTime = false }
            phone.pass(1_000_000_000)                      // another app has been recording for a while
            phone.restart(hardwareGoesOn = true)
            val start = phone.now
            val block = ShortArray(480)
            val seen = List(50) { phone.source.take(block, 0, 480, wait = true); phone.now }
            return seen to (phone.times.first() - start) / 1e6
        }
        val (fast, fastAge) = seen(0)
        val (slow, slowAge) = seen(320)
        assertEquals("every read ends at the same moment", fast, slow)
        assertEquals("but one of them delivers older sound", 320.0, fastAge - slowAge, 0.1)
    }

    @Test
    fun `sound that was still on its way at a new start keeps its age`() {
        for (rate in RATES) for (delay in listOf(5, 60, 149, 151, 320, 1000)) for (known in listOf(true, false)) {
            val s = Setup(rate).apply { phone.tellsTime = known }
            s.phone.delayNs = delay * 1_000_000L
            repeat(20) { s.read() }
            s.phone.restart(hardwareGoesOn = true)
            s.reader.started()
            repeat(20) { assertSafe("$rate Hz, $delay ms, tells the time: $known", s.read()) }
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
        assertNothingProven("a time from a buffer that was not empty", reader)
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
