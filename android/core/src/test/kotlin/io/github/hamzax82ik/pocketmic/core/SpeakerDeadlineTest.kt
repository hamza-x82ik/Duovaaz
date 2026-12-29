package io.github.hamzax82ik.pocketmic.core

import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * An agreement counts only before its deadline. The clock stands still, and the thread that cleans up
 * never sees that time is over. So these tests pass only if the decision itself looks at the clock.
 */
class SpeakerDeadlineTest {
    private val identity = IDENTITY
    private val laptop = FakeLaptop(identity.context)
    private val speakers = CopyOnWriteArrayList<PretendSpeaker>()
    private val hardware = object : SpeakerHardware {
        override fun open(): SoundOut = PretendSpeaker().also { speakers += it }
        override val volume = 1f
        override val gain = 1f
        override val output = "speaker"
    }
    @Volatile private var now = BEGIN
    private val client = SpeakerClient(
        SpeakerConfig(identity.fingerprint, "phone", "Test phone", "secret", listOf(20)),
        TcpConnector(listOf("127.0.0.1"), laptop.port), hardware, {},
    ) { if (Thread.currentThread().name == "duovaaz-guard") BEGIN else now }

    @After fun end() {
        client.close()
        laptop.close()
    }

    private fun until(what: String, ms: Long = 5000, condition: () -> Boolean) {
        val end = System.nanoTime() + ms * 1_000_000
        while (!condition()) {
            assertTrue("timed out: $what, now ${client.status}", System.nanoTime() < end)
            Thread.sleep(1)
        }
    }

    private val phase get() = client.status.phase
    private val accepted get() = laptop.received(MessageType.ACCEPT, SessionName.serializer()).map { it.session }

    private fun invite(session: String = ONE): Long {
        client.setStandby(true)
        until("standby") { client.status.linked }
        laptop.ask(session)
        until("invited") { client.status.session == session }
        assertEquals(now + MINUTE, client.status.endsAt)
        return client.status.endsAt!!
    }

    @Test fun `Play counts until just before the deadline`() {
        now = invite() - 1
        assertTrue(client.accept(ONE))
        until("accepted") { accepted == listOf(ONE) }
        now += MINUTE                                            // an accepted question does not expire anymore
        laptop.start(ONE)
        until("starts") { speakers.isNotEmpty() }
        assertEquals(null, client.status.endsAt)
    }

    private fun tooLate(by: Long) {
        now = invite() + by
        assertEquals(SpeakerPhase.INVITED, phase)                // nobody has cleaned up
        assertFalse(client.accept(ONE))
        assertEquals(SpeakerPhase.IDLE to "timeout", phase to client.status.ended?.reason)
        assertFalse("a second tap", client.accept(ONE))
        until("told") { laptop.ends == listOf(SessionReason(ONE, "timeout")) }
        assertTrue(accepted.isEmpty())
        laptop.start(ONE)
        laptop.sound(8000, 12)
        // The answer to a new question shows that the START before it was read as well.
        laptop.ask(OTHER)
        until("next question") { client.status.session == OTHER && phase == SpeakerPhase.INVITED }
        assertTrue(speakers.isEmpty())
        assertFalse("the old answer for the new question", client.accept(ONE))
        assertTrue(client.accept(OTHER))
        until("accepted") { accepted == listOf(OTHER) }
    }

    @Test fun `Play exactly at the deadline is too late`() = tooLate(0)
    @Test fun `Play just after the deadline is too late`() = tooLate(1)
    @Test fun `Play 50 ms after the deadline is too late`() = tooLate(50_000_000)

    @Test fun `declining and stopping after the deadline still end the question`() {
        now = invite() + 1
        client.decline(ONE)
        until("declined") { laptop.ends == listOf(SessionReason(ONE, "declined")) }
        assertEquals(SpeakerPhase.IDLE, phase)
        assertFalse(client.accept(ONE))
        now = invite(OTHER) + 1
        client.stop()
        assertFalse(client.accept(OTHER))
        assertNull(client.status.ended)
        assertTrue(accepted.isEmpty())
    }

    private fun approvedAt(after: Long, starts: Boolean) {
        val session = client.request()!!
        until("request") { laptop.reports.isNotEmpty() }
        now = client.status.endsAt!! + after
        assertEquals(SpeakerPhase.REQUESTED, phase)
        laptop.start(session)
        laptop.sound(8000, 12)
        if (starts) {
            until("heard") { speakers.isNotEmpty() && speakers[0].heard.any { it.value > 7000 } }
        } else {
            until("ended") { client.status.ended?.reason == "timeout" }
            until("told") { laptop.ends == listOf(SessionReason(session, "timeout")) }
            assertTrue(speakers.isEmpty())
        }
    }

    @Test fun `an approval from the laptop counts until just before the deadline`() = approvedAt(-1, starts = true)
    @Test fun `an approval from the laptop exactly at the deadline is too late`() = approvedAt(0, starts = false)
    @Test fun `an approval from the laptop just after the deadline is too late`() = approvedAt(1, starts = false)

    private fun returnsAt(after: Long, continues: Boolean) {
        val session = client.request()!!
        until("request") { laptop.reports.isNotEmpty() }
        laptop.start(session)
        until("starts") { speakers.isNotEmpty() }
        laptop.goOffline()
        until("away") { phase == SpeakerPhase.RECONNECTING }
        val deadline = client.status.endsAt!!
        assertEquals(now + MINUTE, deadline)
        // The laptop can be reached in time, but its READY comes at the moment of this test.
        laptop.beforeReady = { now = deadline + after }
        laptop.comeBack()
        if (continues) {
            until("resumed") { phase == SpeakerPhase.CONNECTING }
            assertEquals(session, laptop.hellos.last().resume)
            until("reported") { laptop.reports.last().state == "opening" }
            assertTrue(laptop.ends.isEmpty())
        } else {
            until("ended") { client.status.ended?.reason == "unreachable" }
            until("told") { laptop.ends == listOf(SessionReason(session, "unreachable")) }
            assertEquals(SpeakerPhase.IDLE, phase)
        }
    }

    @Test fun `a lost connection may return until just before the deadline`() = returnsAt(-1, continues = true)
    @Test fun `a lost connection that returns exactly at the deadline is too late`() = returnsAt(0, continues = false)
    @Test fun `a lost connection that returns just after the deadline is too late`() = returnsAt(1, continues = false)

    private companion object {
        val IDENTITY = TestIdentity()
        const val BEGIN = Long.MAX_VALUE - 90_000_000_000        // the clock of a computer may also pass its largest number
        const val MINUTE = 60_000_000_000
        val ONE = "0123456789abcdef".repeat(2)
        val OTHER = "f".repeat(32)
    }
}
