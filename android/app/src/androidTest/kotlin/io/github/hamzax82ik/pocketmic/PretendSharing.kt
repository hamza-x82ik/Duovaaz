package io.github.hamzax82ik.pocketmic

import io.github.hamzax82ik.pocketmic.core.FakeLaptop
import io.github.hamzax82ik.pocketmic.core.Mark
import io.github.hamzax82ik.pocketmic.core.MessageType
import io.github.hamzax82ik.pocketmic.core.SessionName
import java.io.Closeable
import kotlin.concurrent.thread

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
                if (streams > 0) laptop.sound(8000, stream = streams)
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

    private companion object { val PAUSES = setOf("call", "focus", "no_output") }
}
