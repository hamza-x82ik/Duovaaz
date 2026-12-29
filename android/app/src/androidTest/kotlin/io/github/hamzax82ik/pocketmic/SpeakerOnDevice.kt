package io.github.hamzax82ik.pocketmic

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.os.ParcelFileDescriptor
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import io.github.hamzax82ik.pocketmic.core.SpeakerPhase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule

/**
 * For tests of Speaker mode on an emulator with Android 13. The sound is a made-up tone from a pretend
 * laptop, but it is played by Android's real AudioTrack. The app never gets the permission for the
 * microphone, and every attempt to open one fails the test.
 */
abstract class SpeakerOnDevice {
    @get:Rule
    val permissions: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)

    protected val instrumentation = InstrumentationRegistry.getInstrumentation()!!
    protected val context: Context = ApplicationProvider.getApplicationContext()
    protected val notifications: NotificationManager = context.getSystemService(NotificationManager::class.java)
    internal val store = PairingStore(context)
    internal val sharing = PretendSharing()
    protected val laptop get() = sharing.laptop
    protected var window: ActivityScenario<MainActivity>? = null
    @Volatile private var microphoneWasOpened = false

    @Before
    fun pair() {
        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
        assertTrue(store.save(PairedLaptop("HP ZBook", listOf("127.0.0.1"), laptop.port, LaptopIdentity.fingerprint, "secret", null)))
        store.speakerMode = true
        store.askForMode = false
        MicService.openMicrophone = { _, _ -> microphoneWasOpened = true; null }
    }

    @After
    fun cleanUp() {
        onMain { Speaker.stop() }
        until("the end") { Speaker.session == null }
        window?.close()
        MicService.openMicrophone = { rates, noiseSuppression -> AudioCapture.open(rates, noiseSuppression) }
        sharing.close()
        store.forget()
        store.speakerMode = null
        assertFalse("Speaker mode has opened the microphone", microphoneWasOpened)
    }

    protected fun onMain(action: () -> Unit) = instrumentation.runOnMainSync(action)

    protected fun open() {
        window = ActivityScenario.launch(MainActivity::class.java)
        until("the phone to be ready for invitations") { Speaker.status.value.linked }
    }

    /** Start on the phone, approval on the laptop, sound. */
    protected fun play(): String {
        val before = sharing.requests.size                 // an earlier session of the same test
        tap("Start")
        until("the request") { sharing.requests.size > before }
        val session = sharing.requests.last()
        sharing.approved = session
        untilPlaying()
        return session
    }

    /** "playing" is only reported after Android's hardware clock has moved. */
    protected fun untilPlaying() {
        until("sound") { phase == SpeakerPhase.PLAYING && sharing.state == "playing" }
        until("the level that this volume lets through") { heardLevel() }
    }

    protected val phase get() = Speaker.status.value.phase

    protected fun level() = Speaker.level()
    protected fun heardLevel() = PretendSharing.isHeard(level(), context)
    protected fun assertSilent(what: String, ms: Long = 500) = PretendSharing.assertSilent(what, ms)

    protected fun shell(command: String): String {
        val output = instrumentation.uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(output).use { it.readBytes().decodeToString() }
    }

    /** For people to look at. The build job collects the files. */
    protected fun screenshot(name: String) {
        Thread.sleep(700)
        shell("screencap -p /data/local/tmp/pocketmic-speaker-$name.png")
    }

    // ---------- The screen ----------

    private fun nodes(): List<AccessibilityNodeInfo> {
        val found = mutableListOf<AccessibilityNodeInfo>()
        val waiting = ArrayDeque(listOfNotNull(instrumentation.uiAutomation.rootInActiveWindow))
        while (waiting.isNotEmpty()) {
            val node = waiting.removeFirst()
            if (!node.refresh()) continue                  // Android may hand out an old copy
            found += node
            for (i in 0 until node.childCount) node.getChild(i)?.let { waiting += it }
        }
        return found
    }

    protected fun shows(words: String) = nodes().any { it.text?.toString()?.trim() == words }
    protected fun waitFor(words: String) = until("\"$words\" on the screen") { shows(words) }

    protected fun tap(words: String) {
        var button: AccessibilityNodeInfo? = null
        until("the button \"$words\"") {
            button = nodes().firstOrNull { it.text?.toString()?.trim() == words }
            // The old copy of a switch may still say "chosen", and a chosen side cannot be pressed.
            while (button?.isClickable == false) button = button?.parent?.takeIf { it.refresh() }
            button != null
        }
        assertTrue("$words cannot be pressed", button!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    protected fun until(what: String, seconds: Long = 10, condition: () -> Boolean) {
        val end = System.nanoTime() + seconds * 1_000_000_000
        while (!condition()) {
            if (System.nanoTime() > end) {
                shell("screencap -p /data/local/tmp/pocketmic-failed.png")
                throw AssertionError("Timed out: $what. Phone: ${Speaker.status.value}. Last report: ${sharing.state}. On the screen: ${nodes().mapNotNull { it.text }}")
            }
            Thread.sleep(20)
        }
    }

    /** The notification and the sound are gone, and the service too. */
    protected fun assertOver() {
        until("the end") { phase == SpeakerPhase.IDLE }
        until("the notification to go") { notifications.activeNotifications.isEmpty() }
        assertEquals(0f, level())
        until("the service to end") { "SpeakerService" !in shell("dumpsys activity services ${context.packageName}") }
    }
}
