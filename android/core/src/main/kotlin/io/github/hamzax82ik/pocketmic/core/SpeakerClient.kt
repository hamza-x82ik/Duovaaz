package io.github.hamzax82ik.pocketmic.core

import java.io.IOException
import java.net.Socket
import java.security.SecureRandom
import java.util.EnumSet
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread
import kotlin.concurrent.withLock

enum class SpeakerPhase {
    /** No session. Nothing plays. */
    IDLE,

    /** This phone asked. The laptop's user has not answered yet. */
    REQUESTED,

    /** The laptop asked. Nobody has pressed Play here yet. */
    INVITED,

    /** Both agreed. The first sound is on its way. */
    CONNECTING,

    /** The phone's hardware is playing, or it would if the phone were not muted. */
    PLAYING,

    /** The phone cannot play now, see [SpeakerStatus.interruption]. */
    PAUSED,

    /** The laptop lost its source, or its user chooses another one. */
    NO_SOURCE,

    /** The laptop is out of reach. */
    RECONNECTING,
}

/** Why the phone itself cannot play. The word is the one of protocol/v2.md. */
enum class Interruption(val word: String) {
    CALL("call"),
    NO_OUTPUT("no_output"),
    OTHER_APP("focus"),
}

/** @param reason a word from protocol/v2.md, a code of an ERROR, or "unreachable", "wrong_receiver" or "focus". */
data class SpeakerEnd(val reason: String, val message: String? = null)

data class SpeakerStatus(
    val phase: SpeakerPhase = SpeakerPhase.IDLE,
    /** Has to be given back with an answer, so that a late tap cannot answer a newer question. */
    val session: String? = null,
    val muted: Boolean = false,
    /** The laptop shares, but nothing plays there. */
    val quiet: Boolean = false,
    val interruption: Interruption? = null,
    /** With NO_SOURCE: the source is gone. Otherwise the laptop's user is being asked again. */
    val sourceMissing: Boolean = false,
    val linked: Boolean = false,
    /** When an open question or a lost connection ends the session, in the time of the clock. */
    val endsAt: Long? = null,
    /** Why the last session ended, or null after Stop. */
    val ended: SpeakerEnd? = null,
) {
    val isActive get() = phase != SpeakerPhase.IDLE

    /** Somebody started or accepted this session on the phone. */
    val isOurs get() = isActive && phase != SpeakerPhase.INVITED
}

class SpeakerConfig(
    val fingerprint: ByteArray,
    val deviceId: String,
    val deviceName: String,
    val credential: String,
    val retryDelaysMs: List<Long> = listOf(1000, 2000, 4000, 8000),
    val giveUpAfterMs: Long = 60_000,
    val linkTimeoutMs: Long = 6000,
)

/** Everything Speaker mode needs from Android. */
interface SpeakerHardware {
    @Throws(IOException::class)
    fun open(): SoundOut

    /** The media volume from 0 to 1, as the user sees it on the slider. */
    val volume: Float

    /** How much of the sound this volume lets through, from 0 to 1. Half the slider is much less than half. */
    val gain: Float

    /** "speaker" or "headphones". */
    val output: String

    /** How the user wants to hear it through this output. */
    val sound: SoundSetting get() = SoundSetting()
}

class SpeakerNumbers(
    val buffer: BufferStats?, val firstSoundMs: Int?, val outputMs: Int, val ppm: Int, val roundTripMs: Double, val connections: Int,
    val pauses: DeliveryPauses, val outputUnderruns: Int,
)

/**
 * The phone's side of Speaker mode, see protocol/v2.md. One object lives as long as the app wants
 * to be reachable ([setStandby]) or has a session. It never opens the microphone.
 *
 * All methods can be called from any thread and return at once. Sound is only played after
 * [request] or [accept] on this phone AND a START from the laptop.
 *
 * Threads: "net" connects and reads, "send" writes and "watch" notices a silent link, one of each
 * per connection. "guard" ends sessions that take too long. The player has its own thread.
 */
