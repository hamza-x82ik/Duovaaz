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
        assertEquals(Interruption.CALL, Speaker.status.value.interruption)
        level()
        Thread.sleep(1000)
        assertEquals("sound during the call", 0f, level())
        assertEquals("call", sharing.state)
        screenshot("call")
        shell("touch /data/local/tmp/hang-up-now")
        until("the sound to come back", 40) { phase == SpeakerPhase.PLAYING }
        untilPlaying()
        assertEquals("a new stream, so nothing from the time of the call", 2L, sharing.streams)
    }
}
