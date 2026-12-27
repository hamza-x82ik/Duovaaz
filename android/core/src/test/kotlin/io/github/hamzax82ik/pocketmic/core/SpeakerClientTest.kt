package io.github.hamzax82ik.pocketmic.core

import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The phone's side of Speaker mode, over real TLS, with a pretend laptop and a pretend loudspeaker. */
class SpeakerClientTest {
    private val identity = IDENTITY
    private val laptop = FakeLaptop(identity.context)
    private val speakers = CopyOnWriteArrayList<PretendSpeaker>()
    private val states = CopyOnWriteArrayList<SpeakerStatus>()
    private val extraTime = AtomicLong()
    @Volatile private var broken = false

    private val hardware = object : SpeakerHardware {
        override fun open(): SoundOut {
            if (broken) throw IOException("no output")
            return PretendSpeaker().also { speakers += it }
        }
        override val volume = 1f
        override val gain = 1f
        override val output = "speaker"
    }
    private val client = SpeakerClient(
        SpeakerConfig(identity.fingerprint, "phone", "Test phone", "secret", listOf(100, 200)),
        TcpConnector(listOf("127.0.0.1"), laptop.port), hardware, { states += it },
    ) { System.nanoTime() + extraTime.get() }

    @After fun end() {
        client.close()
        laptop.close()
    }

    private fun until(what: String, ms: Long = 5000, condition: () -> Boolean) {
        val end = System.nanoTime() + ms * 1_000_000
        while (!condition()) {
            assertTrue("timed out: $what, now ${client.status}", System.nanoTime() < end)
            Thread.sleep(2)
        }
    }

    private val phase get() = client.status.phase
    private val heard get() = speakers.flatMap { it.heard }.map { it.value }
    private fun heardGood() = heard.any { it > 7000 }
    private fun heardForbidden() = heard.any { it < -4000 }

    /** Start on the phone, approval on the laptop, first sound. */
    private fun play(): String {
        val session = client.request()!!
        until("request") { laptop.reports.isNotEmpty() }
        laptop.start(session)
        laptop.sound(GOOD, 12)
        until("playing") { phase == SpeakerPhase.PLAYING && heardGood() }
        return session
    }

    @Test fun `a request plays nothing until the laptop starts and reports only what the hardware did`() {
        val session = client.request()!!
        assertEquals(SpeakerPhase.REQUESTED, phase)
        until("request") { laptop.reports.isNotEmpty() }
        assertEquals(listOf(SessionName(session)), laptop.received(MessageType.ASK, SessionName.serializer()))
        assertEquals("opening", laptop.reports.last().state)
        laptop.sound(BAD, 12)                                    // no START: a mistake or an attack
        laptop.start(OTHER)
        laptop.sound(BAD, 12)
        Thread.sleep(200)
        assertTrue("a loudspeaker was opened without consent", speakers.isEmpty())

        laptop.start(session)
        laptop.sound(GOOD, 12)
        until("playing") { laptop.reports.last().state == "playing" }
        until("heard") { heardGood() }
        assertFalse(heardForbidden())
        assertTrue(client.takeLevel() > 0.2f)
        assertTrue(client.numbers.firstSoundMs!! < 1000)
        assertEquals("Test laptop", client.laptopName)
        assertNull(laptop.hellos.first().resume)
        assertEquals(2, laptop.hellos.first().version)
    }

    @Test fun `an invitation needs Play on this phone and the right session`() {
        client.setStandby(true)
        until("standby") { client.status.linked }
        assertEquals(SpeakerPhase.IDLE, phase)
        laptop.ask(ONE)
        until("invited") { phase == SpeakerPhase.INVITED }
        laptop.start(ONE)                                        // must wait for the answer
        laptop.sound(BAD, 12)
        Thread.sleep(150)
        assertTrue(speakers.isEmpty())

        laptop.ask(OTHER)                                        // the laptop started over
        until("newer question") { client.status.session == OTHER }
        assertFalse(client.accept(ONE))
        assertFalse(client.accept(null))
        client.decline(ONE)
        assertEquals(SpeakerPhase.INVITED, phase)
        assertTrue(client.accept(OTHER))
        until("accepted") { laptop.reports.isNotEmpty() }
        assertEquals(listOf(SessionName(OTHER)), laptop.received(MessageType.ACCEPT, SessionName.serializer()))
        laptop.start(OTHER)
        laptop.sound(GOOD, 12)
        until("heard") { heardGood() }
        assertFalse(heardForbidden())
    }

