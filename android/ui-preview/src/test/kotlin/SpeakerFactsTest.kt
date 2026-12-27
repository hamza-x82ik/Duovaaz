import io.github.hamzax82ik.pocketmic.core.Interruption
import io.github.hamzax82ik.pocketmic.core.SpeakerEnd
import io.github.hamzax82ik.pocketmic.core.SpeakerPhase
import io.github.hamzax82ik.pocketmic.core.SpeakerStatus
import io.github.hamzax82ik.pocketmic.ui.Buttons
import io.github.hamzax82ik.pocketmic.ui.NodeLook
import io.github.hamzax82ik.pocketmic.ui.Output
import io.github.hamzax82ik.pocketmic.ui.Tone
import io.github.hamzax82ik.pocketmic.ui.WarningKind
import io.github.hamzax82ik.pocketmic.ui.speakerCard
import io.github.hamzax82ik.pocketmic.ui.speakerFacts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the phone says in Speaker mode, on the screen, in the notification and on the lock screen. */
class SpeakerFactsTest {
    private fun status(phase: SpeakerPhase, muted: Boolean = false) = SpeakerStatus(phase, "one", muted = muted, linked = true)
    private fun facts(status: SpeakerStatus, output: Output = Output(65)) = speakerFacts(status, "HP ZBook", output, null)

    /** Every state of a session, with every reason for a pause. */
    private fun all(muted: Boolean) = SpeakerPhase.entries.map { status(it, muted) } +
        Interruption.entries.map { status(SpeakerPhase.PAUSED, muted).copy(interruption = it) } +
        status(SpeakerPhase.NO_SOURCE, muted).copy(sourceMissing = true) + status(SpeakerPhase.PLAYING, muted).copy(quiet = true)

    @Test
    fun onlySoundThatReallyComesOutIsCalledPlaying() {
        for (muted in listOf(false, true)) for (status in all(muted)) {
            val reallyPlaying = status.phase == SpeakerPhase.PLAYING && !muted && !status.quiet
            assertEquals("$status", reallyPlaying, facts(status).word == "Playing")
            assertEquals("$status", reallyPlaying, facts(status).stations.last().state == "Playing")
            assertEquals("$status", reallyPlaying, speakerCard(status).title == "Playing")
        }
        val silent = facts(status(SpeakerPhase.PLAYING), Output(0))
        assertEquals("Volume off" to "Silent", silent.word to silent.stations.last().state)
        assertFalse(silent.metering)
    }

    @Test
    fun playingMutedQuietAndReconnectingLookDifferent() {
        val looks = listOf(
            facts(status(SpeakerPhase.PLAYING)), facts(status(SpeakerPhase.PLAYING, true)),
            facts(status(SpeakerPhase.PLAYING).copy(quiet = true)), facts(status(SpeakerPhase.RECONNECTING)),
            facts(status(SpeakerPhase.RECONNECTING, true)),
        )
        assertEquals(listOf("Playing", "Muted", "Quiet", "Reconnecting", "Reconnecting"), looks.map { it.word })
        assertEquals(listOf(Tone.Live, Tone.Muted, Tone.Live, Tone.Attention, Tone.Attention), looks.map { it.tone })
        assertEquals(listOf(false, true, false, false, true), looks.map { it.crossedOut })
        assertEquals(listOf(false, false, false, false, true), looks.map { it.stillMuted })
    }

    @Test
    fun muteIsOfferedInEveryStateOfASession() {
        for (muted in listOf(false, true)) for (status in all(muted).filter { it.isOurs }) {
            assertEquals("$status", if (muted) Buttons.Unmute else Buttons.Mute, facts(status).buttons)
            assertEquals("$status", muted, facts(status).crossedOut)
            assertEquals("$status", muted, speakerCard(status).muted)
        }
    }

    @Test
    fun muteDoesNotClaimThatTheLaptopStopped() {
        val muted = facts(status(SpeakerPhase.PLAYING, true))
        assertEquals("Playback is muted. The laptop is still sharing.", muted.sentence)
        assertEquals("Sending", muted.stations.first().state)
    }

    @Test
    fun theModeCanOnlyBeChangedWhileNothingRuns() {
        for (status in all(false)) assertEquals("$status", status.phase == SpeakerPhase.IDLE, facts(status).canSwitch)
    }

    @Test
    fun lostHeadphonesAskWhereToPlay() {
        val gone = facts(status(SpeakerPhase.PAUSED).copy(interruption = Interruption.NO_OUTPUT), Output(65, headphones = true))
        assertEquals(WarningKind.ChooseOutput, gone.warning?.kind)
        assertEquals(NodeLook.Problem, gone.stations.last().look)
        assertEquals("65%, headphones disconnected", gone.output)
    }

    @Test
    fun everyEndHasItsOwnWords() {
        val reasons = listOf("unreachable", "timeout", "declined", "unknown", "busy", "focus", "auth_failed", "bad_version", "failed")
        val ends = reasons.map { facts(SpeakerStatus(ended = SpeakerEnd(it))) }
        assertEquals(reasons.size, ends.map { it.sentence }.toSet().size)
        for (end in ends) assertEquals("Stopped", end.word)
        assertEquals(Buttons.PairAgain, ends[6].buttons)
        // The same laptop answers with another key: only pairing again helps.
        assertEquals(Buttons.PairAgain, facts(SpeakerStatus(ended = SpeakerEnd("wrong_receiver"))).buttons)
    }

    @Test
    fun theCardNeverNamesTheLaptop() {
        for (muted in listOf(false, true)) for (status in all(muted)) {
            val card = speakerCard(status)
            assertFalse("$card", "HP" in card.title + card.text)
            assertTrue("$card", card.text.isNotEmpty())
        }
        assertEquals("Reconnecting, still muted", speakerCard(status(SpeakerPhase.RECONNECTING, true)).title)
    }
}
