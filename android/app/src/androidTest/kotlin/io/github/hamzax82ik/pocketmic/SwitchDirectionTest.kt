package io.github.hamzax82ik.pocketmic

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import io.github.hamzax82ik.pocketmic.core.FakeReceiver
import io.github.hamzax82ik.pocketmic.core.MessageType
import io.github.hamzax82ik.pocketmic.core.SessionState
import io.github.hamzax82ik.pocketmic.core.SpeakerPhase
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * From microphone to speaker and back, as fast as the app allows. Nothing of one direction may reach
 * the other one: no open microphone, no muted voice, no Mute, no notification. The microphone and the
 * laptops are pretend ones.
 */
class SwitchDirectionTest {
    @get:Rule
    val permissions: GrantPermissionRule = GrantPermissionRule.grant(
        Manifest.permission.RECORD_AUDIO,
        *(if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.POST_NOTIFICATIONS) else emptyArray()),
    )

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val store = PairingStore(context)
    private val receiver = FakeReceiver(LaptopIdentity.tls) { FakeReceiver.ready(it) }
    private val sharing = PretendSharing()
    private val microphones = CopyOnWriteArrayList<PretendMicrophone>()
    private var speech = VOICE

    /** "Speaks" one number all the time instead of recording anybody. */
    private inner class PretendMicrophone : Microphone {
        private val released = CountDownLatch(1)
        @Volatile var stopped = false
        lateinit var onUnproven: () -> Unit
        override val sampleRate = 48000

        override fun start(onFrame: (ShortArray) -> Unit, onSilenced: (Boolean) -> Unit, onFailed: () -> Unit, onUnproven: () -> Unit) {
            this.onUnproven = onUnproven
            thread(isDaemon = true) {
                while (!stopped) {
                    synchronized(this@SwitchDirectionTest) { onFrame(ShortArray(480) { speech }) }
                    Thread.sleep(10)
                }
            }
        }

        override fun stop() { stopped = true; released.countDown() }
        override fun awaitReleased(ms: Long) = released.await(ms, TimeUnit.MILLISECONDS)
    }

    private fun laptop(port: Int) = PairedLaptop("Test", listOf("127.0.0.1"), port, LaptopIdentity.fingerprint, "secret", null)

    @Before
    fun prepare() {
        store.gainDb = 0f
        store.speakerMode = false
        store.askForMode = false
        assertTrue(store.save(laptop(receiver.port)))
        MicService.openMicrophone = { _, _ -> PretendMicrophone().also { microphones += it } }
    }

    @After
    fun cleanUp() {
        onMain { Speaker.stop() }
        MicService.stop(context)
        until("the end") { MicService.state.value is SessionState.Stopped && Speaker.session == null }
        MicService.openMicrophone = { rates, noiseSuppression -> AudioCapture.open(rates, noiseSuppression) }
        receiver.close()
        sharing.close()
        store.forget()
        store.speakerMode = null
    }

    private fun onMain(action: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(action)

    private fun until(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!condition()) {
            assertTrue("Timed out: $what. Microphone: ${MicService.state.value}, speaker: ${Speaker.status.value}", System.nanoTime() < end)
            Thread.sleep(5)
        }
    }

    private fun say(value: Short) = synchronized(this) { speech = value }

    /** Every different number that the laptop has received as sound from the microphone. */
    private fun heard() = receiver.frames.filter { it.type == MessageType.AUDIO }.flatMap { frame ->
        val data = ByteBuffer.wrap(frame.payload).order(ByteOrder.LITTLE_ENDIAN)
        data.position(12)
        List((frame.payload.size - 12) / 2) { data.short }.distinct()
    }.toSet()

    private fun startSpeaker() {
        Speaker.use(context, laptop(sharing.laptop.port), visible = false)
        Speaker.start(context)
    }

    private fun live(voice: Short) {
        until("the microphone to be live") { MicService.state.value is SessionState.Live }
        assertFalse("the microphone began muted", MicService.muted.value || MicService.unproven.value || receiver.hellos.last().muted)
        until("the voice") { voice in heard() }
    }

    @Test
    fun fastSwitchesKeepBothDirectionsApart() = ActivityScenario.launch(MainActivity::class.java).use {
        MicService.start(context)
        repeat(4) { round ->
            live((VOICE + round).toShort())
            // The microphone ends muted, by the user or because the phone cannot prove how old its sound is.
            if (round % 2 == 0) MicService.setMuted(context, true) else microphones.last().onUnproven()
            until("the mute") { MicService.state.value is SessionState.Muted }
            assertEquals(round % 2 == 1, MicService.unproven.value)
            say(SECRET)
            Thread.sleep(100)
            MicService.stop(context)
            until("stop") { MicService.state.value is SessionState.Stopped }
            onMain(::startSpeaker)                         // at once
            assertTrue("the microphone still runs", microphones.last().stopped)

            until("the request") { Speaker.session != null && sharing.requests.lastOrNull() == Speaker.session }
            sharing.approved = Speaker.session
            until("sound") { Speaker.status.value.phase == SpeakerPhase.PLAYING && PretendSharing.isHeard(Speaker.level(), context) }
            assertFalse("the microphone's mute came along", Speaker.status.value.muted)
            until("one notification") { notifications.activeNotifications.size == 1 }
            onMain { Speaker.setMuted(context, true) }
            PretendSharing.assertSilent("while muted", 200)
            assertEquals("a microphone was opened during playback", round + 1, microphones.size)

            say((VOICE + round + 1).toShort())
            onMain { Speaker.stop() }
            assertEquals("sound after Stop", 0f, Speaker.level())
            until("the end of playback") { Speaker.session == null }
            // The phone remembers where it found its laptop. A real one has one address for both directions,
            // but here there are two pretend ones. Without this line, the microphone would call the wrong one.
            assertEquals("the remembered laptop", sharing.laptop.port, store.load()?.port)
            store.rememberAddress("127.0.0.1", receiver.port)
            MicService.start(context)                      // at once
        }
        live((VOICE + 4).toShort())
        assertEquals("Speaker.status", SpeakerPhase.IDLE, Speaker.status.value.phase)
        MicService.stop(context)
        until("stop") { MicService.state.value is SessionState.Stopped }
        assertEquals("only the voice of the unmuted times", List(5) { (VOICE + it).toShort() }.toSet(), heard())
        until("no notification") { notifications.activeNotifications.isEmpty() }
    }

    @Test
    fun aRunningDirectionRefusesTheOtherOne() = ActivityScenario.launch(MainActivity::class.java).use {
        MicService.start(context)
        live(VOICE)
        onMain(::startSpeaker)
        Thread.sleep(500)
        assertNull("playback beside the microphone", Speaker.session)
        assertTrue(sharing.laptop.hellos.isEmpty() && MicService.state.value is SessionState.Live)
        MicService.stop(context)
        until("stop") { MicService.state.value is SessionState.Stopped }

        onMain(::startSpeaker)
        until("the request") { sharing.requests.isNotEmpty() }
        val session = Speaker.session
        onMain { MicService.start(context) }
        Thread.sleep(500)
        assertEquals("a microphone beside playback", 1, microphones.size)
        assertTrue(MicService.state.value is SessionState.Stopped && Speaker.session == session)
    }

    private companion object {
        const val VOICE: Short = 1000
        const val SECRET: Short = 9999
    }
}
