package io.github.hamzax82ik.pocketmic.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Another app records too, so the microphone never pauses and sound from before a start arrives after it.
 * This is the situation of the reviewer's SharedRestartProbe, with every sample checked at the laptop.
 */
class SharedMicrophoneTest {
    private val identity = TestIdentity()

    /** The whole way of the sound: pretend Android, recording loop, session, TLS, pretend laptop. */
    private inner class Way(val rate: Int, val phone: PretendAndroid, val shared: Boolean, muted: Boolean) : AutoCloseable {
        /** The test sets the moment of the Unmute. Sound from before it is SECRET. */
        @Volatile var opening = Long.MAX_VALUE
        @Volatile var restarting = false
        @Volatile private var over = false
        val states = CopyOnWriteArrayList<SessionState>()
        val reports = AtomicInteger()
        val laptop = FakeReceiver(identity.context) { FakeReceiver.ready(it) }
        val session = MicSession(
            SessionConfig(identity.fingerprint, "id", "Phone", AuthInfo("credential", "x"), rate, muted),
            TcpConnector(listOf("127.0.0.1"), laptop.port), { states += it },
        )

        private inner class PretendRecorder : Recorder {
            private val offset = System.nanoTime() - phone.now
            private val reader = BufferReader(phone.source) { phone.now }
            override fun start() = reader.started()
            override fun read(buffer: ShortArray): Int {
                if (over) return -1
                if (restarting) { restarting = false; return -1 }        // the audio system failed: opened again
                phone.times.clear()
                val count = reader.read(buffer)
                val wait = phone.now + offset - System.nanoTime()
                if (wait > 0) TimeUnit.NANOSECONDS.sleep(wait)
                for (i in 0 until count) buffer[i] = if (phone.times[i] + offset < opening) SECRET else FRESH
                return count
            }
            override fun recordedSince() = reader.recordedSince + offset
            override fun stop() = Unit
            override fun release() = Unit
        }

        private val loop = CaptureLoop(PretendRecorder(), rate, { phone.restart(hardwareGoesOn = shared); PretendRecorder() }, retryDelayMs = 1)

        init {
            session.start()
            until("the connection") { states.lastOrNull().let { it is SessionState.Muted || it is SessionState.Live } }
        }

        /** Does what the app does: without a proof it mutes again, really and visibly. */
        fun record() = loop.start(onFrame = { session.offer(it) }, onFailed = {}, onUnproven = {
            reports.incrementAndGet()
            session.setMuted(true)
        })

        fun unmute() { opening = System.nanoTime(); session.setMuted(false) }

        fun heard() = laptop.frames.filter { it.type == MessageType.AUDIO }.flatMap { frame ->
            val data = ByteBuffer.wrap(frame.payload).order(ByteOrder.LITTLE_ENDIAN)
            data.position(12)
            List(data.remaining() / 2) { data.short }
        }

        fun until(what: String, condition: () -> Boolean) {
            val end = System.nanoTime() + 5_000_000_000
            while (!condition()) {
                if (System.nanoTime() > end) throw AssertionError("Timed out: $what. States: $states")
                Thread.sleep(2)
            }
        }

        override fun close() {
            over = true
            loop.stop()
            session.stop()
            assertTrue(loop.awaitReleased(2000))
            laptop.close()
        }
    }

    private fun phone(rate: Int, delayMs: Long, tellsTime: Boolean) = PretendAndroid(rate).apply {
        delayNs = delayMs * 1_000_000
        this.tellsTime = tellsTime
        pass(1_000_000_000)                                // the other app has been recording for a while
    }

    @Test
    fun `nothing from before the unmute arrives, whoever else is recording`() {
        for (rate in RATES) for (shared in listOf(true, false)) for (delay in listOf(0L, 40L, 320L)) for (known in listOf(true, false)) {
            val what = "$rate Hz, $delay ms, shared: $shared, tells the time: $known"
            Way(rate, phone(rate, delay, known), shared, muted = true).use { way ->
                way.record()
                Thread.sleep(100)
                assertTrue("$what: muted", way.heard().isEmpty())
                way.unmute()
                way.restarting = true                      // the new start alone must not open the way
                Thread.sleep(delay + 200)
                val heard = way.heard()
                println("SHARED $what muted=${heard.count { it == SECRET }} fresh=${heard.count { it == FRESH }}")
                assertEquals("$what: muted samples that arrived", 0, heard.count { it == SECRET })
                assertEquals("$what: fresh sound", known, heard.contains(FRESH))
            }
        }
    }

    @Test
    fun `sound from before the start is not sent either`() {
        // The user never muted, but had not pressed Start yet. The way is open from the first moment.
        for (rate in RATES) for (known in listOf(true, false)) {
            val phone = phone(rate, delayMs = 320, tellsTime = known)
            val before = System.nanoTime()
            Way(rate, phone, shared = true, muted = false).use { way ->
                way.opening = before
                way.record()
                Thread.sleep(600)
                val heard = way.heard()
                assertEquals("$rate Hz: samples from before the start", 0, heard.count { it == SECRET })
                assertEquals("$rate Hz: fresh sound", known, heard.contains(FRESH))
            }
        }
    }

    @Test
    fun `without a proof the app mutes again, and unmute works as soon as the time is known`() {
        Way(48000, phone(48000, delayMs = 320, tellsTime = false), shared = true, muted = true).use { way ->
            way.record()
            repeat(2) { round ->
                way.unmute()
                way.until("the report in round $round") { way.reports.get() == round + 1 }
                way.until("the muted state in round $round") { way.states.last() is SessionState.Muted }
                assertTrue("sound without a proof", way.heard().isEmpty())
            }
            val told = way.laptop.frames.filter { it.type == MessageType.MUTE }.map { Messages.decode(Mute.serializer(), it).muted }
            assertEquals("the laptop knows it too", listOf(false, true, false, true), told)
            way.phone.tellsTime = true
            Thread.sleep(200)
            assertTrue("nothing is sent before the user wants it", way.heard().isEmpty())
            way.unmute()
            way.until("sound") { way.heard().count { it == FRESH } > 4800 }
            assertEquals(0, way.heard().count { it == SECRET })
            assertEquals(2, way.reports.get())
            assertTrue(way.states.last() is SessionState.Live)
        }
    }

    private companion object {
        val RATES = listOf(16000, 44100, 48000)
        const val SECRET: Short = 12345
        const val FRESH: Short = 4000
    }
}
