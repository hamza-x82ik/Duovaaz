package io.github.hamzax82ik.pocketmic.core

import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sound that was on its way while the phone was muted must never be heard after Unmute, no matter
 * which message comes first. BAD is sound from the muted time, GOOD is from after Unmute.
 * All sound waits in one line: when GOOD was heard, everything before it was played or thrown away.
 */
open class SpeakerMuteTest {
    /** The same rules hold for every sound. See the classes at the end of this file. */
    protected open fun shape() = SoundSetting()

    /** What a block of GOOD or BAD is at least after that. */
    protected open val goodFrom = 7000
    protected open val badFrom = -300

    /** Every block can be recognised by its value. Only possible as long as nothing changes the values. */
    protected open val numbered = true

    private val identity = IDENTITY
    private val laptop = FakeLaptop(identity.context)
    private val speakers = CopyOnWriteArrayList<PretendSpeaker>()
    private val hardware = object : SpeakerHardware {
        override fun open(): SoundOut = PretendSpeaker().also { speakers += it }
        override val volume = 1f
        override val gain = 1f
        override val output = "speaker"
        override val sound get() = shape()
    }
    private val client = SpeakerClient(
        SpeakerConfig(identity.fingerprint, "phone", "Test phone", "secret", listOf(20)),
        TcpConnector(listOf("127.0.0.1"), laptop.port), hardware, {},
    )

    @After fun end() {
        client.close()
        laptop.close()
    }

    private fun until(what: String, ms: Long = 5000, condition: () -> Boolean) {
        val end = System.nanoTime() + ms * 1_000_000
        while (!condition()) {
            assertTrue("timed out: $what, now ${client.status}, marks ${laptop.marks}", System.nanoTime() < end)
            Thread.sleep(1)
        }
    }

    private val heard get() = speakers.flatMap { it.heard }.map { it.value }
    private val good get() = heard.count { it > goodFrom }
    private fun nothingBad() = assertEquals("sound from the muted time was played", 0, heard.count { it < badFrom })
    private fun reported(muted: Boolean) = until("the laptop knows muted=$muted") { laptop.reports.lastOrNull()?.muted == muted }

    /** Both people have agreed, and the laptop has not sent START yet. */
    private fun agree(byLaptop: Boolean): String {
        if (!byLaptop) return client.request()!!.also { until("request") { laptop.reports.isNotEmpty() } }
        client.setStandby(true)
        until("standby") { client.status.linked }
        laptop.ask(INVITED)
        until("invited") { client.status.phase == SpeakerPhase.INVITED }
        assertTrue(client.accept(INVITED))
        until("accepted") { laptop.reports.isNotEmpty() }
        return INVITED
    }

    private fun playing(stream: Long = 1) {
        val before = good
        laptop.sound(GOOD, 12, stream)
        until("fresh sound") { good >= before + 8 }
        nothingBad()
    }

    /** The reviewer's case: START and the sound behind it are late, Mute and Unmute are not. */
    private fun lateStart(byLaptop: Boolean) {
        val session = agree(byLaptop)
        laptop.delay()
        laptop.start(session)
        client.setMuted(true)
        reported(true)
        laptop.sound(BAD, 10)
        client.setMuted(false)
        reported(false)
        laptop.deliver()
        until("a mark after START") { laptop.marks.isNotEmpty() && speakers.isNotEmpty() }
        until("the loudspeaker runs") { heard.size > 15 }        // longer than the held back sound would need
        assertTrue("sound without a mark", heard.all { it == 0 })
        until("the last mark") { laptop.marks.size == if (byLaptop) 2 else 1 }
        laptop.returnMark(laptop.marks.last())
        playing()
    }

    @Test fun `START arrives after Unmute, asked by the phone`() = lateStart(byLaptop = false)
    @Test fun `START arrives after Unmute, asked by the laptop`() = lateStart(byLaptop = true)

    @Test fun `START arrives during the mute and the silence stays`() {
        val session = agree(byLaptop = true)
        laptop.delay()
        laptop.start(session)
        laptop.sound(BAD, 10)
        client.setMuted(true)
        laptop.deliver()
        until("muted") { laptop.reports.last().state == "muted" }
        until("the loudspeaker runs") { heard.size > 15 }
        assertTrue(heard.all { it == 0 } && laptop.marks.isEmpty() && client.status.muted)
        client.setMuted(false)
        until("mark") { laptop.marks.size == 1 }
        laptop.sound(BAD, 10)
        laptop.returnMark(laptop.marks.last())
        playing()
    }

