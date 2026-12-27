package io.github.hamzax82ik.pocketmic.core

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Uses pretend recorders. No test here opens a microphone. */
class CaptureLoopTest {
    private val frames = CopyOnWriteArrayList<ShortArray>()
    private val failures = AtomicInteger()

    /** Delivers sound until told otherwise. */
    private class FakeRecorder(private val readMs: Long = 1) : Recorder {
        val reading = CountDownLatch(1)
        val stopCalled = CountDownLatch(1)
        val releases = AtomicInteger()
        @Volatile var broken = false
        @Volatile var hang = false
        @Volatile var ignoreStop = false
        val letGo = CountDownLatch(1)
        val starts = AtomicInteger()

        override fun start() { starts.incrementAndGet() }
        override fun read(buffer: ShortArray): Int {
            reading.countDown()
            if (hang) (if (ignoreStop) letGo else stopCalled).await(10, TimeUnit.SECONDS)
            if (broken) return -6
            Thread.sleep(readMs)
            return buffer.size
        }
        override fun stop() { stopCalled.countDown() }
        override fun release() { releases.incrementAndGet() }
    }

    private fun CaptureLoop.begin() = start(onFrame = { frames += it }, onFailed = { failures.incrementAndGet() })

    private fun until(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + 3_000_000_000
        while (!condition()) {
            if (System.nanoTime() > end) throw AssertionError("Timed out: $what")
            Thread.sleep(2)
        }
    }

    private fun CaptureLoop.stopQuickly() {
        val before = System.nanoTime()
        stop()
        assertTrue("stop() must not block the screen", System.nanoTime() - before < 50_000_000)
    }

    @Test
    fun `delivers frames and releases the microphone once`() {
        val recorder = FakeRecorder()
        val loop = CaptureLoop(recorder, 48000, { null }).also { it.begin() }
        until("frames") { frames.size > 5 }
        loop.stopQuickly()
        val count = frames.size
        assertTrue(loop.awaitReleased(1000))
        Thread.sleep(50)
        assertTrue("at most the frame that was already on its way", frames.size <= count + 1)
        loop.stop()
        assertEquals(1, recorder.releases.get())
        assertEquals(0, failures.get())
        assertTrue(frames.all { it.size == 480 })
    }

    @Test
    fun `stop wakes a hanging read`() {
        val recorder = FakeRecorder().apply { hang = true }
        val loop = CaptureLoop(recorder, 48000, { null }).also { it.begin() }
        assertTrue(recorder.reading.await(1, TimeUnit.SECONDS))
        loop.stopQuickly()
        assertTrue(loop.awaitReleased(1000))
        assertEquals(1, recorder.releases.get())
        assertTrue("sound read after Stop must be thrown away", frames.isEmpty())
    }

    @Test
    fun `a read that ignores everything is reported as not released`() {
        val recorder = FakeRecorder().apply { hang = true; ignoreStop = true }
        val loop = CaptureLoop(recorder, 48000, { null }).also { it.begin() }
        assertTrue(recorder.reading.await(1, TimeUnit.SECONDS))
        loop.stopQuickly()
        assertFalse(loop.awaitReleased(500))
        assertEquals(0, recorder.releases.get())
        recorder.letGo.countDown()                         // Android wakes up after all
        assertTrue(loop.awaitReleased(1000))
        assertEquals(1, recorder.releases.get())
        assertTrue(frames.isEmpty())
    }

    @Test
    fun `stop during the pause after an error does not open the microphone again`() {
        val recorder = FakeRecorder().apply { broken = true }
        val opened = AtomicInteger()
        val loop = CaptureLoop(recorder, 48000, { opened.incrementAndGet(); FakeRecorder() }, retryDelayMs = 400).also { it.begin() }
        until("the first recorder to be released") { recorder.releases.get() == 1 }
        loop.stopQuickly()
        assertTrue("must not wait for the end of the pause", loop.awaitReleased(200))
        Thread.sleep(500)
        assertEquals(0, opened.get())
        assertEquals(1, recorder.releases.get())
        assertEquals(0, failures.get())
    }

