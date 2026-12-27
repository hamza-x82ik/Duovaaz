import io.github.hamzax82ik.pocketmic.core.*
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.system.exitProcess

/**
 * Development tool for Speaker mode. It uses the same code as the phone app, but instead of a
 * loudspeaker it has a [MeasuringSpeaker]. The test writes what the user of the phone does, one
 * command per line: ask, accept, decline, mute, unmute, stop, quit.
 *
 * Usage: sender-cli speaker PAIRING_URI [--host H] [--drift PPM]
 */
fun speakerMain(args: List<String>) {
    fun option(name: String) = args.indexOf(name).takeIf { it >= 0 }?.let { args.getOrNull(it + 1) }
    val offer = args.firstOrNull()?.let { PairingOffer.parse(it) } ?: exitProcess(2)
    val hosts = option("--host")?.let { listOf(it) } ?: offer.hosts

    // The sound must not wait for the text output.
    val printer = Executors.newSingleThreadExecutor { Thread(it).apply { isDaemon = true } }
    fun say(text: String) = printer.execute { println(text) }
    fun event(name: String) = say("EVENT $name ${System.currentTimeMillis()}")

    val credential = pair(offer, hosts)
    val speaker = MeasuringSpeaker((option("--drift")?.toInt() ?: 0) / 1e6, ::say)
    val hardware = object : SpeakerHardware {
        override fun open() = speaker.open()
        override val volume = 1f
        override val gain = 1f
        override val output = "speaker"
    }
    val client = SpeakerClient(
        SpeakerConfig(offer.fingerprint, "sender-cli", "Test phone", credential), TcpConnector(hosts, offer.port), hardware,
        onStatus = { say("STATE ${it.phase} muted=${it.muted} quiet=${it.quiet} ended=${it.ended?.reason} at ${System.currentTimeMillis()}") },
    )
    speaker.client = client
    client.setStandby(true)
    event("ready")
    while (true) {
        val command = readlnOrNull() ?: break
        when (command) {
            "ask" -> client.request()
            "accept" -> client.accept(client.status.session)
            "decline" -> client.decline(client.status.session)
            "mute" -> client.setMuted(true)
            "unmute" -> client.setMuted(false)
            "stop" -> client.stop()
            "quit" -> break
        }
        event(command)
    }
    client.close()
    Thread.sleep(300)
    speaker.stop()
    printer.shutdown()
    printer.awaitTermination(2, TimeUnit.SECONDS)
    exitProcess(0)
}

/** Pairs like the app does: with the microphone protocol, but without ever offering any sound. */
private fun pair(offer: PairingOffer, hosts: List<String>): String {
    val result = CompletableFuture<String>()
    val session = MicSession(
        SessionConfig(offer.fingerprint, "sender-cli", "Test phone", AuthInfo("token", offer.token), 48000, startMuted = true),
        TcpConnector(hosts, offer.port), onState = {}, onPaired = { result.complete(it) },
    )
    session.start()
    try {
        return result.get(20, TimeUnit.SECONDS)
    } finally {
        session.stop()
        Thread.sleep(500)
    }
}

/**
 * A loudspeaker that measures. Like a real one it holds 40 ms back and plays at its own speed,
 * and it goes on in silence while nothing is open. Every 50 ms it measures how much of the sound
 * is the test tone, on both sides. It only measures: tests/e2e/checks.mjs decides.
 */
private class MeasuringSpeaker(private val drift: Double, private val say: (String) -> Unit) {
    var client: SpeakerClient? = null
    private val lock = Object()
    private var device: Device? = null
    @Volatile private var stopped = false
    private val measured = LinkedBlockingQueue<Block>()

    private class Block(
        val left: FloatArray, val right: FloatArray, val at: Long, val lateMs: Double, val status: SpeakerStatus, val numbers: SpeakerNumbers,
    )

    init {
        thread(isDaemon = true, priority = Thread.MAX_PRIORITY) { play() }
        thread(isDaemon = true) { describe() }
    }

    /** Called by the thread that plays. In the app it gets Android's priority for sound, see AudioOutput. */
    fun open(): SoundOut {
        Thread.currentThread().priority = Thread.MAX_PRIORITY
        return synchronized(lock) { Device().also { device = it } }
    }

    fun stop() {
        stopped = true
    }

    private inner class Device : SoundOut {
        val waiting = ArrayDeque<ShortArray>()
        var quieted = true
        var isOpen = true
        @Volatile override var playedPairs = 0L
        override val delayMs = WAITING * 10

        override fun write(samples: ShortArray) = synchronized(lock) {
            while (isOpen && waiting.size >= WAITING) lock.wait(100)
            waiting.addLast(samples.copyOf())
        }

        override fun setSilent(silent: Boolean) = synchronized(lock) { quieted = silent }
        override fun flush() = synchronized(lock) { waiting.clear() }

        override fun close() = synchronized(lock) {
            isOpen = false
            if (device === this) device = null
            lock.notifyAll()
        }
    }

