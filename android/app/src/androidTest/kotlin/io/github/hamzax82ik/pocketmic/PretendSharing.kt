package io.github.hamzax82ik.pocketmic

import android.content.Context
import io.github.hamzax82ik.pocketmic.core.FakeLaptop
import io.github.hamzax82ik.pocketmic.core.Mark
import io.github.hamzax82ik.pocketmic.core.MessageType
import io.github.hamzax82ik.pocketmic.core.SessionName
import java.io.Closeable
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals

/**
 * A laptop on the phone itself that shares a made-up tone, like the real program: it starts a new
 * stream after every pause and every lost connection, and it returns the marks of Unmute.
 */
internal class PretendSharing : Closeable {
    val laptop = FakeLaptop(LaptopIdentity.tls)

    /** The session that the user of the laptop has agreed to. Without it, nothing is sent. */
    @Volatile var approved: String? = null
    @Volatile private var open = true
    @Volatile var streams = 0L
        private set
    private var connections = 0
    private var returned = 0

    init {
        thread(isDaemon = true) {
            var wasOpening = false
            while (open) {
                Thread.sleep(10)
                val session = approved ?: continue
                val state = laptop.reports.lastOrNull()?.takeIf { it.session == session }?.state ?: continue
                val connection = laptop.hellos.size
                if (state == "opening" && (!wasOpening || connection != connections)) laptop.start(session, ++streams)
                wasOpening = state == "opening"
                connections = connection
                if (state in PAUSES) continue
                laptop.marks.drop(returned).forEach { mark: Mark -> laptop.returnMark(mark); returned++ }
                if (streams > 0) laptop.sound(SOUND, stream = streams)
            }
        }
    }

    /** The sessions that the phone asked for with Start. */
    val requests get() = laptop.received(MessageType.ASK, SessionName.serializer()).map { it.session }

    /** The invitations that were accepted with Play. */
    val accepted get() = laptop.received(MessageType.ACCEPT, SessionName.serializer()).map { it.session }
    val state get() = laptop.reports.lastOrNull()?.state

    override fun close() {
        open = false
        laptop.close()
    }

    companion object {
        private val PAUSES = setOf("call", "focus", "no_output")
        private const val SOUND = 8000

        /** The level of the made-up sound after the volume of this phone. At a third of the volume that is only 0.006. */
        fun isHeard(level: Float, context: Context): Boolean {
            val expected = SOUND / 32768f * Speaker.output(context).gain
            return expected > 0 && level > expected * 0.9f && level < expected * 1.1f
        }

        /** Listens the whole time, because the meter on the screen takes some of the values away. */
        fun assertSilent(what: String, ms: Long) {
            repeat(3) { Speaker.level(); Thread.sleep(10) }          // from the moment before the silence
            val end = System.nanoTime() + ms * 1_000_000
            while (System.nanoTime() < end) {
                assertEquals("sound $what", 0f, Speaker.level())
                Thread.sleep(2)
            }
        }
    }
}
