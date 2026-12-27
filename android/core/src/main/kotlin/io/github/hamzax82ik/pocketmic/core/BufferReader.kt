package io.github.hamzax82ik.pocketmic.core

/** A source that goes on recording into a buffer of its own while nobody reads, such as Android's AudioRecord. */
interface SoundBuffer {
    /**
     * Moves samples out of the buffer. With [wait] it waits until all of them have arrived. Without,
     * it takes what is there, possibly nothing. Returns how many, or a negative number after an error.
     */
    fun take(into: ShortArray, offset: Int, count: Int, wait: Boolean): Int

    /** When this sample, counted from the start, was recorded (System.nanoTime). Null if the device does not say. */
    fun recordedAt(sample: Long): Long?

    /** How many samples fit into the buffer. When it is full, the device loses sound. */
    val capacity: Int get() = Int.MAX_VALUE
}

/**
 * Reads a [SoundBuffer] and knows before which moment nothing was recorded. It never estimates:
 * the moment at which a read returns proves nothing, because sound can be on its way for long.
 *
 * Only one thing counts as a proof: the time that the device gives for a sample. But when a full buffer
 * has lost sound, the sound that still waits looks newer than it is. So this time counts only if the
 * buffer was empty while the device answered, and had not been full since it was empty before.
 *
 * The start of the recording proves nothing. If another app uses the microphone too, the hardware simply
 * goes on, and sound from before the start can arrive after it. Android does not tell an app
 * reliably whether it has the microphone alone.
 *
 * Sound arrives in the order in which it was recorded. So a proof for one sample also holds for all
 * that follow, and without a new proof the last one stays. On a device that never tells the time,
 * nothing is ever proven.
 */
class BufferReader(private val source: SoundBuffer, private val now: () -> Long = System::nanoTime) {
    private var taken = 0L
    private var emptyAt = 0L                               // the buffer was empty after this many samples
    private var proven = unknown()                         // for the next sample and all that follow

    /** Nothing from the last [read] was recorded before this moment. */
    var recordedSince = proven
        private set

    /** So long ago that it proves nothing: a hundred years. */
    private fun unknown() = now() - Long.MAX_VALUE / 3

    /** Call this just before each start of the recording. It has to throw away what was in the buffer. */
    fun started() {
        taken = 0
        emptyAt = 0
        proven = unknown()
        recordedSince = proven
    }

    /** Waits until [into] is full. Returns the number of samples, or a negative number after an error. */
    fun read(into: ShortArray): Int {
        val before = proven
        var count = source.take(into, 0, into.size, wait = false)
        if (count < 0) return count
        val firstIsNew = count == 0
        if (count < into.size) {
            // Nothing is left in the buffer. When was the next sample recorded?
            val next = taken + count
            val nothingLost = next - emptyAt < source.capacity
            emptyAt = next
            val time = source.recordedAt(next)
            val more = source.take(into, count, into.size - count, wait = false)
            if (more < 0) return more
            val stillEmpty = more == 0
            count += more
            if (count < into.size) {
                val rest = source.take(into, count, into.size - count, wait = true)
                if (rest < 0) return rest
                count += rest
            }
            if (time == null) {
                // Too late for a proof. But an older time is always believed.
                source.recordedAt(next)?.let { if (it - proven < 0) proven = it }
            } else if (nothingLost && stillEmpty && time - now() <= 0) {
                proven = time                              // a time after the end of the read is impossible
            }
        }
        taken += count
        recordedSince = if (firstIsNew) proven else before
        return count
    }
}
