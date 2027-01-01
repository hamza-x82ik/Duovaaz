package io.github.hamzax82ik.pocketmic.ui

import androidx.compose.runtime.Immutable
import io.github.hamzax82ik.pocketmic.core.Interruption
import io.github.hamzax82ik.pocketmic.core.SoundPreset
import io.github.hamzax82ik.pocketmic.core.SoundSetting
import io.github.hamzax82ik.pocketmic.core.SpeakerPhase
import io.github.hamzax82ik.pocketmic.core.SpeakerStatus

/*
 * What the main screen and the notification say in Speaker mode. Like HomeStates.kt, this is the
 * only place that decides it. "Playing" is only said after the phone's hardware has played something.
 */

/** Where the sound comes out of this phone. */
@Immutable
data class Output(
    /** The media volume of the phone in percent. */
    val volume: Int,
    /** The user hears it through headphones, and not through the loudspeaker. */
    val headphones: Boolean = false,
    /** Headphones are connected, so they can be chosen. */
    val headphonesConnected: Boolean = false,
    /** How it sounds through the output that is in use. */
    val sound: SoundSetting = SoundSetting(),
)

fun speakerFacts(status: SpeakerStatus, laptop: String, output: Output, warning: Warning?): HomeFacts {
    val muted = status.muted
    val live = status.phase == SpeakerPhase.PLAYING
    val noVolume = output.volume == 0
    val gone = status.phase == SpeakerPhase.PAUSED && status.interruption == Interruption.NO_OUTPUT
    val outputNode = when {
        muted -> NodeLook.Muted
        gone -> NodeLook.Problem
        live && !noVolume -> NodeLook.Flowing
        else -> NodeLook.Off
    }

    fun facts(
        tone: Tone, word: String, sentence: String, pc: Pair<NodeLook, String>, link: Pair<NodeLook, String>, heard: String,
        buttons: Buttons = if (muted) Buttons.Unmute else Buttons.Mute, chip: Warning? = warning, note: String? = null,
    ) = HomeFacts(
        tone, word, sentence,
        listOf(
            Station(MicIcons.Laptop, pc.first, laptop, pc.second),
            Station(MicIcons.Wifi, link.first, "Wi-Fi", link.second, soundArrives = live),
            Station(
                if (muted) MicIcons.SpeakerOff else outputIcon(output), outputNode, if (output.headphones) "Headphones" else "Speaker",
                if (muted) "Muted" else heard, soundArrives = live && !muted && !noVolume,
            ),
        ),
        buttons, crossedOut = muted || live && noVolume, metering = live && !muted && !noVolume, stillMuted = muted && !live,
        warning = chip, note = note, speaker = true, canSwitch = !status.isActive,
        output = "${output.volume}%, " + if (gone) "headphones disconnected" else (if (output.headphones) "headphones" else "phone speaker") + when (output.sound.preset) {
            SoundPreset.ORIGINAL -> ""
            SoundPreset.BOOST -> ", ${decibels(output.sound.usedBoostDb)}"
            SoundPreset.MOVIE -> ", Movie"
        },
        outputIcon = outputIcon(output), until = status.endsAt.takeIf { status.phase == SpeakerPhase.RECONNECTING },
    )

    val sending = NodeLook.Flowing to "Sending"
    val remembered = NodeLook.Off to "Remembered"
    val paused = NodeLook.Off to "Paused"
    val connected = NodeLook.Ready to "Connected"
    val unused = NodeLook.Off to "Not in use"

    return when (status.phase) {
        SpeakerPhase.IDLE -> {
            val end = status.ended
            fun ended(sentence: String, buttons: Buttons = Buttons.TryAgain, chip: Warning? = warning) =
                facts(Tone.Idle, "Stopped", sentence, remembered, unused, "Off", buttons, chip)
            when (end?.reason) {
                null -> facts(Tone.Idle, "Ready", "Tap Start to request sound from $laptop.", remembered, unused, "Off", Buttons.Start)
                "unreachable" -> ended("$laptop was out of reach for 60 seconds. Playback is off.", chip = speakerCheck)
                "timeout" -> ended("$laptop didn\u2019t answer. Playback is off.")
                "declined" -> ended("The request was declined on $laptop.")
                "unknown" -> ended("$laptop ended the session. Playback is off.")
                "busy" -> ended("$laptop is busy with another session.")
                "focus" -> ended("Another app started to play. Sound from $laptop is off.")
                "auth_failed", "wrong_receiver" -> ended("$laptop no longer knows this phone. Pair again to use it.", Buttons.PairAgain)
                "bad_version" -> ended("Update Duovaaz on $laptop to use Speaker mode.")
                else -> ended(end.message ?: "Playback stopped because of a problem. Try again.")
            }
        }
        // Until the connection stands, the laptop's user cannot see the question yet.
        SpeakerPhase.REQUESTED ->
            if (status.linked) facts(Tone.Idle, "Waiting", "Approve the request on $laptop.", remembered, NodeLook.Off to "Connected", "Off")
            else facts(Tone.Idle, "Connecting", "Looking for $laptop.", remembered, NodeLook.Off to "Trying", "Off")
        SpeakerPhase.INVITED -> facts(
            Tone.Idle, "Play audio?", "$laptop wants to play sound on this phone.", remembered, NodeLook.Off to "Connected", "Off", Buttons.Play,
        )
        SpeakerPhase.CONNECTING -> facts(
            Tone.Idle, "Connecting", "Setting up playback from $laptop.", remembered, NodeLook.Off to "Connected", "Starting",
        )
        SpeakerPhase.PLAYING -> {
            val link = NodeLook.Flowing to "Connected"
            when {
                muted -> facts(Tone.Muted, "Muted", "Playback is muted. The laptop is still sharing.", sending, link, "Muted")
                noVolume -> facts(Tone.Muted, "Volume off", "Raise the volume to hear $laptop.", sending, link, "Silent")
                status.quiet -> facts(Tone.Live, "Quiet", "$laptop is sharing, but nothing is playing.", sending, link, "Silent")
                else -> facts(
                    Tone.Live, "Playing",
                    if (output.headphones) "Playing $laptop audio through headphones." else "Playing audio from $laptop.", sending, link, "Playing",
                )
            }
        }
        SpeakerPhase.RECONNECTING -> facts(
            Tone.Attention, "Reconnecting", "$laptop can\u2019t be reached. Playback is paused.", paused, NodeLook.Problem to "Lost", "Paused",
        )
        SpeakerPhase.PAUSED -> when (status.interruption) {
            Interruption.NO_OUTPUT -> facts(
                Tone.Attention, "Paused", "Headphones disconnected. Choose where to play.", paused, connected, "Paused", chip = chooseOutput,
            )
            Interruption.CALL -> facts(
                Tone.Attention, "Interrupted", "Call in progress. Playback is paused.", paused, connected, "Paused", note = "Waiting for call to end",
            )
            else -> facts(
                Tone.Attention, "Interrupted", "Another app is using the sound. Playback is paused.", paused, connected, "Paused",
                note = "Waiting for it to finish",
            )
        }
        SpeakerPhase.NO_SOURCE ->
            if (status.sourceMissing) facts(Tone.Attention, "No source", "Choose another audio source on $laptop.", paused, connected, "Paused")
            else facts(Tone.Idle, "Waiting", "Approve the new source on $laptop.", paused, connected, "Paused")
    }
}

