package io.github.hamzax82ik.pocketmic.core

/** How often and how long no sound arrived in this session. Only numbers, never sound. */
data class DeliveryPauses(
    /** The network held the sound back and then brought all of it at once. */
    val network: Int = 0, val longestNetworkMs: Int = 0,
    /** Nothing was made up for afterwards, so the other side did not send. */
    val sender: Int = 0, val longestSenderMs: Int = 0,
)

/**
 * Finds out where a pause comes from. Every 10 ms one frame is sent. If 100 ms are missing and then
 * ten frames arrive together, the network was slow. If only one arrives, they were never sent.
 */
class DeliveryWatch {
    private var last: Long? = null
    private var pauseMs = 0                     // the one that is being judged
    private var since = 0L
    private var arrived = 0

    var pauses = DeliveryPauses()
        private set

    /** A new stream begins. The time before it is not a pause. */
    fun restart() {
        last = null
        pauseMs = 0
    }

    fun clear() {
        restart()
        pauses = DeliveryPauses()
    }

    fun arrived(now: Long) {
        val before = last
        last = now
        if (pauseMs > 0 && now - since > JUDGE_NS) judge()
        val ms = if (before == null) 0 else ((now - before) / 1_000_000).toInt()
        if (ms >= PAUSE_MS) {
            if (pauseMs > 0) judge()
            pauseMs = ms
            since = now
            arrived = 0
        }
        arrived++
    }

    private fun judge() {
        pauses = if (arrived * 10 >= pauseMs / 2) pauses.copy(network = pauses.network + 1, longestNetworkMs = maxOf(pauses.longestNetworkMs, pauseMs))
        else pauses.copy(sender = pauses.sender + 1, longestSenderMs = maxOf(pauses.longestSenderMs, pauseMs))
        pauseMs = 0
    }

    private companion object {
        const val PAUSE_MS = 40
        const val JUDGE_NS = 20_000_000L        // in this time only two frames arrive normally
    }
}
