package io.github.hamzax82ik.pocketmic

import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import io.github.hamzax82ik.pocketmic.core.SpeakerPhase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Speaker mode while the phone is locked with a PIN: the page, the notification, and what must not be possible. */
class SpeakerLockTest : LockedPhone() {
    private val sharing = PretendSharing()
    private val store = PairingStore(context)
    private val status get() = Speaker.status.value

    @Before
    fun pairForSpeaker() {
        assertTrue(store.save(PairedLaptop("HP ZBook", listOf("127.0.0.1"), sharing.laptop.port, LaptopIdentity.fingerprint, "secret", null)))
        store.speakerMode = true
        openApp()
        until("the phone to be ready for invitations") { status.linked }
    }

    @After
    fun stopPlaying() {
        onMain { Speaker.stop() }
        sharing.close()
        store.speakerMode = null
    }

    private fun onMain(action: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(action)
    private fun heardLevel() = PretendSharing.isHeard(Speaker.level(), context)

    private fun play() {
        tap("Start")
        until("the request") { sharing.requests.isNotEmpty() }
        sharing.approved = sharing.requests.last()
        until("sound") { status.phase == SpeakerPhase.PLAYING && heardLevel() }
    }

    private fun assertSilent(how: String) {
        assertTrue("unmuted $how", status.muted)
        PretendSharing.assertSilent(how, 400)
    }

    private fun buttons(): Set<String> = visible().filter { it.packageName == context.packageName && it.isClickable }.map(::inside).toSet()
    private fun inside(node: AccessibilityNodeInfo): String = node.words() + node.children().joinToString("") { inside(it) }

    @Test
    fun thePageMutesAndStopsButUnmuteNeedsThePin() {
        play()
        lock()
        wake()
        waitFor("Unlock")
        waitFor("Playing")
        waitFor("Sound from your laptop")
        assertLaptopIsNotNamed()
        checkButtons("Mute", "Stop", "Unlock")
        assertEquals("all that can be pressed", setOf("Mute", "Stop", "Unlock"), buttons())
        screenshot("speaker-page")

        tap("Mute")
        until("the mute") { status.muted }
        waitFor("Your laptop is still sharing.")
        assertSilent("after Mute")
        screenshot("speaker-page-muted")
        onMain { Speaker.setMuted(context, false) }        // the command itself, without any button
        assertSilent("by the command")
        tap("Unmute")
        until("Android's question for the PIN") { shows("Emergency") }
        enterPin("9999")
        Thread.sleep(1500)
        assertSilent("with a wrong PIN")
        enterPin(PIN)
        until("the unlocked phone") { !keyguard.isKeyguardLocked }
        until("sound") { !status.muted && heardLevel() }
    }

    @Test
    fun theNotificationHasTheSameButtonsAndHidesTheLaptop() {
        play()
        shell("input keyevent KEYCODE_HOME")
        until("the home screen") { !appIsOpen() }
        lock()
        wake()
        waitFor("Playing")
        assertLaptopIsNotNamed()
        openCard("Playing")
        assertLaptopIsNotNamed()
        checkButtons("Mute", "Stop")
        screenshot("speaker-notification")
        tap("Mute")
        until("the mute") { status.muted }
        assertSilent("after Mute")
        tap("Stop")
        until("the end") { Speaker.session == null }
        assertTrue("the phone was unlocked", keyguard.isKeyguardLocked)
    }

    @Test
    fun aLockedPhoneCannotBeInvited() {
        lock()
        wake()
        until("the phone to leave") { !status.linked }
        val hellos = sharing.laptop.hellos.size
        Thread.sleep(1500)
        assertEquals("a locked phone called the laptop", hellos, sharing.laptop.hellos.size)
        assertFalse(appIsOpen())
        onMain { Speaker.accept(context, null) }           // the command itself, without any button
        assertEquals(null, Speaker.session)
        assertTrue(sharing.accepted.isEmpty())
    }
}