    @Test fun `declining and stopping cancel everything that waits`() {
        client.setStandby(true)
        until("standby") { client.status.linked }
        laptop.ask(ONE)
        until("invited") { phase == SpeakerPhase.INVITED }
        client.decline(ONE)
        until("declined") { laptop.ends.contains(SessionReason(ONE, "declined")) }
        assertNull("the user knows about the own no", client.status.ended)
        assertFalse(client.accept(ONE))

        val session = client.request()!!
        until("request") { laptop.reports.isNotEmpty() }
        client.stop()
        assertEquals(SpeakerPhase.IDLE, phase)
        laptop.start(session)                                    // the approval was on its way
        laptop.sound(BAD, 12)
        Thread.sleep(200)
        assertTrue(speakers.isEmpty())
        assertEquals(SpeakerPhase.IDLE, phase)
        assertTrue(laptop.ends.contains(SessionReason(session, "stopped")))
    }

    @Test fun `without the app in front the phone does not connect and leaves after Stop`() {
        Thread.sleep(200)
        assertTrue(laptop.hellos.isEmpty())
        val session = play()
        client.stop()
        assertEquals(0f, client.takeLevel())
        until("goodbye") { laptop.frames.any { it.type == MessageType.STOP } }
        assertTrue(laptop.ends.contains(SessionReason(session, "stopped")))
        until("closed") { speakers.all { it.isClosed } && !client.status.linked }
        Thread.sleep(300)
        assertEquals(1, laptop.hellos.size)
    }

    @Test fun `the app in the background is not invited`() {
        val session = play()
        client.setStandby(false)
        assertEquals(SpeakerPhase.PLAYING, phase)                // a session goes on
        laptop.ask(OTHER)
        Thread.sleep(100)
        assertEquals(session, client.status.session)
        client.setStandby(true)
        laptop.end(session, "stopped")
        until("ended") { phase == SpeakerPhase.IDLE }
        laptop.ask(OTHER)
        until("invited") { phase == SpeakerPhase.INVITED }
        client.setStandby(false)
        until("declined") { laptop.ends.contains(SessionReason(OTHER, "declined")) }
        assertEquals(SpeakerPhase.IDLE, phase)
    }

    @Test fun `mute is silent at once and nothing from the muted time is ever heard`() {
        play()
        laptop.sound(BAD, 8)                                     // already here when the user mutes
        until("stored") { client.numbers.buffer!!.depthMs >= 70 }
        client.setMuted(true)
        assertTrue(client.status.muted)
        val muted = System.nanoTime()
        laptop.sound(BAD, 10)
        until("reported") { laptop.reports.last().state == "muted" }
        client.setMuted(false)
        until("mark") { laptop.marks.size == 1 }
        laptop.sound(BAD, 15)                                    // sent before the laptop knew
        Thread.sleep(250)
        val after = speakers.flatMap { it.heard }.filter { it.at > muted + 2_000_000 }
        assertTrue("sound during the mute", after.all { it.value == 0 })

        laptop.returnMark(laptop.marks.last())
        laptop.sound(GOOD, 12)
        until("sound again") { speakers.flatMap { it.heard }.any { it.at > muted && it.value > 7000 } }
        assertTrue(speakers.flatMap { it.heard }.none { it.at > muted + 2_000_000 && it.value < -4000 })
    }

    @Test fun `only the newest mark opens the gate`() {
        val session = play()
        client.setMuted(true)
        client.setMuted(false)
        client.setMuted(true)
        client.setMuted(true)
        client.setMuted(false)
        client.setMuted(false)
        until("marks") { laptop.marks.size == 2 }                // one per real Unmute
        val from = System.nanoTime() + 60_000_000
        laptop.returnMark(Mark(session, 1))
        laptop.returnMark(Mark(OTHER, 2))
        laptop.sound(BAD, 12)
        Thread.sleep(300)
        assertTrue(speakers.flatMap { it.heard }.none { it.at > from && it.value != 0 })
        laptop.returnMark(Mark(session, 2))
        laptop.sound(GOOD, 12)
        until("sound") { speakers.flatMap { it.heard }.any { it.at > from && it.value > 7000 } }
        assertFalse(heardForbidden())
    }

