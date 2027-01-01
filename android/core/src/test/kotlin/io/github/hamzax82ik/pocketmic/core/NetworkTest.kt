package io.github.hamzax82ik.pocketmic.core

import java.util.Random
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Plays ten minutes over simulated networks, without a clock. TCP keeps the order, so a pause holds
 * back everything behind it and then delivers it at once. tests/audio/README.md explains the patterns.
 * The Windows tests (NetworkTests.cs) use the same ones.
 */
class NetworkTest {
    private class Result(val gaps: Long, val silentMs: Int, val lostMs: Int, val delayMs: Int, val targetMs: Int)

    private val seconds = 600

    /** A pause begins at this time and has this length, both in ms. */
    private fun every(s: Int, lengths: List<Int>) =
        (10 until seconds step s).flatMap { at -> lengths.mapIndexed { i, length -> at * 1000 + i * 400 to length } }

    /** Measured on a real laptop while Windows searched for other networks: eight pauses, 0.4 s apart. */
    private val search = listOf(104, 73, 103, 86, 98, 81, 61, 106)

    private val weak = buildList {
        val random = Random(7)
        var at = 5000
        while (at < seconds * 1000) {
            add(at to 60 + random.nextInt(160))
            at += 3000 + random.nextInt(12000)
        }
    }

    private fun play(pauses: List<Pair<Int, Int>>, seconds: Int = this.seconds): Result {
        val random = Random(5)
        var last = 0
        val arrivals = IntArray(seconds * 100) { n ->
            var at = n * 10 + 3 + random.nextInt(10)
            for ((start, length) in pauses) if (at in start until start + length) at = start + length
            last = maxOf(last, at)
            last
        }
        val buffer = PlaybackBuffer(1, open = true, BufferOptions.LEARNING)
        val filter = SpeedFilter()
        val block = FloatArray(960)
        var next = 0
        var error = 0.0
        var silent = 0
        var depth = 0L
        for (tick in 0 until seconds * 100) {
            while (next < arrivals.size && arrivals[next] <= tick * 10) {
                buffer.write(SoundFrame(1, next.toLong(), next * 480L, ShortArray(960) { 8000 }))
                next++
            }
            buffer.depthError?.let {
                error += (it - error) / 200
                filter.correction = (error / 48000 * 0.1).coerceIn(-0.005, 0.005)
            }
            filter.read(block, buffer::read)
            if (tick > 10 && block.all { abs(it) < 0.01f }) silent += 10
            depth += buffer.stats.depthMs
        }
        val stats = buffer.stats
        return Result(stats.underflows, silent, stats.droppedMs, (depth / (seconds * 100)).toInt(), stats.targetMs)
    }

    @Test fun `a good network keeps the short delay`() {
        val result = play(emptyList())
        assertEquals(0, result.gaps)
        assertEquals(0, result.lostMs)
        assertEquals(50, result.targetMs)
        assertTrue("${result.delayMs} ms", result.delayMs <= 50)
    }

    @Test fun `pauses that come back are heard only until the buffer has learned them`() {
        for (s in listOf(60, 120)) {
            val now = play(every(s, search))
            println("search every $s s: ${now.gaps} gaps, ${now.silentMs} ms silent, delay ${now.delayMs} ms")
            assertTrue("${now.gaps} gaps", now.gaps <= 3)
            assertTrue("${now.silentMs} ms", now.silentMs <= 100)
            assertEquals(0, now.lostMs)
            assertTrue("${now.delayMs} ms", now.delayMs <= 120)
        }
    }

    @Test fun `a weak network has few gaps and a bounded delay`() {
        val now = play(weak)
        println("weak: ${now.gaps} gaps, ${now.silentMs} ms silent, delay ${now.delayMs} ms")
        assertTrue("${now.gaps} gaps", now.gaps <= 6)
        assertTrue("${now.targetMs} ms", now.targetMs <= 250)
    }

    @Test fun `a pause that is too long to hide does not raise the delay for nothing`() {
        val result = play(listOf(60_000 to 1500))
        assertEquals(1, result.gaps)
        assertTrue("${result.targetMs} ms", result.targetMs <= 60)
    }

    @Test fun `the delay goes back after one bad moment`() {
        val result = play(listOf(10_000 to 240))
        assertEquals(1, result.gaps)
        assertTrue("${result.targetMs} ms", result.targetMs <= 60)
    }

    /** Both programs are still warming up then. Found by the end-to-end test, which allows at most 100 ms. */
    @Test fun `a hiccup right after the start does not raise the delay for minutes`() {
        val result = play(listOf(300 to 100), seconds = 30)
        assertEquals(1, result.gaps)
        assertTrue("${result.targetMs} ms, on average ${result.delayMs} ms", result.targetMs <= 60 && result.delayMs <= 70)
    }

    @Test fun `silence after Mute is not mistaken for a pause of the network`() {
        val buffer = PlaybackBuffer(1, open = true, BufferOptions.LEARNING)
        val block = FloatArray(960)
        fun frame(n: Int) = buffer.write(SoundFrame(1, n.toLong(), n * 480L, ShortArray(960) { 8000 }))
        for (n in 0 until 5) frame(n)
        for (n in 5 until 305) { buffer.read(block); frame(n) } // after the start, where pauses are learned
        repeat(7) { buffer.read(block) }                         // runs dry, so the reserve becomes 60 ms
        buffer.close()
        buffer.open()
        repeat(15) { buffer.read(block) }
        frame(305)
        assertEquals(60, buffer.stats.targetMs)
        assertTrue(block.all { it == 0f })
    }
}
