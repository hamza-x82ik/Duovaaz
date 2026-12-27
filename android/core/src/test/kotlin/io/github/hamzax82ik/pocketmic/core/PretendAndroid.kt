package io.github.hamzax82ik.pocketmic.core

/**
 * The way of the sound in Android 13, as in its source (RecordThread and AudioRecord), in a time that
 * only the test moves. Every [burstNs] the audio server fetches what the hardware has recorded and moves it into
 * the buffer of the app. If that is full, the rest waits in the server, and what does not fit there is lost.
 * The time it tells belongs to the newest sound, so older sound that still waits looks newer than it is.
 *
 * A sample is represented by the moment at which it was really recorded.
 */
class PretendAndroid(val rate: Int, val capacity: Int = rate * 80 / 1000, private val burstNs: Long = 20_000_000) {
    var now = 1_000_000_000L
        private set

    /** Time from the microphone to the server. May change at any moment. */
    var delayNs = 0L

    /** While false, the device does not tell the time. */
    var tellsTime = true

    var lost = 0L
        private set

    private val begin = now
    private var fetched = 0L                               // samples that left the hardware
    private var nextFetch = now
    private val server = ArrayDeque<Long>()
    private val buffer = ArrayDeque<Long>()
    private var released = 0L
    private var told: Pair<Long, Long>? = null             // position and time of the newest sound

    private fun time(sample: Long) = begin + sample * 1_000_000_000 / rate

    fun pass(ns: Long) {
        val end = now + ns
        while (nextFetch <= end) {
            now = nextFetch
            nextFetch += burstNs
            fetch()
        }
        now = end
    }

    private fun fetch() {
        while (time(fetched) <= now - delayNs) server.addLast(time(fetched++))
        val newest = server.lastOrNull()
        while (server.size > capacity) { server.removeFirst(); lost++ }
        while (server.isNotEmpty() && buffer.size < capacity) { buffer.addLast(server.removeFirst()); released++ }
        if (!tellsTime) told = null
        // The server does not count what still waits in it or what it lost.
        else if (newest != null) told = released - 1 to newest
    }

    /**
     * Like stop and start again: the buffers are emptied. Normally Android turns the hardware off as well.
     * With [hardwareGoesOn], because another app records too, sound that is still on its way arrives later.
     */
    fun restart(hardwareGoesOn: Boolean = false) {
        server.clear()
        buffer.clear()
        released = 0
        told = null
        if (!hardwareGoesOn) fetched = (now - begin) * rate / 1_000_000_000 + 1
    }

    /** The real times of the samples of the last read. */
    val times = ArrayList<Long>()

    val source = object : SoundBuffer {
        override val capacity get() = this@PretendAndroid.capacity
        override fun recordedAt(sample: Long) = told?.let { (position, at) -> at + (sample - position) * 1_000_000_000 / rate }
        override fun take(into: ShortArray, offset: Int, count: Int, wait: Boolean): Int {
            while (wait && buffer.size < count) pass(1_000_000)
            val n = minOf(count, buffer.size)
            repeat(n) { times += buffer.removeFirst() }
            return n
        }
    }
}