    @Test fun `mute and unmute before the question is answered`() {
        client.setStandby(true)
        until("standby") { client.status.linked }
        laptop.ask(INVITED)
        until("invited") { client.status.phase == SpeakerPhase.INVITED }
        client.setMuted(true)
        client.setMuted(false)
        assertTrue(client.accept(INVITED))
        until("mark with the answer") { laptop.marks.size == 1 }
        laptop.returnMark(laptop.marks.last())                   // so nothing has to be thrown away after START
        laptop.start(INVITED)
        laptop.sound(GOOD, 12)
        until("all of it") { good >= 11 }
    }

    @Test fun `a mark that returns before START loses no fresh sound`() {
        val session = agree(byLaptop = true)
        client.setMuted(true)
        client.setMuted(false)
        until("mark") { laptop.marks.size == 1 }
        laptop.returnMark(laptop.marks.last())
        laptop.start(session)
        laptop.sound(GOOD, 12)
        until("all of it") { good >= 11 }
        assertEquals("no second mark is needed", 1, laptop.marks.size)
    }

    @Test fun `the mark of Unmute counts when START has asked for another one`() {
        val session = agree(byLaptop = true)
        laptop.delay()
        laptop.start(session)
        client.setMuted(true)
        laptop.sound(BAD, 5)
        client.setMuted(false)
        until("mark") { laptop.marks.size == 1 }
        laptop.returnMark(laptop.marks.last())
        laptop.sound(GOOD, 12)                                   // the laptop knows about the end of the mute
        laptop.deliver()
        until("all of it") { good >= 11 }
        nothingBad()
    }

    @Test fun `without a mute no mark is needed`() {
        val session = agree(byLaptop = false)
        client.setMuted(false)                                   // not a new Unmute
        laptop.start(session)
        laptop.sound(GOOD, 12)
        until("all of it") { good >= 11 }
        assertTrue(laptop.marks.isEmpty())
    }

    @Test fun `only a mark from after the last Unmute counts, also when START is late`() {
        val session = agree(byLaptop = true)
        laptop.delay()
        laptop.start(session)
        repeat(3) {
            client.setMuted(true)
            client.setMuted(true)
            client.setMuted(false)
            client.setMuted(false)
        }
        until("one mark for each Unmute") { laptop.marks.size == 3 }
        laptop.returnMark(Mark(session, 1))
        laptop.returnMark(Mark(session, 2))
        laptop.returnMark(Mark("f".repeat(32), 3))
        laptop.returnMark(Mark(session, 99))                     // was never sent
        laptop.returnMark(Mark(session, 0))
        laptop.sound(BAD, 10)
        laptop.deliver()
        until("mark after START") { laptop.marks.size == 4 }
        until("the loudspeaker runs") { heard.size > 15 }
        assertTrue(heard.all { it == 0 })
        laptop.returnMark(Mark(session, 3))
        playing()
    }

    @Test fun `a new stream does not forget the mute of the old one`() {
        val session = agree(byLaptop = false)
        laptop.start(session)
        playing()
        client.setMuted(true)
        laptop.sound(BAD, 6)
        laptop.delay()
        laptop.sound(BAD, 6)
        laptop.start(session, 2)                                 // another source, while the phone is muted
        laptop.sound(BAD, 12, stream = 2)
        client.setMuted(false)
        until("mark") { laptop.marks.size == 1 }
        laptop.deliver()
        until("second loudspeaker") { speakers.size == 2 && speakers[1].heard.size > 17 }
        nothingBad()
        until("mark after START") { laptop.marks.size == 2 }
        laptop.returnMark(laptop.marks.last())
        playing(2)
    }

    @Test fun `a pause does not forget the mute`() {
        val session = agree(byLaptop = false)
        laptop.start(session)
        playing()
        client.setMuted(true)
        client.setMuted(false)
        client.interrupt(Interruption.CALL)
        laptop.delay()
        client.resume(Interruption.CALL)
        laptop.start(session, 2)
        laptop.sound(BAD, 12, stream = 2)
        laptop.deliver()
        until("second loudspeaker") { speakers.size == 2 && speakers[1].heard.size > 17 }
        nothingBad()
        laptop.returnMark(laptop.marks.last())
        playing(2)
    }