fun outputIcon(output: Output) = if (output.headphones) MicIcons.Headphones else MicIcons.Speaker

val speakerCheck = Warning(
    WarningKind.SpeakerCheck, MicIcons.Warning, "What to check",
    "Check that the laptop is awake, Duovaaz is open there, and both use the same Wi-Fi or hotspot.", "Open connection",
)

val chooseOutput = Warning(WarningKind.ChooseOutput, null, "Choose output", "", "")

/** The notification and the lock screen. They never name the laptop, so there is nothing to hide. */
fun speakerCard(status: SpeakerStatus): SessionCard {
    val (title, text) = when (status.phase) {
        SpeakerPhase.PLAYING -> when {
            status.muted -> "Muted" to "Your laptop is still sharing."
            status.quiet -> "Quiet" to "Sharing is on. Nothing is playing."
            else -> "Playing" to "Sound from your laptop"
        }
        SpeakerPhase.REQUESTED -> if (status.linked) "Waiting" to "Approve it on your laptop" else "Connecting" to "Looking for your laptop"
        SpeakerPhase.RECONNECTING -> "Reconnecting" to "Your laptop can\u2019t be reached"
        SpeakerPhase.PAUSED -> when (status.interruption) {
            Interruption.NO_OUTPUT -> "Paused" to "Choose where to play"
            Interruption.CALL -> "Interrupted" to "Paused for a call"
            else -> "Interrupted" to "Another app is using the sound"
        }
        SpeakerPhase.NO_SOURCE ->
            if (status.sourceMissing) "No source" to "Choose another source on your laptop" else "Waiting" to "Approve it on your laptop"
        // An invitation has no card, and after the end there is none anymore.
        SpeakerPhase.CONNECTING, SpeakerPhase.INVITED, SpeakerPhase.IDLE -> "Connecting" to "Setting up playback"
    }
    return SessionCard(if (status.muted && status.phase != SpeakerPhase.PLAYING) "$title, still muted" else title, text, status.muted)
}
