package io.github.hamzax82ik.pocketmic.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.hamzax82ik.pocketmic.core.DeliveryPauses
import io.github.hamzax82ik.pocketmic.core.SoundPreset
import io.github.hamzax82ik.pocketmic.core.SoundSetting
import kotlin.math.ceil

/** The parts that only Speaker mode needs, and the switch between the two modes. */

private const val CONE = "M20 49H48L87 12Q99 2 99 19V141Q99 158 87 148L48 111H20Q11 111 11 101V59Q11 49 20 49Z"
private const val ART_WIDTH = 202f
private const val ART_HEIGHT = 160f

/**
 * The loudspeaker in the middle of the screen. Its 12 slats and 3 arcs show how loud it really is,
 * after the phone's volume. Like the microphone's meter, it goes from -60 to 0 dB.
 */
@Composable
fun SpeakerMeter(meter: MeterState, field: Field, litColor: Color, crossedOut: Boolean, modifier: Modifier = Modifier) {
    val cone = remember { PathParser().parsePathString(CONE).toPath() }
    Canvas(modifier.semantics { contentDescription = "Playback level, minus 60 to 0 decibels" }) {
        val lit = ceil(12 * meter.level).toInt()
        scale(size.height / ART_HEIGHT, pivot = Offset.Zero) {
            clipPath(cone) {
                for (i in 0 until 12) {
                    val on = i < lit
                    drawRect(if (on) litColor else field.content.copy(alpha = 0.23f), Offset(8f, 143 - i * 12.35f), Size(94f, 9f))
                }
            }
            for (j in 0 until 3) {
                val x = 118f + j * 18
                val arc = Path().apply { moveTo(x, 61f - j * 16); quadraticTo(143f + j * 31, 80f, x, 99f + j * 16) }
                // The outer arcs only at louder sound. The square makes them as rare as in the design.
                val on = meter.level * meter.level > j * 0.18f
                drawPath(arc, field.content.copy(alpha = if (on) 1f else 0.23f), style = Stroke(9f, cap = StrokeCap.Round))
            }
            if (crossedOut) {
                drawLine(field.background, Offset(25f, 13f), Offset(168f, 148f), 20f, StrokeCap.Round)
                drawLine(field.content, Offset(25f, 13f), Offset(168f, 148f), 9f, StrokeCap.Round)
            }
        }
    }
}

/** How wide the picture is for its height. */
const val SPEAKER_SHAPE = ART_WIDTH / ART_HEIGHT

/** Replaces the name of the app while nothing runs. Choosing never starts any sound. */
@Composable
fun ModeSwitch(speaker: Boolean, onChoose: (speaker: Boolean) -> Unit) {
    val colors = LocalMicColors.current
    val large = largeText()
    // Large words need more room. "Microphone" is the longer one, so it then gets more of the line.
    val track = if (large) 48.dp else 40.dp
    Row(
        Modifier.then(if (large) Modifier.fillMaxWidth() else Modifier.widthIn(max = 280.dp).fillMaxWidth()).height(if (large) 56.dp else 48.dp)
            .semantics { contentDescription = "Use this phone as" }.selectableGroup(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (side in listOf(false, true)) {
            val chosen = side == speaker
            val press = rememberPress()
            // The button is a little higher than what is drawn.
            Box(
                Modifier.weight(if (!large) 1f else if (side) 0.41f else 0.59f).fillMaxHeight().clicks(press, CircleShape, role = Role.RadioButton) { if (!chosen) onChoose(side) }
                    .semantics { selected = chosen },
                contentAlignment = Alignment.Center,
            ) {
                val outer = if (side) RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp) else RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp)
                Box(Modifier.fillMaxWidth().height(track).clip(outer).background(colors.raised))
                val thumb = Modifier.padding(horizontal = 3.dp).fillMaxWidth().height(track - 6.dp)
                    .then(
                        if (!chosen) Modifier
                        else if (colors.isDark) Modifier.clip(CircleShape).background(colors.switchOff)
                        else Modifier.shadow(2.dp, CircleShape).background(Color.White, CircleShape),
                    )
                Row(
                    thumb.shrinks(press), Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
                ) {
                    val color = if (chosen) colors.text else colors.secondary
                    if (!large) Icon(if (side) MicIcons.Speaker else MicIcons.Mic, null, Modifier.size(20.dp), tint = color)
                    val style = LocalMicType.current.supportingStrong
                    // With the largest text on the smallest phone, the word gets a little smaller instead of being cut off.
                    BasicText(
                        if (side) "Speaker" else "Microphone", Modifier.padding(horizontal = 6.dp), style.copy(color = color), maxLines = 1, softWrap = false,
                        autoSize = TextAutoSize.StepBased(style.fontSize * 0.75f, style.fontSize, style.fontSize * 0.05f),
                    )
                }
            }
        }
    }
}