    private fun reconnected(session: String) {
        val connections = laptop.hellos.size
        laptop.cut()
        until("back") { laptop.hellos.size > connections && client.status.phase == SpeakerPhase.CONNECTING }
        assertEquals(session, laptop.hellos.last().resume)
    }

    @Test fun `Unmute after a lost connection, before the new START arrives`() {
        val session = agree(byLaptop = false)
        laptop.start(session)
        playing()
        client.setMuted(true)
        reconnected(session)
        until("the laptop knows about the mute") { laptop.reports.last().let { it.state == "opening" && it.muted } }
        laptop.delay()
        laptop.start(session, 2)
        laptop.sound(BAD, 12, stream = 2)
        client.setMuted(false)
        until("mark") { laptop.marks.size == 1 }
        laptop.deliver()
        until("mark after START") { laptop.marks.size == 2 }
        until("second loudspeaker") { speakers.size == 2 && speakers[1].heard.size > 17 }
        nothingBad()
        laptop.returnMark(laptop.marks.last())
        playing(2)
    }

    @Test fun `Unmute without a connection asks for the mark when it is back`() {
        val session = agree(byLaptop = false)
        laptop.start(session)
        playing()
        client.setMuted(true)
        laptop.goOffline()
        until("away") { client.status.phase == SpeakerPhase.RECONNECTING }
        client.setMuted(false)
        assertTrue(laptop.marks.isEmpty())
        laptop.comeBack()
        until("mark, before any START") { laptop.marks.size == 1 }
        laptop.returnMark(laptop.marks.last())
        val before = good
        laptop.start(session, 2)
        laptop.sound(GOOD, 12, stream = 2)
        until("all of it") { good >= before + 11 }
        nothingBad()
    }

    @Test fun `the next session starts without the mute of the last one`() {
        val old = agree(byLaptop = false)
        client.setMuted(true)
        client.setMuted(false)
        client.stop()
        until("over") { laptop.ends.isNotEmpty() && !client.status.linked }
        val next = client.request()!!
        assertNotEquals(old, next)
        until("request") { laptop.reports.last().session == next }
        laptop.start(next)
        playing()
        assertTrue(laptop.marks.none { it.session == next })
    }

    /** The phone waits for 50 ms of sound and holds at most 170 ms. A mistake could hide on either side. */
    @Test fun `every amount of muted sound is thrown away`() {
        val session = agree(byLaptop = true)
        for ((stream, blocks) in listOf(1, 4, 5, 6, 16, 17, 18, 40).withIndex()) {
            val marks = laptop.marks.size
            val before = good
            laptop.delay()
            laptop.start(session, stream + 1L)
            client.setMuted(true)
            laptop.sound(BAD, blocks, stream + 1L)
            client.setMuted(false)
            until("mark of Unmute") { laptop.marks.size == marks + 1 }
            laptop.returnMark(laptop.marks.last())
            laptop.sound(GOOD, 12, stream + 1L)
            laptop.deliver()
            until("$blocks muted blocks, then all fresh ones, got ${good - before}") { good >= before + 11 }
            nothingBad()
        }
    }

    /**
     * Mute, Unmute, new streams and delays in any order, on eight phones at once. Every block of sound
     * carries its number. A block may only be heard while its phone is not muted, and only if it was
     * sent after the last Unmute.
     */
    @Test fun `no order of events plays muted sound`() {
        val seed = System.getProperty("seed")?.toInt() ?: 1
        val problems = CopyOnWriteArrayList<Throwable>()
        List(8) { i ->
            thread {
                try {
                    anyOrder(seed * 100 + i)
                } catch (e: Throwable) {
                    problems += AssertionError("seed ${seed * 100 + i}: ${e.message}", e)
                }
            }
        }.forEach { it.join() }
        problems.firstOrNull()?.let { throw it }
    }

    private class Change(val at: Long, val muted: Boolean, val nextBlock: Int)

