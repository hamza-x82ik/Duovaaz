package io.github.hamzax82ik.pocketmic

import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import io.github.hamzax82ik.pocketmic.core.SpeakerPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Two parts, with a new process in between. A session must not come back by itself, but the mode is remembered. */
class SpeakerRestartTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val store = PairingStore(context)

    @Test
    fun leave() {
        assertTrue(store.save(PairedLaptop("HP ZBook", listOf("192.0.2.10"), 8765, ByteArray(32) { 7 }, "secret", null)))
        ActivityScenario.launch(MainActivity::class.java).use { window ->
            window.onActivity {
                store.speakerMode = true
                Speaker.use(context, store.load(), true)
                Speaker.start(context)
            }
            assertEquals(SpeakerPhase.REQUESTED, Speaker.status.value.phase)
        }
        // This process ends now, in the middle of the session.
    }

    @Test
    fun comeBack() {
        assertEquals(true, store.speakerMode)
        assertEquals("HP ZBook", store.load()?.name)
        ActivityScenario.launch(MainActivity::class.java).use {
            Thread.sleep(1500)
            assertEquals(SpeakerPhase.IDLE, Speaker.status.value.phase)
            assertEquals(null, Speaker.session)
            assertTrue(context.getSystemService(NotificationManager::class.java).activeNotifications.isEmpty())
        }
        store.forget()
        store.speakerMode = null
    }
}