    @Test
    fun `a microphone that opens after stop is released at once`() {
        val opening = CountDownLatch(1)
        val finishOpening = CountDownLatch(1)
        val second = FakeRecorder()
        val loop = CaptureLoop(FakeRecorder().apply { broken = true }, 48000, {
            opening.countDown()
            finishOpening.await(5, TimeUnit.SECONDS)
            second
        }, retryDelayMs = 1).also { it.begin() }
        assertTrue(opening.await(1, TimeUnit.SECONDS))
        loop.stopQuickly()
        finishOpening.countDown()
        assertTrue(loop.awaitReleased(1000))
        assertEquals(1, second.releases.get())
        assertEquals("never read", 1L, second.reading.count)
        assertTrue(frames.isEmpty())
    }

    @Test
    fun `continues after an error and gives up when the microphone is gone`() {
        val first = FakeRecorder().apply { broken = true }
        val second = FakeRecorder()
        val replacements = ArrayDeque(listOf(second))
        val loop = CaptureLoop(first, 48000, { replacements.removeFirstOrNull() }, retryDelayMs = 1).also { it.begin() }
        until("sound from the second recorder") { frames.size > 3 }
        second.broken = true                               // for example the permission was taken away
        until("the failure") { failures.get() == 1 }
        assertTrue(loop.awaitReleased(1000))
        assertEquals(1, first.releases.get())
        assertEquals(1, second.releases.get())
    }

    /** Answers like a session: too old or not. */
    private fun CaptureLoop.beginRefusing(tooOld: () -> Boolean) = start(
        onFrame = { frames += it; FrameNote.current()!!.tooOld = tooOld() },
        onFailed = { failures.incrementAndGet() },
    )

    @Test
    fun `sound of unknown age makes the recording start again`() {
        val recorder = FakeRecorder()
        val loop = CaptureLoop(recorder, 48000, { null }).also { it.beginRefusing { recorder.starts.get() == 1 } }
        until("the new start") { recorder.starts.get() == 2 }
        val count = frames.size
        until("sound") { frames.size > count + 50 }
        Thread.sleep(250)
        assertEquals("once is enough", 2, recorder.starts.get())
        assertEquals("the microphone was not given back in between", 0, recorder.releases.get())
        loop.stopQuickly()
        assertTrue(loop.awaitReleased(1000))
        assertEquals(1, recorder.releases.get())
        assertEquals(0, failures.get())
    }

    @Test
    fun `sound that is never proven ends in an honest failure`() {
        val recorder = FakeRecorder()
        val loop = CaptureLoop(recorder, 48000, { null }, retryDelayMs = 1).also { it.beginRefusing { true } }
        until("the failure") { failures.get() == 1 }
        assertEquals("the first start and three more", 4, recorder.starts.get())
        assertTrue(loop.awaitReleased(1000))
        assertEquals(1, recorder.releases.get())
    }

    @Test
    fun `stop during a new start releases the microphone`() {
        repeat(20) { round ->
            val recorder = FakeRecorder()
            val loop = CaptureLoop(recorder, 48000, { null }).also { it.beginRefusing { true } }
            until("the first frame") { recorder.starts.get() == 1 && recorder.reading.count == 0L }
            Thread.sleep(140L + round)                     // around the 150 ms after which it starts again
            loop.stopQuickly()
            assertTrue(loop.awaitReleased(1000))
            val starts = recorder.starts.get()
            Thread.sleep(5)
            assertEquals(starts, recorder.starts.get())
            assertEquals(1, recorder.releases.get())
        }
    }

    @Test
    fun `stop without start releases the microphone`() {
        val recorder = FakeRecorder()
        val loop = CaptureLoop(recorder, 48000, { null })
        loop.stopQuickly()
        assertTrue(loop.awaitReleased(1000))
        loop.begin()
        Thread.sleep(50)
        assertEquals(1, recorder.releases.get())
        assertEquals(1L, recorder.reading.count)
    }
}
