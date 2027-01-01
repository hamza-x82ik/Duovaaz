import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import io.github.hamzax82ik.pocketmic.core.Interruption
import io.github.hamzax82ik.pocketmic.core.SessionState
import io.github.hamzax82ik.pocketmic.core.SoundPreset
import io.github.hamzax82ik.pocketmic.core.SoundSetting
import io.github.hamzax82ik.pocketmic.core.SpeakerPhase
import io.github.hamzax82ik.pocketmic.core.SpeakerStatus
import io.github.hamzax82ik.pocketmic.ui.Navigator
import io.github.hamzax82ik.pocketmic.ui.Output
import io.github.hamzax82ik.pocketmic.ui.PhoneScreens
import io.github.hamzax82ik.pocketmic.ui.PocketMicTheme
import io.github.hamzax82ik.pocketmic.ui.Sheet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Taps the real screens of Speaker mode by the words on them. Behind them is sample data. */
@OptIn(ExperimentalComposeUiApi::class)
class SpeakerScreenTest {
    private class Found(val place: Rect, val words: Rect)

    private inner class Screen(val width: Int = 360, val height: Int = 800, text: Float = 1f, prepare: SampleBackend.() -> Unit) {
        val app = SampleBackend().apply { speaker = true; sampleLevel = { -20f }; prepare() }
        val nav = Navigator(app)
        private var ms = 0L
        val scene = ImageComposeScene(width, height, Density(1f, text)) {
            PocketMicTheme(true, true, roboto) { PhoneScreens(app, nav, statusBar) }
        }

        init { draw(8) }

        fun draw(times: Int = 1) = repeat(times) { scene.render(ms * 1_000_000); ms += 50 }

        private fun words(node: SemanticsNode): List<SemanticsNode> =
            (if (node.config.getOrNull(SemanticsProperties.Text) != null) listOf(node) else emptyList()) + node.children.flatMap(::words)

        /** The topmost button that starts with this word. */
        fun find(word: String): Found? = scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) }
            .filter { it.config.getOrNull(SemanticsActions.OnClick) != null }.mapNotNull { button ->
                val label = words(button).firstOrNull() ?: return@mapNotNull null
                if (label.config[SemanticsProperties.Text].joinToString("") { it.text } == word) Found(button.boundsInRoot, label.boundsInRoot) else null
            }.lastOrNull()

        /** Moves the slider with this name, like a screen reader does. */
        fun slide(name: String, to: Float) {
            val slider = scene.semanticsOwners.flatMap { it.getAllSemanticsNodes(mergingEnabled = false) }
                .last { it.config.getOrNull(SemanticsActions.SetProgress) != null && it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(name) == true }
            slider.config[SemanticsActions.SetProgress].action!!(to)
            draw()
        }

        fun tap(word: String) {
            val at = checkNotNull(find(word)) { "There is no button \"$word\"" }.place.center
            scene.sendPointerEvent(PointerEventType.Press, at, timeMillis = ms)
            scene.sendPointerEvent(PointerEventType.Release, at, timeMillis = ms)
            draw()
        }
    }

    private fun playing(muted: Boolean = false) = SpeakerStatus(SpeakerPhase.PLAYING, "one", muted = muted, linked = true)

    @Test
    fun choosingAModeStartsNothing() {
        val screen = Screen { speaker = false }
        screen.tap("Speaker")
        assertTrue(screen.app.speaker)
        assertFalse(screen.app.inSession)
        screen.tap("Microphone")
        assertFalse(screen.app.speaker)
        assertFalse(screen.app.inSession || screen.app.microphoneOn)
    }

    @Test
    fun theFirstChoiceStartsNothingAndIsAskedOnce() {
        for (speaker in listOf(false, true)) {
            val screen = Screen { this.speaker = false; modeUnknown = true }
            assertEquals("Start must wait for the choice", null, screen.find("Start"))
            screen.tap(if (speaker) "Speaker" else "Microphone")
            screen.draw(8)
            assertEquals(speaker, screen.app.speaker)
            assertFalse(screen.app.modeUnknown || screen.app.inSession || screen.app.microphoneOn)
            assertTrue(screen.find("Start") != null)
        }
    }

    @Test
    fun duringASessionThereIsNoSwitch() {
        for (phase in SpeakerPhase.entries) {
            val screen = Screen { playback = SpeakerStatus(phase, "one", linked = true) }
            assertEquals("$phase", phase == SpeakerPhase.IDLE, screen.find("Microphone") != null)
            screen.app.chooseMode(false)
            assertEquals("$phase", phase != SpeakerPhase.IDLE, screen.app.speaker)
        }
        val microphone = Screen { speaker = false; state = SessionState.Live("HP ZBook") }
        assertEquals(null, microphone.find("Speaker"))
    }

    @Test
    fun startNeverTurnsTheMicrophoneOn() {
        val screen = Screen { }
        screen.tap("Start")
        assertEquals(SpeakerPhase.REQUESTED, screen.app.playback.phase)
        assertFalse(screen.app.microphoneOn)
        assertEquals(SessionState.Stopped(null), screen.app.state)
        screen.tap("Mute")
        assertTrue("Mute must work one frame after Start", screen.app.playback.muted)
        screen.app.agreed()
        assertTrue("The answer must keep the mute", screen.app.playback.muted)
    }

    @Test
    fun anInvitationPlaysOnlyAfterPlay() {
        fun invited() = Screen { playback = SpeakerStatus(SpeakerPhase.INVITED, "one", linked = true) }
        val yes = invited()
        yes.draw(20)
        assertEquals(SpeakerPhase.INVITED, yes.app.playback.phase)
        yes.tap("Play")
        assertEquals(SpeakerPhase.CONNECTING, yes.app.playback.phase)
        val no = invited()
        no.tap("Decline")
        assertEquals(SpeakerPhase.IDLE, no.app.playback.phase)
    }

    @Test
    fun stopWorksInEveryState() {
        for (phase in SpeakerPhase.entries - SpeakerPhase.IDLE - SpeakerPhase.INVITED) for (muted in listOf(false, true)) {
            val screen = Screen { playback = SpeakerStatus(phase, "one", muted = muted, linked = true) }
            screen.tap("Stop")
            assertEquals("$phase", SpeakerPhase.IDLE, screen.app.playback.phase)
        }
    }

    @Test
    fun afterLostHeadphonesOnlyAChoiceContinues() {
        val screen = Screen { output = Output(65, headphones = true); playback = playing().copy(phase = SpeakerPhase.PAUSED, interruption = Interruption.NO_OUTPUT) }
        screen.tap("Choose output")
        screen.draw(8)
        assertEquals(Sheet.Output, screen.nav.sheet)
        assertEquals("Opening the question must not play", SpeakerPhase.PAUSED, screen.app.playback.phase)
        screen.tap("Phone speaker")
        assertEquals(SpeakerPhase.PLAYING, screen.app.playback.phase)
        assertFalse(screen.app.output.headphones)
    }

    @Test
    fun theSoundIsChosenWithoutTouchingAnythingElse() {
        for (status in listOf(playing(), playing(muted = true), SpeakerStatus())) {
            val screen = Screen { playback = status; output = Output(65) }
            screen.nav.sheet = Sheet.Volume
            screen.draw(8)
            assertEquals("Original is the start", SoundPreset.ORIGINAL, screen.app.output.sound.preset)
            for ((name, preset) in listOf("Movie" to SoundPreset.MOVIE, "Volume Boost" to SoundPreset.BOOST, "Original" to SoundPreset.ORIGINAL)) {
                screen.tap(name)
                assertEquals(preset, screen.app.output.sound.preset)
                assertEquals("$name changed the session", status, screen.app.playback)
                assertEquals("$name changed the volume", 65, screen.app.output.volume)
            }
        }
    }

    @Test
    fun theBoostStaysInsideItsLimits() {
        for ((headphones, limit) in listOf(false to 12, true to 6)) {
            val screen = Screen { playback = playing(); output = Output(65, headphones, headphones, SoundSetting(SoundPreset.BOOST, 3, headphones)) }
            screen.nav.sheet = Sheet.Volume
            screen.draw(8)
            screen.slide("Boost", 99f)
            assertEquals(limit, screen.app.output.sound.usedBoostDb)
            screen.slide("Boost", 0f)
            assertEquals(0, screen.app.output.sound.usedBoostDb)
        }
    }

    /** The main buttons and the switch, on small screens and with large text. */
    @Test
    fun everythingToPressFits() {
        for ((w, h) in listOf(320 to 568, 320 to 700, 360 to 640, 360 to 800, 412 to 915, 640 to 360)) for (text in listOf(1f, 1.3f, 1.6f, 2f)) {
            val states = mapOf(
                listOf("Start", "Microphone", "Speaker") to SpeakerStatus(),
                listOf("Mute", "Stop") to playing(),
                listOf("Muted. Tap to unmute", "Stop") to playing(muted = true),
                listOf("Play", "Decline") to playing().copy(phase = SpeakerPhase.INVITED),
            )
            for ((names, status) in states) {
                val screen = Screen(w, h, text) { playback = status }
                for (name in names) {
                    val where = "$name on $w x $h, text $text"
                    val it = checkNotNull(screen.find(name)) { "missing: $where" }
                    assertTrue("$where is too low: ${it.place}", it.place.height >= 48f && it.place.width >= 48f)
                    assertTrue("$where leaves the screen: ${it.place}", it.place.left >= 0 && it.place.right <= w && it.place.top >= 0 && it.place.bottom <= h)
                    assertTrue("$where: the word leaves its button: ${it.words} in ${it.place}", it.words.left >= it.place.left + 4 && it.words.right <= it.place.right - 4)
                    assertTrue("$where: the word is higher than its button", it.words.height <= it.place.height - 6)
                }
                screen.scene.close()
            }
        }
    }
}
