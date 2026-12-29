package io.github.hamzax82ik.pocketmic.core

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import kotlin.concurrent.thread
import kotlin.concurrent.withLock
import kotlinx.serialization.KSerializer

/**
 * Plays the laptop's part of protocol/v2.md, so that tests decide what is sent and when.
 * Shared by the tests on the PC and the tests on an Android device.
 */
class FakeLaptop(private val tls: SSLContext) : Closeable {
    private val address = InetAddress.getByName("127.0.0.1")
    private var server = ServerSocket(0, 8, address)
    private val sockets = CopyOnWriteArrayList<Socket>()
    val port = server.localPort
    val hellos = CopyOnWriteArrayList<SpeakerHello>()
    val frames = CopyOnWriteArrayList<Frame>()
    @Volatile var answer: ByteArray = READY
    @Volatile var beforeReady: () -> Unit = {}
    @Volatile private var output: OutputStream? = null
    private var sequence = 0
    private val writing = Any()

    init { accept() }

    private fun accept() {
        val on = server
        thread(isDaemon = true) {
            try {
                while (true) {
                    val raw = on.accept()
                    sockets += raw
                    thread(isDaemon = true) { serve(raw) }
                }
            } catch (_: IOException) {
            }
        }
    }

    private fun serve(raw: Socket) {
        try {
            val socket = tls.socketFactory.createSocket(raw, "x", 0, true) as SSLSocket
            socket.useClientMode = false
            val reader = FrameReader(socket.inputStream, speakerMode = true)
            hellos += Messages.decode(SpeakerHello.serializer(), reader.read() ?: return)
            beforeReady()
            socket.outputStream.write(answer)
            output = socket.outputStream
            while (true) {
                val frame = reader.read() ?: return
                if (frame.type == MessageType.PING) {
                    val ping = Messages.decode(Ping.serializer(), frame)
                    if (ping.reply) send(MessageType.PING, Ping.serializer(), Ping(ping.id, false))
                } else {
                    frames += frame
                }
            }
        } catch (_: IOException) {
        }
    }

    fun <T> send(type: Int, serializer: KSerializer<T>, message: T) = write(Messages.encode(type, serializer, message))

    private fun write(data: ByteArray) = synchronized(writing) {
        try {
            output!!.write(data)
        } catch (_: IOException) {
            // The phone has closed the connection. The test looks at what the phone does.
        }
    }

    private var network: OutputStream? = null
    private val onTheWay = ByteArrayOutputStream()

    /** From now on, everything that is sent stays on its way, in its order, until [deliver]. */
    fun delay() = synchronized(writing) {
        network = output
        output = onTheWay
    }

    fun deliver() = synchronized(writing) {
        output = network
        write(onTheWay.toByteArray())
        onTheWay.reset()
    }

    fun start(session: String, stream: Long = 1) {
        sequence = 0
        send(MessageType.START, StartSound.serializer(), StartSound(session, stream, "pcm16", 48000, 2, 10))
    }

    fun ask(session: String) = send(MessageType.ASK, SessionName.serializer(), SessionName(session))
    fun hold(session: String, reason: String) = send(MessageType.HOLD, SessionReason.serializer(), SessionReason(session, reason))
    fun end(session: String, reason: String) = send(MessageType.END, SessionReason.serializer(), SessionReason(session, reason))
    fun returnMark(mark: Mark) = send(MessageType.MARK, Mark.serializer(), mark)

    /** Sends frames at once. Every sample has the same value, so a test can recognize them later. */
    fun sound(value: Int, count: Int = 1, stream: Long = 1) = repeat(count) {
        val payload = ByteBuffer.allocate(16 + SoundFrame.PAIRS * 4)
        payload.putInt(stream.toInt()).putInt(sequence).putLong(sequence * 480L)
        sequence++
        payload.order(ByteOrder.LITTLE_ENDIAN)
        repeat(SoundFrame.PAIRS * 2) { payload.putShort(value.toShort()) }
        write(encodeFrame(MessageType.SOUND, payload.array()))
    }

    inline fun <reified T> received(type: Int, serializer: KSerializer<T>): List<T> =
        frames.filter { it.type == type }.map { Messages.decode(serializer, it) }

    val reports get() = received(MessageType.REPORT, Report.serializer())
    val marks get() = received(MessageType.MARK, Mark.serializer())
    val ends get() = received(MessageType.END, SessionReason.serializer())

    fun cut() = sockets.forEach { it.close() }

    fun goOffline() {
        server.close()
        cut()
    }

    fun comeBack() {
        server = ServerSocket(port, 8, address)
        accept()
    }

    override fun close() = goOffline()

    companion object {
        val READY = Messages.encode(MessageType.READY, SpeakerReady.serializer(), SpeakerReady(2, "speaker", "Test laptop"))
    }
}

/**
 * A pretend loudspeaker. Like a real one it holds some sound back and plays it at its own speed.
 * [heard] is what a person in the room would have heard, 10 ms per entry.
 */
class PretendSpeaker(private val bufferedBlocks: Int = 4) : SoundOut {
    class Heard(val at: Long, val value: Int)

    private val waiting = ArrayDeque<ShortArray>()
    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private var silent = true
    private var open = true
    @Volatile override var playedPairs = 0L
        private set
    @Volatile var isClosed = false
        private set
    @Volatile var writes = 0
        private set
    override val delayMs = bufferedBlocks * 10
    val heard = CopyOnWriteArrayList<Heard>()

    init {
        thread(isDaemon = true) {
            var next = System.nanoTime()
            while (true) {
                next += 10_000_000
                val wait = next - System.nanoTime()
                if (wait > 0) Thread.sleep(wait / 1_000_000, (wait % 1_000_000).toInt())
                lock.withLock {
                    if (!open) return@thread
                    val block = waiting.removeFirstOrNull()
                    if (block != null) {
                        playedPairs += block.size / 2
                        heard += Heard(System.nanoTime(), if (silent) 0 else block[block.size / 2].toInt())
                    }
                    changed.signalAll()
                }
            }
        }
    }

    override fun write(samples: ShortArray) = lock.withLock {
        while (open && waiting.size >= bufferedBlocks) changed.await(100, TimeUnit.MILLISECONDS)
        waiting.addLast(samples.copyOf())
        writes++
        Unit
    }

    override fun setSilent(silent: Boolean) = lock.withLock { this.silent = silent }
    override fun flush() = lock.withLock { waiting.clear() }

    override fun close() = lock.withLock {
        open = false
        isClosed = true
        changed.signalAll()
    }
}
