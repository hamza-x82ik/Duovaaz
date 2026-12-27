package io.github.hamzax82ik.pocketmic

import io.github.hamzax82ik.pocketmic.core.Interruption
import io.github.hamzax82ik.pocketmic.core.SpeakerPhase
import org.junit.Assert.assertEquals
import org.junit.Test

/** The build job calls this emulator when it finds the first file, and hangs up when it finds the second one. */
class SpeakerCallTest : SpeakerOnDevice() {
    @Test
    fun aCallPausesPlayback() {
        open()
        play()
        shell("touch /data/local/tmp/call-now")
        until("the call", 40) { phase == SpeakerPhase.PAUSED }
        // Android takes the output away a moment before it says why.
        until("the reason", 2) { Speaker.status.value.interruption == Interruption.CALL }
        assertSilent("during the call", 1000)
        until("the report", 2) { sharing.state == "call" }
        screenshot("call")
        shell("touch /data/local/tmp/hang-up-now")
        until("the sound to come back", 40) { phase == SpeakerPhase.PLAYING }
        untilPlaying()
        assertEquals("a new stream, so nothing from the time of the call", 2L, sharing.streams)
    }
}
