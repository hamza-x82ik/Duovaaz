package io.github.hamzax82ik.pocketmic.core

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The player between the buffer and the hardware. The pretend hardware takes blocks as fast as they come. */
class SoundPlayerTest {
    private class Hardware : SoundOut {
        /** What was written since the last flush. */
        val waiting = CopyOnWriteArrayList<ShortArray>()
        @Volatile var flushes = 0
        override fun write(samples: ShortArray) { waiting += samples.copyOf(); Thread.sleep(2) }
        override fun setSilent(silent: Boolean) = Unit
        override fun flush() { waiting.clear(); flushes++ }
        override val playedPairs = 1L
        override val delayMs = 0
        override fun close() = Unit
    }

    private fun until(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + 5_000_000_000
        while (!condition()) { assertTrue("timed out: $what", System.nanoTime() < end); Thread.sleep(1) }
    }

    private fun PlaybackBuffer.fill(from: Long, count: Int) {
        for (n in from until from + count) write(SoundFrame(1, n, n * 480, ShortArray(960) { 8000 }))
    }

    /** Android can take long to answer how loud the volume is. Mute can come in exactly this moment. */
    @Test fun `the meter shows nothing after Mute, however slowly Android answers`() {
        val buffer = PlaybackBuffer(1, open = true)
        val asked = CountDownLatch(1)
        val answer = CountDownLatch(1)
        val player = SoundPlayer(
            buffer, { Hardware() }, { if (buffer.stats.playedPairs > 0) { asked.countDown(); answer.await(5, TimeUnit.SECONDS) }; 1f },
            { SoundSetting() }, {}, { throw it },
        )
        buffer.fill(0, 10)
        assertTrue(asked.await(5, TimeUnit.SECONDS))
        buffer.close()
        player.gateChanged()
        assertEquals(0f, player.takePeak())
        answer.countDown()
        repeat(50) { assertEquals(0f, player.takePeak()); Thread.sleep(1) }
        player.stop()
    }

    /** Boosted for the loudspeaker, and then headphones are plugged in. */
    @Test fun `nothing that was boosted for the loudspeaker reaches the headphones`() {
        val buffer = PlaybackBuffer(1, open = true)
        val hardware = Hardware()
        var setting = SoundSetting(SoundPreset.BOOST, 12)
        val player = SoundPlayer(buffer, { hardware }, { 1f }, { setting }, {}, { throw it })
        var n = 0L
        fun feed(what: String, condition: () -> Boolean) = until(what) {
            if (buffer.stats.depthMs < 80) { buffer.fill(n, 1); n++ }
            condition()
        }
        feed("loud") { hardware.waiting.any { it[400] > 25000 } }
        val flushes = hardware.flushes
        setting = SoundSetting(headphones = true)
        feed("flush") { hardware.flushes > flushes }
        val seen = hardware.waiting.size
        feed("more sound") { hardware.waiting.size > seen + 20 }
        assertTrue("${hardware.waiting.maxOf { it.max() }}", hardware.waiting.all { block -> block.all { it <= 8100 } })
        player.stop()
    }

    @Test fun `a pause is blamed on the right side`() {
        val watch = DeliveryWatch()
        var now = 0L
        fun frames(count: Int, apartUs: Long) = repeat(count) { now += apartUs * 1000; watch.arrived(now) }
        frames(100, 10_000)
        assertEquals(DeliveryPauses(), watch.pauses)
        now += 110_000_000                                       // late, and then everything at once
        frames(12, 100)
        frames(50, 10_000)
        assertEquals(DeliveryPauses(network = 1, longestNetworkMs = 110), watch.pauses)
        now += 70_000_000                                        // nothing is made up for
        frames(50, 10_000)
        assertEquals(DeliveryPauses(1, 110, 1, 80), watch.pauses)
        watch.restart()
        now += 5_000_000_000
        frames(50, 10_000)
        assertEquals(DeliveryPauses(1, 110, 1, 80), watch.pauses)
    }
}