/** Shown once, right after the first pairing. */
@Composable
fun ModeChooser(laptop: String, onChoose: (speaker: Boolean) -> Unit, insets: WindowInsets, logo: @Composable () -> Unit) =
    Page(null, {}, insets, buttons = {}) {
        Box(Modifier.padding(top = 6.dp)) { logo() }
        Title("How do you want to use this phone?")
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ModeCard(MicIcons.Mic, "Microphone", "Send your voice to $laptop.") { onChoose(false) }
            ModeCard(MicIcons.Speaker, "Speaker", "Hear $laptop on this phone.") { onChoose(true) }
        }
        Body("Nothing starts until you tap Start. You can switch any time you\u2019re stopped.", quiet = true)
    }

@Composable
private fun ModeCard(icon: ImageVector, title: String, detail: String, onClick: () -> Unit) {
    val colors = LocalMicColors.current
    val press = rememberPress()
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier.fillMaxWidth().shrinks(press).heightIn(min = 88.dp).clip(shape).background(colors.card).border(1.dp, colors.hairline, shape)
            .clicks(press, shape, onClick = onClick).padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp).background(colors.raised, CircleShape), Alignment.Center) { Icon(icon, null, Modifier.size(26.dp), tint = colors.text) }
        Column(Modifier.weight(1f)) {
            Text(title, style = LocalMicType.current.bodyStrong, color = colors.text)
            Text(detail, style = LocalMicType.current.supporting, color = colors.secondary)
        }
        Icon(MicIcons.Forward, null, Modifier.size(23.dp), tint = colors.text)
    }
}

// ---------- The contents of the panels ----------

/** The media volume of the phone. Nothing here can change the laptop. */
@Composable
fun VolumePanel(output: Output, paused: Boolean, onVolume: (Int) -> Unit, onSound: (SoundPreset, boostDb: Int) -> Unit, onPlayThrough: (headphones: Boolean) -> Unit) {
    val colors = LocalMicColors.current
    Text("${output.volume}%", maxLines = 1, softWrap = false, style = LocalMicType.current.page, color = colors.text)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(MicIcons.SpeakerOff, null, Modifier.size(23.dp), tint = colors.text)
        ValueSlider(output.volume, 0..100, "Playback volume", "${output.volume}%", onVolume, Modifier.weight(1f), step = 5)
        Icon(MicIcons.Speaker, null, Modifier.size(23.dp), tint = colors.text)
    }
    Hint("Only changes this phone. Your laptop\u2019s own volume stays the same.")
    SoundChoice(output.sound, onSound)
    Text("Play through", Modifier.semantics { heading() }, style = LocalMicType.current.bodyStrong, color = colors.text)
    OutputChoice(output, paused, onPlayThrough)
}

