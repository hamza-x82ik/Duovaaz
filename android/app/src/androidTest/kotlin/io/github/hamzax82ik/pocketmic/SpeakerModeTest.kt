package io.github.hamzax82ik.pocketmic

import android.Manifest
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import androidx.lifecycle.Lifecycle
import io.github.hamzax82ik.pocketmic.core.Interruption
import io.github.hamzax82ik.pocketmic.core.SessionReason
import io.github.hamzax82ik.pocketmic.core.SessionState
import io.github.hamzax82ik.pocketmic.core.SoundPreset
import io.github.hamzax82ik.pocketmic.core.SoundSetting
import io.github.hamzax82ik.pocketmic.core.SpeakerPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Speaker mode in the real app: consent, Mute, Stop, headphones, other apps and the notification. */
class SpeakerModeTest : SpeakerOnDevice() {
    private val audio = context.getSystemService(AudioManager::class.java)

    private fun card() = notifications.activeNotifications.singleOrNull()?.notification
    private fun title() = card()?.extras?.getCharSequence("android.title")?.toString()
    private fun button(name: String): PendingIntent {
        until("$name in the notification") { card()?.actions.orEmpty().any { it.title == name } }
        return card()!!.actions.first { it.title == name }.actionIntent
    }

    @Test
    fun startAsksFirstAndPlaysWithoutTheMicrophone() {
        assertEquals("This job must not allow the microphone.", PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.RECORD_AUDIO))
        open()
        waitFor("Ready")
        screenshot("ready")
        tap("Start")
        waitFor("Waiting")
        until("the request") { sharing.requests.size == 1 }
        until("the notification") { title() == "Waiting" }
        Thread.sleep(500)
        assertEquals("nothing may play before the answer", 0f, level())
        sharing.approved = sharing.requests.single()
        untilPlaying()
        waitFor("Playing")
        until("the notification") { title() == "Playing" }
        screenshot("playing")
        assertTrue("first sound after ${Speaker.numbers?.firstSoundMs} ms", (Speaker.numbers?.firstSoundMs ?: 9999) < 3000)
        println("Speaker mode on this emulator: ${Speaker.numbers}")
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.RECORD_AUDIO))
        // Android refuses every kind of service that is not declared here.
        val service = context.packageManager.getServiceInfo(ComponentName(context, SpeakerService::class.java), 0)
        assertEquals("only a media service", ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK, service.foregroundServiceType)
        assertTrue("isForeground=true" in shell("dumpsys activity services ${context.packageName}"))

        tap("Stop")
        assertOver()
        until("the laptop to hear of it") { laptop.ends.lastOrNull() == SessionReason(sharing.approved!!, "stopped") }
    }

    @Test
    fun anInvitationNeedsPlay() {
        open()
        laptop.ask(ONE)
        waitFor("Play audio?")
        screenshot("invitation")
        sharing.approved = ONE
        Thread.sleep(800)
        assertTrue("accepted without a tap", sharing.accepted.isEmpty() && phase == SpeakerPhase.INVITED)
        assertTrue("a notification before the answer", notifications.activeNotifications.isEmpty())
        tap("Play")
        until("the answer") { sharing.accepted == listOf(ONE) }
        untilPlaying()
        tap("Stop")
        assertOver()

        sharing.approved = null
        laptop.ask(TWO)
        waitFor("Play audio?")
        tap("Decline")
        until("the answer") { laptop.ends.last() == SessionReason(TWO, "declined") }
        waitFor("Start")
        assertEquals(listOf(ONE), sharing.accepted)
    }

    @Test
    fun onlyAnOpenAppCanBeInvited() {
        open()
        window!!.moveToState(Lifecycle.State.CREATED)      // another app is in front
        until("the phone to leave") { !Speaker.status.value.linked }
        val before = laptop.hellos.size
        Thread.sleep(1500)
        assertEquals("the app in the background called the laptop", before, laptop.hellos.size)
        window!!.moveToState(Lifecycle.State.RESUMED)
        until("the phone to be back") { Speaker.status.value.linked }
    }

    @Test
    fun muteWorksOnTheScreenAndInTheNotification() {
        open()
        tap("Start")
        tap("Mute")                                        // before anybody has answered
        until("the mute") { Speaker.status.value.muted }
        until("the request") { sharing.requests.isNotEmpty() }
        sharing.approved = sharing.requests.last()
        until("the muted state") { sharing.state == "muted" }
        waitFor("Muted")
        waitFor("Playback is muted. The laptop is still sharing.")
        screenshot("muted")
        assertSilent("while muted")
        button("Unmute").send()
        untilPlaying()
        assertEquals("Unmute asks the laptop for new sound", 1, laptop.marks.size)
        button("Mute").send()
        until("the muted state") { Speaker.status.value.muted && sharing.state == "muted" }
        assertSilent("while muted")
        button("Stop").send()
        assertOver()
    }

    @Test
    fun buttonsOfAnOldNotificationDoNothing() {
        open()
        val old = play()
        val stop = button("Stop")
        val mute = button("Mute")
        tap("Stop")
        assertOver()
        val new = play()
        assertNotEquals(old, new)
        mute.send()
        stop.send()
        Thread.sleep(800)
        assertEquals(new, Speaker.session)
        assertFalse(Speaker.status.value.muted)
        assertEquals(SpeakerPhase.PLAYING, phase)
    }

    @Test
    fun muteSurvivesALostConnection() {
        open()
        play()
        tap("Mute")
        until("the muted state") { sharing.state == "muted" }
        laptop.goOffline()
        waitFor("Reconnecting")
        waitFor("Still muted")
        screenshot("reconnecting-muted")
        laptop.comeBack()
        until("the session", 20) { phase == SpeakerPhase.PLAYING && sharing.streams == 2L }
        assertSilent("while muted")
        assertTrue(Speaker.status.value.muted)
        tap("Muted. Tap to unmute")
        untilPlaying()
    }

    @Test
    fun lostHeadphonesPauseUntilTheUserChooses() {
        var connected = listOf(Headphones(9001, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, null))
        val output = Speaker.output(context)
        val real = output.headphones
        output.headphones = { connected }
        try {
            open()
            play()
            waitFor("Playing HP ZBook audio through headphones.")
            assertEquals("headphones", laptop.reports.last().output)

            connected = emptyList()
            onMain { output.devicesChanged() }
            assertSilent("right after the headphones were gone")
            assertEquals(SpeakerPhase.PAUSED to Interruption.NO_OUTPUT, phase to Speaker.status.value.interruption)
            waitFor("Headphones disconnected. Choose where to play.")
            screenshot("headphones-gone")
            until("the report") { sharing.state == "no_output" }
            assertSilent("from the loudspeaker")

            connected = listOf(Headphones(9002, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, null))
            onMain { output.devicesChanged() }
            Thread.sleep(800)
            assertEquals("plugging in again is not an answer", SpeakerPhase.PAUSED, phase)

            tap("Choose output")
            tap("Phone speaker")
            untilPlaying()
            assertEquals(2L, sharing.streams)
            until("the report") { laptop.reports.last().output == "speaker" }
        } finally {
            onMain { Speaker.stop() }
            output.headphones = real
        }
    }

    @Test
    fun anotherAppPausesOrEndsPlayback() {
        fun request(kind: Int) = AudioFocusRequest.Builder(kind)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
            .setOnAudioFocusChangeListener { }.build()
        open()
        play()
        val short = request(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        onMain { audio.requestAudioFocus(short) }
        waitFor("Interrupted")
        assertEquals(SpeakerPhase.PAUSED to Interruption.OTHER_APP, phase to Speaker.status.value.interruption)
        assertSilent("during the pause")
        onMain { audio.abandonAudioFocusRequest(short) }
        untilPlaying()

        val music = request(AudioManager.AUDIOFOCUS_GAIN)
        onMain { audio.requestAudioFocus(music) }
        assertOver()
        assertEquals("focus", Speaker.status.value.ended?.reason)
        onMain { audio.abandonAudioFocusRequest(music) }
        Thread.sleep(800)
        assertEquals("nothing may start again by itself", SpeakerPhase.IDLE, phase)
    }

    /** For a call, Android first takes the output away and only then says that the phone is ringing. */
    @Test
    fun aCallIsNamedEvenIfAndroidReportsItLate() {
        val output = Speaker.output(context)
        val real = output.mode
        val ringing = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).build())
            .setOnAudioFocusChangeListener { }.build()
        try {
            output.mode = { AudioManager.MODE_NORMAL }
            open()
            play()
            onMain { audio.requestAudioFocus(ringing) }
            until("the pause") { phase == SpeakerPhase.PAUSED }
            output.mode = { AudioManager.MODE_RINGTONE }
            until("the call") { Speaker.status.value.interruption == Interruption.CALL && sharing.state == "call" }
            assertSilent("during the call")
            onMain { audio.abandonAudioFocusRequest(ringing) }
            untilPlaying()
        } finally {
            onMain { audio.abandonAudioFocusRequest(ringing) }
            output.mode = real
        }
    }

    @Test
    fun theVolumeIsThatOfThePhone() {
        val before = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        open()
        play()
        try {
            onMain { Speaker.output(context).setVolume(0) }
            waitFor("Volume off")
            until("the report") { laptop.reports.last().volume == 0 }
            assertSilent("with the volume at zero")
            onMain { Speaker.output(context).setVolume(100) }
            untilPlaying()
            assertEquals(audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC), audio.getStreamVolume(AudioManager.STREAM_MUSIC))
        } finally {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, before, 0)
        }
    }

    /** Every sound plays, is silent while muted, and is still chosen in the next session. */
    @Test
    fun boostAndMovieKeepEveryPromiseOfSpeakerMode() {
        val output = Speaker.output(context)
        try {
            open()
            play()
            tap("Volume and output")
            waitFor("Sound")
            screenshot("sound")
            for ((name, preset) in listOf("Volume Boost" to SoundPreset.BOOST, "Movie" to SoundPreset.MOVIE)) {
                tap(name)
                until("the choice") { output.sound.preset == preset }
                assertEquals("stored for the loudspeaker", preset, store.sound(headphones = false).preset)
                assertEquals("headphones keep their own", SoundPreset.ORIGINAL, store.sound(headphones = true).preset)
                // The pretend laptop's sound has the value 8000. Movie makes it softer, so there only "some sound" counts.
                val boosted = 8000 / 32768f * 2f * output.gain
                fun untilHeard() = until("sound with $name") {
                    val now = level()
                    phase == SpeakerPhase.PLAYING && sharing.state == "playing" && if (preset == SoundPreset.BOOST) now > boosted * 0.9f && now < boosted * 1.1f else now > 0
                }
                untilHeard()
                repeat(3) {
                    onMain { Speaker.setMuted(context, true) }
                    assertSilent("while muted with $name")
                    onMain { Speaker.setMuted(context, false) }
                    untilHeard()
                }
            }
            println("Movie on this emulator: ${Speaker.numbers}")
            onMain { Speaker.stop() }
            assertOver()
            assertEquals(SoundPreset.MOVIE, output.sound.preset)
        } finally {
            onMain { output.setSound(SoundPreset.ORIGINAL, SoundSetting.DEFAULT_BOOST_DB) }
        }
    }

    @Test
    fun playbackEndsWithItsService() {
        open()
        play()
        context.stopService(Intent(context, SpeakerService::class.java))
        assertOver()
    }

    /** The app hears of a change after Android has ended the service, but before the service knows it. */
    @Test
    fun aLateChangeDoesNotBringTheNotificationBack() {
        open()
        play()
        onMain {
            Speaker.setMuted(context, true)
            context.stopService(Intent(context, SpeakerService::class.java))
        }
        assertOver()
        Thread.sleep(500)
        assertEquals("notifications", 0, notifications.activeNotifications.size)
    }

    @Test
    fun playbackGoesOnWithTheScreenOff() {
        open()
        play()
        shell("input keyevent KEYCODE_SLEEP")
        Thread.sleep(3000)
        val reports = laptop.reports.size
        Thread.sleep(3000)
        assertTrue("the phone stopped reporting", laptop.reports.size >= reports + 2)
        assertEquals("playing", sharing.state)
        until("sound with the screen off") { heardLevel() }
        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
    }

    @Test
    fun changingTheModeStartsNothing() {
        store.speakerMode = null
        store.askForMode = true
        window = androidx.test.core.app.ActivityScenario.launch(MainActivity::class.java)
        waitFor("How do you want to use this phone?")
        screenshot("choose")
        Thread.sleep(500)
        assertTrue("connected before the choice", laptop.hellos.isEmpty())
        tap("Speaker")
        until("the phone to be ready for invitations") { Speaker.status.value.linked }
        assertEquals(true, store.speakerMode)
        assertFalse(store.askForMode)
        assertEquals(SpeakerPhase.IDLE, phase)

        tap("Microphone")
        waitFor("Sensitivity")
        until("the phone to leave") { !Speaker.status.value.linked }
        assertTrue(MicService.state.value is SessionState.Stopped)
        tap("Speaker")
        waitFor("Volume and output")

        val session = play()
        assertFalse("the switch during a session", shows("Microphone"))
        MicService.start(context)                          // the command itself, without any button
        Thread.sleep(800)
        assertTrue("both directions at once", MicService.state.value is SessionState.Stopped)
        assertEquals(session, Speaker.session)
    }

    private companion object {
        const val ONE = "0123456789abcdef0123456789abcdef"
        const val TWO = "fedcba9876543210fedcba9876543210"
    }
}
