package io.github.hamzax82ik.pocketmic.core

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** A microphone that is ready to record. The app implements it with Android's AudioRecord. */
interface Recorder {
    fun start()

    /** Waits for samples and returns how many there are, or a negative number after an error. */
    fun read(buffer: ShortArray): Int

    /**
     * A moment (System.nanoTime) before which nothing from the last [read] was recorded. Null means
     * that there is no buffer in which old sound could wait: then the beginning of the read counts.
     */
    fun recordedSince(): Long? = null

    /** Makes a waiting [read] return. May be called from another thread. */
    fun stop()

    /** Gives the microphone back. Called exactly once. */
    fun release()
}

/**
 * Reads a recorder on its own thread and delivers complete 10 ms frames. After an
 * error it opens the recorder again, but never after [stop]. It works without
 * Android, so all of this can be tested on a PC.
 *
 * A read can take long. So each frame gets a [FrameNote] that says how old its sound may be. If the
 * session goes on refusing the frames as too old and no newer proof arrives, the device cannot tell
 * their age. The loop reports that once and goes on. A new start would not help, see [BufferReader].
 */
class CaptureLoop(
    private var recorder: Recorder,
    private val sampleRate: Int,
    private val reopen: () -> Recorder?,
    private val retryDelayMs: Long = 500,
) {
    @Volatile private var running = true
    private var started = false
    private val stopping = CountDownLatch(1)
    private val released = CountDownLatch(1)

    /** @param onUnproven the user is not muted, but no sound can be sent, because nobody knows how old it is. */
    fun start(onThreadStart: () -> Unit = {}, onFrame: (ShortArray) -> Unit, onFailed: () -> Unit, onUnproven: () -> Unit = {}) {
        synchronized(this) {
            if (!running) return
            started = true
        }
        thread(name = "pocketmic-capture", isDaemon = true) {
            try {
                onThreadStart()
                record(onFrame, onUnproven)
            } finally {
                released.countDown()
            }
            if (running) onFailed()
        }
    }

    private fun record(onFrame: (ShortArray) -> Unit, onUnproven: () -> Unit) {
        var attempts = 0
        while (true) {
            val begin = System.nanoTime()
            try {
                readUntilError(onFrame, onUnproven)
            } finally {
                synchronized(this) { recorder }.release()
            }
            if (!running) return
            // The audio system restarted, for example. Try a few times before giving up.
            if (System.nanoTime() - begin > 10_000_000_000) attempts = 0
            if (++attempts > 5 || stopping.await(retryDelayMs, TimeUnit.MILLISECONDS)) return
            val next = reopen() ?: return
            // Opening takes a moment. Stop may have been pressed in the meantime.
            val wanted = synchronized(this) { running.also { if (it) recorder = next } }
            if (!wanted) return next.release()
        }
    }

    private fun readUntilError(onFrame: (ShortArray) -> Unit, onUnproven: () -> Unit) {
        try {
            var tooOld = false
            val assembler = FrameAssembler(sampleRate / 100) {
                if (running) onFrame(it)
                tooOld = FrameNote.current()?.tooOld == true
            }
            if (running) recorder.start()
            val buffer = ShortArray(sampleRate / 100)
            var proof = System.nanoTime()
            var hopefulAt = proof                          // the last time that all was well, or that a newer proof came
            var reported = false
            while (running) {
                val asked = System.nanoTime()
                val count = recorder.read(buffer)
                if (count < 0) return
                val since = recorder.recordedSince() ?: asked
                if (running) assembler.add(buffer, count, since)
                if (!tooOld || since != proof) {
                    // Sound that takes long is refused at first, but its proofs get newer. That is no reason to give up.
                    hopefulAt = System.nanoTime()
                    if (!tooOld) reported = false
                } else if (!reported && System.nanoTime() - hopefulAt > PATIENCE_NS) {
                    reported = true
                    if (running) onUnproven()
                }
                proof = since
            }
        } catch (_: IllegalStateException) {
            // The recorder could not start or was taken away. The caller decides what to do.
        }
    }

    /** Ends the recording. Never blocks: no frame is delivered anymore, and the microphone is released in the background. */
    fun stop() {
        val neverStarted = synchronized(this) {
            if (!running) return
            running = false
            !started
        }
        stopping.countDown()
        thread(name = "pocketmic-capture-stop", isDaemon = true) {
            if (neverStarted) {
                recorder.release()
                released.countDown()
            } else if (!released.await(200, TimeUnit.MILLISECONDS)) {
                // The reader hangs inside a read. This is how to wake it up.
                try {
                    synchronized(this) { recorder }.stop()
                } catch (_: IllegalStateException) {
                }
            }
        }
    }

    /** Waits until the microphone is really free. Returns false if Android still holds it after this time. */
    fun awaitReleased(ms: Long): Boolean = released.await(ms, TimeUnit.MILLISECONDS)

    private companion object {
        /**
         * When the user hears about it instead of seeing "Live" without sound. It decides nothing about
         * the sound: that is refused before and after, for as long as there is no proof.
         */
        const val PATIENCE_NS = 1_000_000_000L
    }
}