    @Test fun `mute right after Start is kept until the user unmutes`() {
        val session = client.request()!!
        client.setMuted(true)                                    // not even connected yet
        until("request") { laptop.reports.isNotEmpty() }
        assertTrue(laptop.reports.last().muted)
        laptop.start(session)
        laptop.sound(BAD, 12)
        until("muted") { laptop.reports.last().state == "muted" }
        assertTrue(client.status.muted && phase == SpeakerPhase.PLAYING)
        Thread.sleep(200)
        assertTrue(heard.all { it == 0 })
        client.setMuted(false)
        until("mark") { laptop.marks.isNotEmpty() }
        laptop.returnMark(laptop.marks.last())
        laptop.sound(GOOD, 12)
        until("heard") { heardGood() }
        assertFalse(heardForbidden())
    }

    @Test fun `mute survives a lost connection and the session continues with a new stream`() {
        val session = play()
        client.setMuted(true)
        laptop.cut()
        until("reconnecting") { states.any { it.phase == SpeakerPhase.RECONNECTING && it.muted && it.endsAt != null } }
        until("back") { laptop.hellos.size >= 2 && laptop.reports.last().state == "opening" }
        assertEquals(session, laptop.hellos.last().resume)
        assertTrue(laptop.reports.last().muted)
        laptop.start(session, 2)
        laptop.sound(BAD, 12, stream = 2)
        until("muted again") { laptop.reports.last().state == "muted" }
        Thread.sleep(150)
        assertFalse(heardForbidden())
        assertEquals(2, speakers.size)
        assertTrue(speakers[0].isClosed)
        client.setMuted(false)
        until("mark") { laptop.marks.isNotEmpty() }
        laptop.returnMark(laptop.marks.last())
        laptop.sound(GOOD, 12, stream = 2)
        until("heard") { speakers[1].heard.any { it.value > 7000 } }
    }

    @Test fun `sound of an older stream is ignored`() {
        val session = play()
        laptop.start(session, 2)
        laptop.sound(BAD, 12, stream = 1)
        laptop.sound(GOOD, 12, stream = 2)
        until("second stream") { speakers.size == 2 && speakers[1].heard.any { it.value > 7000 } }
        assertFalse(heardForbidden())
    }

    @Test fun `a call silences at once and the sound returns only with a new stream`() {
        val session = play()
        laptop.sound(BAD, 8)
        until("stored") { client.numbers.buffer!!.depthMs >= 70 }
        client.interrupt(Interruption.CALL)
        val from = System.nanoTime() + 2_000_000
        assertEquals(SpeakerPhase.PAUSED to Interruption.CALL, phase to client.status.interruption)
        until("reported") { laptop.reports.last().state == "call" }
        until("released") { speakers.all { it.isClosed } }
        laptop.sound(BAD, 12)
        laptop.start(session, 2)                                 // too early, the call is still going on
        laptop.sound(BAD, 12, stream = 2)
        Thread.sleep(150)
        assertEquals(1, speakers.size)

        client.interrupt(Interruption.NO_OUTPUT)                 // and the headphones are pulled out
        client.resume(Interruption.CALL)
        assertEquals(SpeakerPhase.PAUSED to Interruption.NO_OUTPUT, phase to client.status.interruption)
        until("reported") { laptop.reports.last().state == "no_output" }
        client.resume(Interruption.NO_OUTPUT)
        until("ready again") { laptop.reports.last().state == "opening" }
        laptop.start(session, 3)
        laptop.sound(GOOD, 12, stream = 3)
        until("heard") { speakers.size == 2 && speakers[1].heard.any { it.value > 7000 } }
        assertTrue(speakers.flatMap { it.heard }.none { it.at > from && it.value < -4000 })
    }

    @Test fun `without an output nothing starts, even if the laptop already agreed`() {
        val session = client.request()!!
        client.interrupt(Interruption.NO_OUTPUT)                 // the headphones were pulled out while waiting
        assertEquals(SpeakerPhase.PAUSED, phase)
        until("reported") { laptop.reports.lastOrNull()?.state == "no_output" }
        laptop.start(session)
        laptop.sound(BAD, 12)
        Thread.sleep(150)
        assertTrue(speakers.isEmpty())
        client.resume(Interruption.NO_OUTPUT)
        assertEquals(SpeakerPhase.REQUESTED, phase)
        client.stop(SpeakerEnd("focus"))
        assertEquals("focus", client.status.ended?.reason)
    }