    private fun play() {
        val start = System.nanoTime()
        val step = 10_000_000 / (1 + drift)
        var left = FloatArray(BLOCK)
        var right = FloatArray(BLOCK)
        var filled = 0
        var late = 0.0
        var quietSamples = 0
        var n = 0L
        while (!stopped) {
            val wait = start + (n++ * step).toLong() - System.nanoTime()
            if (wait > 0) Thread.sleep(wait / 1_000_000, (wait % 1_000_000).toInt()) else late = max(late, -wait / 1e6)
            val part = synchronized(lock) {
                val from = device
                val next = from?.waiting?.removeFirstOrNull()
                if (from != null && next != null) from.playedPairs += 480
                lock.notifyAll()
                if (from == null || from.quieted) null else next
            }
            for (i in 0 until 480) {
                val l = (part?.get(i * 2) ?: 0) / 32768f
                left[filled] = l
                right[filled++] = (part?.get(i * 2 + 1) ?: 0) / 32768f
                // The first loud sample after a silence. A test compares it with the moment of its capture.
                if (abs(l) < 0.01f) quietSamples++ else {
                    if (quietSamples > 9600) say("HEARD ${System.currentTimeMillis() + i / 48}")
                    quietSamples = 0
                }
            }
            if (filled < BLOCK) continue
            client?.let { measured += Block(left, right, System.currentTimeMillis(), late, it.status, it.numbers) }
            left = FloatArray(BLOCK)
            right = FloatArray(BLOCK)
            filled = 0
            late = 0.0
        }
    }

    /** One line of JSON for each complete second, in the form that checks.mjs knows. */
    private fun describe() {
        var row = 0
        var frames = 0L
        var before = 0L
        while (true) {
            val blocks = List(20) { measured.take() }
            val last = blocks.last()
            val buffer = last.numbers.buffer
            // A new stream counts from zero.
            val played = (buffer?.playedPairs ?: 0) / 480
            frames = if (played >= before) frames + played - before else played
            before = played
            val state = when {
                last.status.phase != SpeakerPhase.PLAYING -> last.status.phase.name
                last.status.muted -> "Muted"
                else -> "Live"
            }
            val memory = Runtime.getRuntime().let { (it.totalMemory() - it.freeMemory()) / 1048576 }
            say(
                "STATS {\"n\":${row++},\"state\":\"$state\",\"rate\":${if (buffer == null) 0 else 48000},\"frames\":$frames," +
                    "\"missing\":${buffer?.lostFrames ?: 0},\"depthMs\":${buffer?.depthMs ?: 0},\"targetMs\":${buffer?.targetMs ?: 0}," +
                    "\"underflows\":${buffer?.underflows ?: 0},\"droppedSamples\":${(buffer?.droppedMs ?: 0) * 48}," +
                    "\"rttMs\":${"%.2f".format(java.util.Locale.ROOT, last.numbers.roundTripMs)},\"ppm\":${last.numbers.ppm}," +
                    "\"firstSoundMs\":${last.numbers.firstSoundMs},\"lateMs\":${blocks.maxOf { it.lateMs }.toInt()},\"memoryMb\":$memory," +
                    "\"blocks\":[${blocks.joinToString(",") { describe(it) }}]}",
            )
        }
    }

    /** The worse one of both sides counts. So a lost or exchanged side cannot hide. */
    private fun describe(block: Block): String {
        val speed = 1 + block.numbers.ppm / 1e6
        val (leftDb, leftPure) = measure(block.left, 1020 * speed)
        val (rightDb, rightPure) = measure(block.right, 520 * speed)
        val tone = if (abs(leftDb + 20) > abs(rightDb + 20)) leftDb else rightDb
        val peak = db(max(block.left.maxOf { abs(it) }, block.right.maxOf { abs(it) }).toDouble())
        return "{\"at\":${block.at},\"toneDb\":${round(tone)},\"peakDb\":${round(peak)},\"purity\":${round(min(leftPure, rightPure), 4)}}"
    }

    private companion object {
        const val WAITING = 4
        const val BLOCK = 2400

        fun round(value: Double, digits: Int = 2) = "%.${digits}f".format(java.util.Locale.ROOT, value)
        fun db(value: Double) = if (value <= 1e-5) -100.0 else 20 * log10(value)

        /** Level and purity of one frequency, calculated like ToneAnalyzer in the Windows program. */
        fun measure(samples: FloatArray, frequency: Double): Pair<Double, Double> {
            val w = 2 * PI * frequency / 48000
            val c = 2 * cos(w)
            var a = 0.0
            var b = 0.0
            var power = 0.0
            for (v in samples) {
                val next = v + c * a - b
                b = a
                a = next
                power += v * v
            }
            power /= samples.size
            val level = sqrt(max(0.0, a * a + b * b - c * a * b)) * 2 / samples.size
            return db(level) to if (power < 1e-12) 0.0 else min(1.0, level * level / 2 / power)
        }
    }
}