class SpeakerClient(
    private val config: SpeakerConfig,
    private val connector: Connector,
    private val hardware: SpeakerHardware,
    /** Called in the right order while a lock is held. Must return quickly and must not call back. */
    private val onStatus: (SpeakerStatus) -> Unit,
    private val clock: () -> Long = System::nanoTime,
) {
    private enum class State { IDLE, REQUESTED, INVITED, AGREED, AWAY }

    private val lock = ReentrantLock()
    private val wakeUp = lock.newCondition()

    // Protected by lock.
    private var state = State.IDLE
    private var session: String? = null
    private var standby = false
    private var closed = false
    private var muted = false
    private var hold: String? = null
    private val interruptions = EnumSet.noneOf(Interruption::class.java)
    private var link: Link? = null
    private var dial: Dial? = null
    private var deadline: Long? = null
    private var ended: SpeakerEnd? = null
    private var refusal: ErrorInfo? = null                  // the laptop does not want this phone
    private var retryNow = false
    private var mark = 0L                                    // the newest one that was sent

    /**
     * Sound from a muted time may still be on its way. True from Mute until the laptop has returned a
     * mark that was sent after Unmute. It belongs to the session and not to a stream, because a START
     * can be on its way as well. While it is true, no stream may play.
     */
    private var stale = false
    private var freshFrom = 0L                               // the first mark after the last Unmute
    private var buffer: PlaybackBuffer? = null               // not null means that a stream is running
    private var player: SoundPlayer? = null
    private var netRuns = false
    private var guardRuns = false
    private var connections = 0
    private val delivery = DeliveryWatch()
    private var last = SpeakerStatus()

    @Volatile private var roundTripMs = 0.0

    val status get() = lock.withLock { statusLocked() }

    /** Set after a connection: the name the laptop calls itself. */
    @Volatile var laptopName: String? = null
        private set

    val numbers get() = lock.withLock {
        SpeakerNumbers(buffer?.stats, player?.firstSoundMs, player?.delayMs ?: 0, player?.ppm ?: 0, roundTripMs, connections, delivery.pauses, player?.underruns ?: 0)
    }

    /** What can be heard now, from 0 to 1, after the volume. Zero whenever nothing plays. */
    fun takeLevel(): Float = lock.withLock { player }?.takePeak() ?: 0f

    // ---- What the user and Android do ----

    /** While true, the phone keeps a connection, so that the laptop can deliver an invitation. */
    fun setStandby(on: Boolean) = change {
        if (closed) return@change
        standby = on
        if (on) {
            refusal = null
            runNet()
        } else {
            if (state == State.INVITED) finish("declined", tell = true)
            releaseLink()
        }
    }

    /** The user pressed Start. Returns the name of the new session. */
    fun request(startMuted: Boolean = false): String? = change {
        if (closed || state != State.IDLE) return@change null
        begin(State.REQUESTED, newSession())
        muted = startMuted
        stale = startMuted
        refusal = null
        link?.let(::sendAsk)
        runNet()
        session
    }

    /** The user pressed Play. Returns false if the question is outdated or its time is over. */
    fun accept(session: String?): Boolean = change {
        if (session == null || session != this.session || state != State.INVITED || expire()) return@change false
        state = State.AGREED
        deadline = null
        send(MessageType.ACCEPT, SessionName.serializer(), SessionName(session))
        report()
        sendMark()
        true
    }

    /** The user refused. Does nothing if the question is outdated. */
    fun decline(session: String?) = change {
        if (session == this.session && state == State.INVITED) finish("declined", tell = true)
    }

    /**
     * Ends whatever is going on. Nothing is heard after this method returns.
     * @param why shown to the user, if it was not the user who stopped.
     */
    fun stop(why: SpeakerEnd? = null) = change {
        if (state == State.IDLE) return@change
        finish("stopped", tell = true)
        ended = why
    }

    /**
     * Silences only this phone. The laptop keeps sharing. Works in every state, also while
     * connecting, and stays through a reconnect. Can be repeated.
     */
    fun setMuted(value: Boolean) = change {
        if (muted == value) return@change
        muted = value
        if (value) {
            stale = true
            buffer?.close()
            player?.gateChanged()
        } else {
            freshFrom = mark + 1
            sendMark()
        }
        report()
    }

    /** The phone cannot play. Nothing is captured on the laptop until [resume]. */
    fun interrupt(reason: Interruption) = change {
        if (state == State.IDLE || !interruptions.add(reason)) return@change
        stopSound()
        report()
    }

    fun resume(reason: Interruption) = change {
        if (interruptions.remove(reason)) report()          // the laptop answers with a new START
    }

    /** The volume or the output has changed. */
    fun outputChanged() = change { report() }

    /** Skips the waiting time, for example when Wi-Fi is back. */
    fun retryNow() = lock.withLock {
        retryNow = true
        wakeUp.signalAll()
    }

    /** Ends everything for good. */
    fun close() = change {
        if (state != State.IDLE) finish("stopped", tell = true)
        standby = false
        closed = true
        releaseLink()
    }

    // ---- The session. Everything here runs while the lock is held. ----

    /** Runs a change and tells the app about the new status if it is a different one. */
    private fun <T> change(action: () -> T): T = lock.withLock {
        val result = action()
        publish()
        wakeUp.signalAll()
        result
    }

    private fun publish() {
        val now = statusLocked()
        if (now != last) {
            last = now
            onStatus(now)
        }
    }

    private fun statusLocked(): SpeakerStatus {
        val phase = when (state) {
            State.IDLE -> SpeakerPhase.IDLE
            // Without an output, an approval on the laptop would change nothing. So this comes first.
            State.REQUESTED -> if (interruptions.isEmpty()) SpeakerPhase.REQUESTED else SpeakerPhase.PAUSED
            State.INVITED -> SpeakerPhase.INVITED
            State.AWAY -> SpeakerPhase.RECONNECTING
            State.AGREED -> when {
                interruptions.isNotEmpty() -> SpeakerPhase.PAUSED
                hold != null -> SpeakerPhase.NO_SOURCE
                player?.isProven == true -> SpeakerPhase.PLAYING
                else -> SpeakerPhase.CONNECTING
            }
        }
        return SpeakerStatus(
            phase, session, muted, phase == SpeakerPhase.PLAYING && !muted && player?.isQuiet == true,
            interruptions.firstOrNull(), hold == "source_missing", link != null, deadline, ended,
        )
    }

    private fun begin(next: State, name: String) {
        state = next
        session = name
        muted = false
        hold = null
        interruptions.clear()
        mark = 0
        stale = false
        ended = null
        delivery.clear()
        limit()
    }

    private fun limit() {
        deadline = clock() + config.giveUpAfterMs * 1_000_000
        if (!guardRuns) {
            guardRuns = true
            thread(name = "duovaaz-guard", isDaemon = true) { guard() }
        }
    }

    /**
     * Ends the session if its time is over, and tells whether it did. The guard does this a moment
     * later on its own. Every decision that depends on the time asks here first and does not wait for it.
     */
    private fun expire(): Boolean {
        val end = deadline ?: return false
        if (end - clock() > 0) return false
        finish(if (link == null || state == State.AWAY) "unreachable" else "timeout", tell = true)
        return true
    }

    /**
     * Whatever is still on its way after Unmute is from the muted time. The laptop returns this mark
     * behind it. A laptop whose user has not approved yet ignores it, so START sends another one.
     */
    private fun sendMark() {
        if (!stale || muted || state != State.AGREED) return
        mark++
        send(MessageType.MARK, Mark.serializer(), Mark(session!!, mark))
    }

    private fun finish(reason: String, tell: Boolean, message: String? = null) {
        stopSound()
        if (tell) send(MessageType.END, SessionReason.serializer(), SessionReason(session!!, reason))
        state = State.IDLE
        session = null
        muted = false
        hold = null
        interruptions.clear()
        deadline = null
        // Nobody has to be told about an own Stop or an own no.
        val expected = reason == "stopped" || reason == "replaced" || reason == "declined" && tell
        ended = if (expected) null else SpeakerEnd(reason, message)
        releaseLink()
    }

    private fun stopSound() {
        buffer?.end()
        buffer = null
        player?.stop()
        player = null
    }

    private fun startSound(start: StartSound) {
        if (start.codec != "pcm16" || start.sampleRate != SoundFrame.RATE || start.channels != 2 || start.frameMs != 10) {
            return finish("failed", tell = true, message = "The laptop uses an unknown sound format.")
        }
        stopSound()
        hold = null
        delivery.restart()
        val fresh = PlaybackBuffer(start.stream, open = !muted && !stale, BufferOptions.LEARNING)
        buffer = fresh
        lateinit var mine: SoundPlayer
        mine = SoundPlayer(
            fresh, hardware::open, { hardware.gain }, { hardware.sound },
            onProof = { change { if (player === mine) report() } },
            onFailure = {
                change { if (player === mine) finish("failed", tell = true, message = it.message) }
            },
        )
        player = mine
    }

    /** Ends questions without an answer and connections that do not return. */
    private fun guard() = lock.withLock {
        while (true) {
            val end = deadline ?: break
            if (expire()) publish() else wakeUp.awaitNanos((end - clock()).coerceIn(1, 200_000_000))
        }
        guardRuns = false
    }

    private fun report() {
        val name = session ?: return
        if (state != State.REQUESTED && state != State.AGREED) return
        val playing = player
        val stats = buffer?.stats
        val word = when {
            interruptions.isNotEmpty() -> interruptions.first().word
            playing?.isProven != true -> "opening"
            muted -> "muted"
            playing.isQuiet -> "quiet"
            else -> "playing"
        }
        send(
            MessageType.REPORT, Report.serializer(),
            Report(
                name, word, muted, hardware.output, (hardware.volume * 100).toInt().coerceIn(0, 100), stats?.depthMs ?: 0,
                playing?.delayMs ?: 0, playing?.firstSoundMs ?: 0, stats?.lostFrames ?: 0,
                stats?.underflows ?: 0, stats?.droppedMs ?: 0, playing?.ppm ?: 0,
            ),
        )
    }

    private fun sendAsk(to: Link) {
        to.send(Messages.encode(MessageType.ASK, SessionName.serializer(), SessionName(session!!)))
        report()
    }

    private fun <T> send(type: Int, serializer: kotlinx.serialization.KSerializer<T>, message: T) {
        link?.send(Messages.encode(type, serializer, message))
    }

    private fun receive(from: Link, frame: Frame) = change {
        if (link !== from) return@change
        expire()                                             // a START that comes too late finds no session
        when (frame.type) {
            MessageType.ASK -> {
                val name = Messages.decode(SessionName.serializer(), frame).session
                if (name.length != 32) throw ProtocolException("The session has no valid name")
                when {
                    // Only somebody who is looking at the app can be asked.
                    state == State.IDLE && standby || state == State.INVITED -> begin(State.INVITED, name)
                    state == State.IDLE -> from.send(Messages.encode(MessageType.END, SessionReason.serializer(), SessionReason(name, "busy")))
                    // Both asked at once. The laptop takes back its own question.
                }
            }
            MessageType.START -> {
                val start = Messages.decode(StartSound.serializer(), frame)
                if (start.session != session || interruptions.isNotEmpty()) return@change
                if (state == State.REQUESTED) {
                    state = State.AGREED
                    deadline = null
                }
                if (state == State.AGREED) {
                    startSound(start)
                    report()
                    sendMark()
                }
            }
            MessageType.SOUND -> {
                delivery.arrived(System.nanoTime())
                buffer?.write(SoundFrame.parse(frame.payload))
            }
            MessageType.MARK -> {
                val answer = Messages.decode(Mark.serializer(), frame)
                // An older mark is from before another Mute.
                if (answer.session == session && !muted && stale && answer.mark in freshFrom..mark) {
                    stale = false
                    buffer?.open()
                }
            }
            MessageType.HOLD -> {
                val message = Messages.decode(SessionReason.serializer(), frame)
                if (message.session != session || state != State.AGREED) return@change
                stopSound()
                hold = message.reason
                report()
            }
            MessageType.END -> {
                val message = Messages.decode(SessionReason.serializer(), frame)
                if (message.session == session && state != State.IDLE) finish(message.reason, tell = false)
            }
            else -> throw ProtocolException("Unexpected message ${frame.type}")
        }
    }

    // ---- The connection ----

    private fun runNet() {
        retryNow = true
        wakeUp.signalAll()
        if (netRuns) return
        netRuns = true
        thread(name = "duovaaz-net", isDaemon = true) { net() }
    }

    private fun wanted() = !closed && refusal == null && (standby || state != State.IDLE)

    /** Says goodbye to the laptop if neither a session nor the open app needs the connection. */
    private fun releaseLink() {
        if (wanted()) return
        link?.finish()
        if (link == null) dial?.cancel()
    }

    private fun net() {
        var failures = 0
        while (true) {
            val attempt = lock.withLock {
                if (!wanted()) {
                    netRuns = false
                    return
                }
                retryNow = false
                Dial { ((deadline ?: Long.MAX_VALUE) - clock()).coerceAtLeast(0) / 1_000_000 }.also { dial = it }
            }
            val before = lock.withLock { connections }
            var current: Link? = null
            try {
                current = Link(attempt.own(connector.connect(attempt)))
                val reader = greet(current)
                while (true) handle(current, reader.read() ?: break)
            } catch (e: Refused) {
                change {
                    if (!e.info.retry) {
                        refusal = e.info
                        if (state != State.IDLE) finish(e.info.code, tell = false, message = e.info.message)
                    }
                }
            } catch (_: WrongReceiverException) {
                change {
                    refusal = ErrorInfo("wrong_receiver", "", false)
                    if (state != State.IDLE) finish("wrong_receiver", tell = false)
                }
            } catch (_: IOException) {
            } finally {
                current?.close()
                attempt.cancel()
                current?.let(::lost)
            }
            lock.withLock {
                if (connections > before) failures = 0
                var left = TimeUnit.MILLISECONDS.toNanos(config.retryDelaysMs[minOf(failures, config.retryDelaysMs.size - 1)])
                failures++
                while (!retryNow && wanted() && left > 0) left = wakeUp.awaitNanos(left)
            }
        }
    }

    /** TLS, HELLO and READY. Afterwards the connection counts as working. */
    private fun greet(current: Link): FrameReader {
        thread(name = "duovaaz-watch", isDaemon = true) { watch(current) }
        val tls = PinnedTls.open(current.raw, config.fingerprint)
        val resume = lock.withLock { if (state == State.AWAY) session else null }
        val hello = SpeakerHello(2, "speaker", config.deviceId, config.deviceName, AuthInfo("credential", config.credential), resume)
        tls.outputStream.write(Messages.encode(MessageType.HELLO, SpeakerHello.serializer(), hello))
        val reader = FrameReader(tls.inputStream, speakerMode = true)
        val ready = awaitReady(reader)
        connector.confirmed()
        change {
            if (!wanted()) throw IOException("not needed anymore")
            laptopName = ready.receiverName
            current.ready = true
            current.touch()
            connections++
            link = current
            thread(name = "duovaaz-send", isDaemon = true) { current.sendAll(tls.outputStream) }
            when {
                state == State.REQUESTED -> sendAsk(current)
                state == State.AWAY && session == resume -> if (!expire()) {
                    state = State.AGREED
                    deadline = null
                    report()
                    sendMark()
                }
            }
        }
        return reader
    }

    private fun awaitReady(reader: FrameReader): SpeakerReady {
        while (true) {
            val frame = reader.read() ?: throw IOException("Closed before READY")
            when (frame.type) {
                MessageType.READY -> {
                    val ready = Messages.decode(SpeakerReady.serializer(), frame)
                    if (ready.version != 2 || ready.mode != "speaker") throw ProtocolException("The laptop confirmed another mode")
                    return ready
                }
                MessageType.ERROR -> throw Refused(Messages.decode(ErrorInfo.serializer(), frame))
                MessageType.PING -> Unit
                else -> throw ProtocolException("Unexpected message ${frame.type} before READY")
            }
        }
    }

    private fun handle(current: Link, frame: Frame) {
        current.touch()
        when (frame.type) {
            MessageType.PING -> {
                val ping = Messages.decode(Ping.serializer(), frame)
                if (ping.reply) current.send(Messages.encode(MessageType.PING, Ping.serializer(), Ping(ping.id, false)))
                else roundTripMs = (System.nanoTime() - ping.id) / 1e6
            }
            // The laptop closes on purpose, for example because it is quitting. A session is over then.
            MessageType.STOP -> {
                change { if (state != State.IDLE) finish("stopped", tell = false) }
                throw IOException("stopped by the laptop")
            }
            MessageType.ERROR -> throw Refused(Messages.decode(ErrorInfo.serializer(), frame))
            else -> receive(current, frame)
        }
    }

    private fun lost(old: Link) = change {
        if (link !== old) return@change
        link = null
        when (state) {
            State.AGREED -> {
                stopSound()
                state = State.AWAY
                limit()
            }
            // The laptop asks again when the connection is back.
            State.INVITED -> finish("stopped", tell = false)
            else -> Unit
        }
    }

    private fun watch(current: Link) {
        val started = System.nanoTime()
        var tick = 0
        while (!current.closed) {
            Thread.sleep(250)
            val now = System.nanoTime()
            if (!current.ready) {
                if (now - started > HANDSHAKE_TIMEOUT_NS) current.close()
                continue
            }
            if (now - current.lastReceived > config.linkTimeoutMs * 1_000_000) current.close()
            tick++
            if (tick % 8 == 1) current.send(Messages.encode(MessageType.PING, Ping.serializer(), Ping(now, true)))
            // Also publishes when the laptop has become quiet.
            if (tick % 4 == 0) change { if (link === current) report() }
        }
        // Not left to the net thread, because a read can hang although the socket is closed.
        lost(current)
    }

    /** One connection and what still has to be sent on it. */
    private class Link(val raw: Socket) {
        @Volatile var ready = false
        @Volatile var closed = false
            private set
        @Volatile var lastReceived = System.nanoTime()
            private set
        private val outgoing = LinkedBlockingQueue<ByteArray>(200)

        fun touch() { lastReceived = System.nanoTime() }

        fun send(data: ByteArray) {
            // A full queue means that nothing gets through. The connection is useless then.
            if (!outgoing.offer(data)) close()
        }

        /** Sends what is left, says goodbye and closes. */
        fun finish() = send(FAREWELL)

        fun sendAll(output: java.io.OutputStream) {
            try {
                while (!closed) {
                    val data = outgoing.poll(500, TimeUnit.MILLISECONDS) ?: continue
                    if (data === FAREWELL) {
                        output.write(Messages.encode(MessageType.STOP, Stop.serializer(), Stop("user")))
                        output.flush()
                        break
                    }
                    output.write(data)
                }
            } catch (_: IOException) {
            }
            close()
        }

        /** Closes the raw socket, not the TLS layer, because closing TLS can block. */
        fun close() {
            closed = true
            try {
                raw.close()
            } catch (_: IOException) {
            }
        }

        private companion object {
            val FAREWELL = ByteArray(0)
        }
    }

    private class Refused(val info: ErrorInfo) : IOException(info.code)

    private companion object {
        const val HANDSHAKE_TIMEOUT_NS = 8_000_000_000
        val random = SecureRandom()

        fun newSession(): String = ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) }
    }
}