    @Test fun `a lost source pauses until the laptop starts again`() {
        val session = play()
        laptop.hold(session, "source_missing")
        until("no source") { phase == SpeakerPhase.NO_SOURCE && client.status.sourceMissing }
        until("released") { speakers.all { it.isClosed } }
        laptop.start(session, 2)
        laptop.sound(GOOD, 12, stream = 2)
        until("playing") { phase == SpeakerPhase.PLAYING }
    }

    @Test fun `a quiet laptop is told apart from sound`() {
        play()
        val feeder = Thread { while (!Thread.interrupted()) { laptop.sound(0); try { Thread.sleep(10) } catch (_: InterruptedException) { return@Thread } } }
        feeder.start()
        until("quiet") { client.status.quiet && laptop.reports.last().state == "quiet" }
        feeder.interrupt()
        feeder.join()
        laptop.sound(GOOD, 20)
        until("sound") { !client.status.quiet && laptop.reports.last().state == "playing" }
    }

    @Test fun `an unanswered request ends after a minute and a late approval does nothing`() {
        val session = client.request()!!
        until("request") { laptop.reports.isNotEmpty() }
        extraTime.set(59_000_000_000)
        Thread.sleep(300)
        assertEquals(SpeakerPhase.REQUESTED, phase)
        extraTime.set(61_000_000_000)
        until("ended") { phase == SpeakerPhase.IDLE }
        assertEquals("timeout", client.status.ended?.reason)
        laptop.start(session)
        laptop.sound(BAD, 12)
        Thread.sleep(150)
        assertTrue(speakers.isEmpty())
    }

    @Test fun `a laptop that does not return ends the session and is not called again`() {
        val session = play()
        laptop.goOffline()
        until("reconnecting") { phase == SpeakerPhase.RECONNECTING }
        extraTime.set(61_000_000_000)
        until("ended") { phase == SpeakerPhase.IDLE }
        assertEquals("unreachable", client.status.ended?.reason)
        val hellos = laptop.hellos.size
        laptop.comeBack()
        Thread.sleep(500)
        assertEquals(hellos, laptop.hellos.size)

        val next = client.request()!!                            // Try again is a new session with a new consent
        assertNotEquals(session, next)
        until("asks again") { laptop.received(MessageType.ASK, SessionName.serializer()).last().session == next }
        assertNull(laptop.hellos.last().resume)
    }

    @Test fun `a restarted laptop does not continue an old session`() {
        val session = play()
        laptop.cut()
        until("back") { laptop.hellos.size >= 2 && phase != SpeakerPhase.RECONNECTING }
        laptop.end(session, "unknown")
        until("ended") { phase == SpeakerPhase.IDLE }
        assertEquals("unknown", client.status.ended?.reason)
        assertEquals(1, speakers.size)
    }

    @Test fun `an older laptop program is explained and not asked again`() {
        laptop.answer = Messages.encode(MessageType.ERROR, ErrorInfo.serializer(), ErrorInfo("bad_version", "Please update.", false))
        client.setStandby(true)
        until("asked once") { laptop.hellos.size == 1 }
        Thread.sleep(400)
        assertEquals(1, laptop.hellos.size)
        assertNull(client.status.ended)                          // nobody has pressed anything yet
        client.request()
        until("refused") { client.status.ended != null }
        assertEquals(SpeakerEnd("bad_version", "Please update."), client.status.ended)
    }

    @Test fun `a broken output ends the session with a reason`() {
        broken = true
        val session = client.request()!!
        until("request") { laptop.reports.isNotEmpty() }
        laptop.start(session)
        until("failed") { client.status.ended?.reason == "failed" }
        until("told") { laptop.ends.contains(SessionReason(session, "failed")) }
    }

    @Test fun `if both ask at once this phone's question counts`() {
        client.setStandby(true)
        until("standby") { client.status.linked }
        val session = client.request()!!
        laptop.ask(ONE)
        Thread.sleep(100)
        assertEquals(SpeakerPhase.REQUESTED to session, phase to client.status.session)
    }

    private companion object {
        val IDENTITY = TestIdentity()
        const val GOOD = 8000
        const val BAD = -8000
        const val ONE = "0123456789abcdef0123456789abcdef"
        const val OTHER = "ffffffffffffffffffffffffffffffff"
    }
}