/** The loudspeaker and headphones each remember their own choice. */
@Composable
private fun SoundChoice(sound: SoundSetting, onSound: (SoundPreset, boostDb: Int) -> Unit) {
    Text("Sound", Modifier.semantics { heading() }, style = LocalMicType.current.bodyStrong, color = LocalMicColors.current.text)
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        for ((preset, name, detail) in listOf(
            Triple(SoundPreset.ORIGINAL, "Original", "As your laptop sends it."),
            Triple(SoundPreset.BOOST, "Volume Boost", "Louder than the phone\u2019s own volume."),
            Triple(SoundPreset.MOVIE, "Movie", "Clearer voices and softer effects."),
        )) ChoiceCard(name, detail, sound.preset == preset, { onSound(preset, sound.boostDb) }, Modifier.fillMaxWidth(), onPanel = true)
    }
    if (sound.preset == SoundPreset.BOOST) {
        val now = decibels(sound.usedBoostDb)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            ValueSlider(sound.usedBoostDb, 0..sound.maxBoostDb, "Boost", now, { onSound(SoundPreset.BOOST, it) }, Modifier.weight(1f))
            Text(now, maxLines = 1, softWrap = false, style = LocalMicType.current.bodyStrong, color = LocalMicColors.current.text)
        }
        if (sound.headphones) Hint("Headphones get at most ${decibels(sound.maxBoostDb)}, to protect your ears.")
    }
}

/** @param paused the headphones are gone, so none of the answers is in use now. */
@Composable
fun OutputChoice(output: Output, paused: Boolean, onPlayThrough: (headphones: Boolean) -> Unit) {
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ChoiceCard(
            "Phone speaker", "Use the built-in speaker.", !output.headphones && !paused, { onPlayThrough(false) }, Modifier.fillMaxWidth(),
            icon = MicIcons.Speaker, onPanel = true,
        )
        ChoiceCard(
            "Headphones", if (output.headphonesConnected) "Use the connected headphones." else "Connect wired or Bluetooth headphones first.",
            output.headphones && !paused, { onPlayThrough(true) }, Modifier.fillMaxWidth(),
            enabled = output.headphonesConnected, icon = MicIcons.Headphones, onPanel = true,
        )
    }
    Hint("Playback pauses if your headphones disconnect.")
}

@Composable
fun SpeakerConnectionPanel(laptop: String, inSession: Boolean, address: String, readings: SpeakerReadings?, onAddress: () -> Unit, onBattery: () -> Unit, onForget: () -> Unit) {
    val colors = LocalMicColors.current
    if (inSession) Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(MicIcons.Lock, null, Modifier.size(23.dp), tint = colors.text)
        Text("Locked during a session. Stop to change this.", style = LocalMicType.current.body, color = colors.text)
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Reading("Laptop", laptop)
        Reading("Connects over", "Wi-Fi or hotspot")
        if (inSession) {
            Reading("Round trip", readings?.let { "${it.roundTripMs} ms" })
            Reading("Held back against gaps", readings?.let { "${it.bufferMs} ms" })
            Reading("Gaps this session", readings?.gaps?.toString())
            Reading("Pauses of the network, longest", readings?.pauses?.let { "${it.network}, ${it.longestNetworkMs} ms" })
            Reading("Pauses of the laptop, longest", readings?.pauses?.let { "${it.sender}, ${it.longestSenderMs} ms" })
            Reading("This phone was too slow", readings?.let { "${it.slowOutput} times" })
        }
    }
    Hint("Both devices need the same Wi-Fi or hotspot. Speaker mode doesn\u2019t work over Bluetooth.")
    PanelRow("Laptop address", address, onAddress, inSession)
    PanelRow("Stops when the screen is off?", "Check battery settings", onBattery)
    WideButton("Forget this laptop", WideLook.Destructive, onForget, enabled = !inSession, locked = inSession)
}

/** Values of the running session. */
class SpeakerReadings(
    val roundTripMs: Int, val bufferMs: Int, val gaps: Long, val pauses: DeliveryPauses = DeliveryPauses(), val slowOutput: Int = 0,
)
