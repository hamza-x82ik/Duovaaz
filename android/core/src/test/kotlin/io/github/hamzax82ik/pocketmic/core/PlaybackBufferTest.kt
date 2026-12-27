package io.github.hamzax82ik.pocketmic.core

import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Delay, continuity and quality of the sound on its way through the phone. No clock is involved. */
class PlaybackBufferTest {
    private fun frame(sequence: Long, stream: Long = 1, value: (Int) -> Int = { 1000 }) =
        SoundFrame(stream, sequence, sequence * 480, ShortArray(960) { value(it).toShort() })

    private fun PlaybackBuffer.take(pairs: Int = 480) = FloatArray(pairs * 2).also { read(it) }

    /** The share of the sound that is exactly this tone, from 0 to 1. */
    private fun purity(samples: List<Float>, frequency: Double): Double {
        var a = 0.0
        var b = 0.0
        var all = 0.0
        samples.forEachIndexed { i, v ->
            a += v * sin(2 * PI * frequency * i / 48000)
            b += v * cos(2 * PI * frequency * i / 48000)
            all += v * v
        }
        return sqrt((a * a + b * b) * 2 / samples.size / all)
    }

    @Test fun `waits for a reserve, plays everything in order and keeps the sides apart`() {
        val buffer = PlaybackBuffer(1, open = true)
        for (n in 0L until 4) buffer.write(frame(n))
        assertTrue(buffer.take().all { it == 0f })               // 40 ms are not enough yet
        buffer.write(frame(4) { if (it % 2 == 0) 2000 else -2000 })
        repeat(4) { buffer.take() }
        val last = buffer.take()
        assertEquals(2000 / 32768f, last[500], 1e-6f)
        assertEquals(-2000 / 32768f, last[501], 1e-6f)
    }

    @Test fun `the delay never grows beyond its limit`() {
        val buffer = PlaybackBuffer(1, open = true)
        for (n in 0L until 500) {
            buffer.write(frame(n))
            assertTrue(buffer.stats.depthMs <= 170)
        }
        assertTrue(buffer.stats.droppedMs > 4000)
        assertEquals(0, buffer.stats.lostFrames)
    }

    @Test fun `running dry raises the reserve up to a limit`() {
        val buffer = PlaybackBuffer(1, open = true)
        var n = 0L
        repeat(30) {
            while (buffer.stats.depthMs < buffer.stats.targetMs) buffer.write(frame(n++))
            repeat(20) { buffer.take() }
        }
        assertEquals(30, buffer.stats.underflows)
        assertEquals(160, buffer.stats.targetMs)
    }

    @Test fun `frames that the laptop left out are counted and other streams are ignored`() {
        val buffer = PlaybackBuffer(7, open = true)
        buffer.write(frame(0, 7))
        buffer.write(frame(5, 7))
        buffer.write(frame(1, 6))
        assertEquals(4, buffer.stats.lostFrames)
        assertEquals(20, buffer.stats.depthMs)
        val wrapped = PlaybackBuffer(1, open = true)
        for (n in listOf(0L, 0xFFFFFFFFL, 0L, 2L)) wrapped.write(frame(n))
        assertEquals(1, wrapped.stats.lostFrames)
    }

    @Test fun `closing the gate leaves nothing behind`() {
        val buffer = PlaybackBuffer(1, open = true)
        for (n in 0L until 8) buffer.write(frame(n))
        buffer.take()
        buffer.close()
        assertArrayEquals(FloatArray(960), buffer.take(), 0f)
        for (n in 8L until 16) buffer.write(frame(n))
        buffer.open()
        assertArrayEquals(FloatArray(960), buffer.take(), 0f)
        assertEquals(0, buffer.stats.depthMs)
        buffer.end()
        buffer.open()
        buffer.write(frame(16))
        assertEquals(0, buffer.stats.depthMs)
    }

    @Test fun `different clocks do not change the delay or the sound`() {
        for (drift in listOf(-300e-6, 300e-6)) {
            val buffer = PlaybackBuffer(1, open = true)
            val filter = SpeedFilter()
            val random = Random(3)
            val heard = ArrayList<Float>()
            var sent = 0L
            var error = 0.0
            val block = FloatArray(960)
            val seconds = 120
            for (tick in 0 until seconds * 100) {
                // The laptop is a little faster or slower, and the network delivers unevenly by up to 20 ms.
                val due = (tick * (1 + drift) + 6 - random.nextInt(3)).toLong()
                while (sent < due) {
                    val n = sent++
                    buffer.write(frame(n) { (8000 * sin(2 * PI * 1020 * (n * 480 + it / 2) / 48000)).toInt() })
                }
                buffer.depthError?.let {
                    error += (it - error) / 200
                    filter.correction = (error / 48000 * 0.1).coerceIn(-0.005, 0.005)
                }
                filter.read(block, buffer::read)
                if (tick > (seconds - 2) * 100) for (i in 0 until 480) heard += block[i * 2]
            }
            assertEquals("drift $drift", 0, buffer.stats.underflows)
            assertEquals("drift $drift", 0, buffer.stats.droppedMs)
            assertTrue("depth ${buffer.stats.depthMs}", buffer.stats.depthMs in 20..110)
            val pure = purity(heard.subList(0, 4800), 1020 * (1 + filter.correction))
            assertTrue("purity $pure", pure > 0.999)
        }
    }

    @Test fun `the speed filter is exact`() {
        val filter = SpeedFilter()
        var at = 0
        val heard = ArrayList<Float>()
        val block = FloatArray(960)
        repeat(50) {
            filter.read(block) { array, offset, length ->
                for (i in 0 until length / 2) {
                    array[offset + i * 2] = sin(2 * PI * 5000 * at / 48000).toFloat() / 2
                    array[offset + i * 2 + 1] = 0.25f
                    at++
                }
            }
            for (i in 0 until 480) heard += block[i * 2]
        }
        assertTrue(purity(heard.drop(960), 5000.0) > 0.9999)
        assertTrue(block.filterIndexed { i, _ -> i % 2 == 1 }.all { abs(it - 0.25f) < 1e-4 })
    }

    @Test fun `speaker fixtures are read as written by the generator`() {
        val fixtures = SpeakerFixtures.load()
        assertEquals(12, fixtures.size)
        for (f in fixtures) {
            val frame = FrameReader(f.bytes.inputStream(), speakerMode = true).read()!!
            assertEquals(f.name, f.type, frame.type)
            assertArrayEquals(f.name, f.bytes, encodeFrame(frame.type, frame.payload))
            if (frame.type > MessageType.ERROR) {
                assertThrows(ProtocolException::class.java) { FrameReader(f.bytes.inputStream()).read() }
            }
            f.checkMeaning(frame)
        }
    }
}