    private fun anyOrder(seed: Int) {
        val random = Random(seed)
        val delays = Random(-seed)
        val laptop = FakeLaptop(identity.context)
        val speakers = CopyOnWriteArrayList<PretendSpeaker>()
        val hardware = object : SpeakerHardware by hardware {
            /** Some take longer than others. So the output of a stream that is already over can open last. */
            override fun open(): SoundOut {
                Thread.sleep(delays.nextLong(40))
                return PretendSpeaker().also { speakers += it }
            }
        }
        val client = SpeakerClient(
            SpeakerConfig(identity.fingerprint, "phone", "Test phone", "secret"), TcpConnector(listOf("127.0.0.1"), laptop.port), hardware, {},
        )
        try {
            val session = client.request()!!
            until("request") { laptop.reports.isNotEmpty() }
            laptop.start(session)
            val changes = mutableListOf(Change(0, false, 0))
            var stream = 1L
            var block = 0
            var late = false
            var returned = 0
            fun returnMarks() = laptop.marks.drop(returned).forEach { laptop.returnMark(it); returned++ }
            fun sound() {
                val value = if (numbered) FIRST + block * STEP else if (client.status.muted) BAD else GOOD
                block++
                laptop.sound(value, stream = stream)
            }
            fun mute(muted: Boolean) {
                // The moment of Mute is generous by 5 ms, because the pretend loudspeaker notes the time late.
                if (!muted) changes += Change(System.nanoTime(), false, block)
                client.setMuted(muted)
                if (muted) changes += Change(System.nanoTime() + 5_000_000, true, block)
            }
            var next = System.nanoTime()
            repeat(500) {
                val muted = client.status.muted
                if (random.nextInt(100) < if (muted) 12 else 3) mute(!muted)
                if (random.nextInt(100) < if (late) 6 else 2) laptop.start(session, ++stream)
                if (random.nextInt(100) < if (late) 12 else 4) {
                    if (late) laptop.deliver() else laptop.delay()
                    late = !late
                }
                returnMarks()
                sound()
                next += 10_000_000
                val wait = next - System.nanoTime()
                if (wait > 0) Thread.sleep(wait / 1_000_000)
            }
            if (late) laptop.deliver()
            if (client.status.muted) mute(false)
            // In the end the phone always plays again.
            val end = System.nanoTime() + 3_000_000_000
            val last = block
            val heardBefore = speakers.sumOf { it.heard.count { one -> one.value > goodFrom } }
            fun playsAgain() = if (numbered) speakers.any { it.heard.any { one -> one.value >= FIRST + last * STEP - STEP / 2 } }
            else speakers.sumOf { it.heard.count { one -> one.value > goodFrom } } > heardBefore + 20
            while (!playsAgain()) {
                assertTrue("silent forever, ${client.status}, " + speakers.takeLast(3).map { "closed=${it.isClosed} last=${it.heard.lastOrNull()?.value}" }, System.nanoTime() < end)
                returnMarks()
                sound()
                Thread.sleep(10)
            }

            val all = speakers.flatMap { it.heard }
            if (!numbered) {
                assertEquals("sound from the muted time was played", 0, all.count { it.value < badFrom })
                assertTrue(all.count { it.value > goodFrom } > block / 10)
                return
            }
            val played = all.filter { it.value > FIRST - STEP / 2 }
            assertTrue("almost nothing was played: ${played.size} of $block", played.size > block / 10)
            for (one in played) {
                val number = (one.value - FIRST + STEP / 2) / STEP
                val before = changes.last { it.at <= one.at }
                assertTrue("block $number was heard while muted", !before.muted)
                assertTrue("block $number is older than the Unmute before block ${before.nextBlock}", number >= before.nextBlock)
            }
            println("seed $seed: $block blocks sent, ${played.size} heard, $stream streams, ${changes.size - 1} changes")
        } finally {
            client.close()
            laptop.close()
        }
    }

    private companion object {
        val IDENTITY = TestIdentity()
        const val GOOD = 8000
        const val BAD = -8000
        const val FIRST = 1000
        const val STEP = 40
        val INVITED = "0123456789abcdef".repeat(2)
    }
}

/** Boost keeps 5 ms in its limiter. None of it may be from the muted time. */
class SpeakerMuteBoostTest : SpeakerMuteTest() {
    override fun shape() = SoundSetting(SoundPreset.BOOST, 6)
    override val goodFrom = 5000
    override val numbered = false
}

/** Movie also has filters and remembers how loud it was. */
class SpeakerMuteMovieTest : SpeakerMuteTest() {
    override fun shape() = SoundSetting(SoundPreset.MOVIE)
    override val goodFrom = 2000
    override val badFrom = -1500
    override val numbered = false
}
