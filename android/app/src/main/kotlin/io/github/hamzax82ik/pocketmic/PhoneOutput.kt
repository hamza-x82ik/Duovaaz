package io.github.hamzax82ik.pocketmic

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.content.ContextCompat
import io.github.hamzax82ik.pocketmic.core.Interruption
import io.github.hamzax82ik.pocketmic.core.SoundOut
import io.github.hamzax82ik.pocketmic.core.SoundPreset
import io.github.hamzax82ik.pocketmic.core.SoundSetting
import io.github.hamzax82ik.pocketmic.core.SpeakerHardware
import java.io.IOException
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the screen shows about the output of this phone. */
internal data class OutputState(
    val volume: Int = 0,
    val headphones: Boolean = false,
    /** Headphones are connected now, so they can be chosen. */
    val headphonesConnected: Boolean = false,
    val sound: SoundSetting = SoundSetting(),
)

/** Connected headphones. [device] is null only for the ones that a test makes up. */
internal class Headphones(val id: Int, val type: Int, val device: AudioDeviceInfo?)

/**
 * Where the sound of the laptop comes out: the loudspeaker or headphones, how loud, and whether
 * another app or a call needs the output.
 *
 * The most important rule: if the headphones disconnect, nothing goes to the loudspeaker. Android
 * would do that by itself. So [Listener.interrupt] silences the session first, and it stays silent
 * until the user has chosen an output.
 *
 * Everything runs on the main thread, except [open], [volume], [gain], [output] and [sound].
 */
internal class PhoneOutput(private val context: Context) : SpeakerHardware {
    interface Listener {
        fun interrupt(reason: Interruption)
        fun resume(reason: Interruption)
        fun changed()

        /** Another app started to play something of its own. */
        fun lostForGood()
    }

    private val main = Handler(Looper.getMainLooper())
    private val audio = context.getSystemService(AudioManager::class.java)
    private var listener: Listener? = null
    private var known = emptySet<Int>()
    private var focus: AudioFocusRequest? = null

    /** The headphones that were chosen for this session, or null for the loudspeaker. */
    @Volatile private var chosen: Headphones? = null
    @Volatile private var track: AudioOutput? = null

    // The player asks a hundred times per second, so the stored values are kept here.
    private val store = PairingStore(context)
    @Volatile private var speakerSound = store.sound(headphones = false)
    @Volatile private var headphoneSound = store.sound(headphones = true)

    private val mutableState = MutableStateFlow(OutputState())
    val state: StateFlow<OutputState> = mutableState.asStateFlow()

    // ---------- Read by the player and the reports ----------

    override fun open(): SoundOut {
        val wanted = chosen
        // They can disappear in the moment before the first sound.
        if (wanted != null && headphones().none { it.id == wanted.id }) throw IOException("The headphones are not connected anymore.")
        return AudioOutput.open(wanted.device()).also { opened ->
            track = opened
            // The last safety net, in case Android changes the route without any other sign.
            opened.onRouted { now -> main.post { if (track === opened && chosen?.device != null && now != null && now.type !in EXTERNAL) gone() } }
        }
    }

    override val volume get() = audio.getStreamVolume(AudioManager.STREAM_MUSIC) / highest.toFloat()

    override val gain: Float get() {
        val step = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (step == 0) return 0f
        if (Build.VERSION.SDK_INT < 28) return volume * volume           // about what Android does
        val type = chosen?.type ?: AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        return 10f.pow(audio.getStreamVolumeDb(AudioManager.STREAM_MUSIC, step, type) / 20).coerceIn(0f, 1f)
    }

    override val output get() = if (chosen == null) "speaker" else "headphones"

    override val sound get() = if (chosen == null) speakerSound else headphoneSound

    /** For the output that is in use now. The other one keeps its own. */
    fun setSound(preset: SoundPreset, boostDb: Int) {
        val now = SoundSetting(preset, boostDb, chosen != null)
        if (now.headphones) headphoneSound = now else speakerSound = now
        store.saveSound(now)
        refresh()
    }

    private val highest get() = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)

    // ---------- The volume. It is the media volume of the phone, nothing of our own. ----------

    fun setVolume(percent: Int) {
        try {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, (percent * highest / 100f).roundToInt(), 0)
        } catch (_: SecurityException) {
            // Do Not Disturb can forbid it. The slider then stays where it was.
        }
        refresh()
    }

    /** Reads everything again, for example when the app comes back to the front. */
    fun refresh() {
        // Without a session nothing is chosen yet. Show what would be used.
        if (listener == null) chosen = headphones().firstOrNull()
        val now = OutputState((volume * 100).roundToInt(), chosen != null, headphones().isNotEmpty(), sound)
        if (now == mutableState.value) return
        mutableState.value = now
        listener?.changed()
    }

    private val volumeKeys = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) = refresh()
    }

    // ---------- The route ----------

    /** Call when the user starts or accepts a session. The output that is in use now is the chosen one. */
    fun begin(listener: Listener) {
        end()
        refresh()                                                        // chooses the headphones if there are any
        this.listener = listener
        known = headphones().map { it.id }.toSet()
        audio.registerAudioDeviceCallback(devices, main)
        ContextCompat.registerReceiver(
            context, unplugged, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        context.contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true, volumeKeys)
    }

    fun end() {
        main.removeCallbacks(watchForCall)
        focus?.let(audio::abandonAudioFocusRequest)
        focus = null
        track = null
        if (listener == null) return
        listener = null
        audio.unregisterAudioDeviceCallback(devices)
        context.unregisterReceiver(unplugged)
        context.contentResolver.unregisterContentObserver(volumeKeys)
        refresh()
    }

    /** The user's own choice. The only way on after the headphones were gone. */
    fun choose(headphones: Boolean) {
        val device = if (headphones) this.headphones().firstOrNull() ?: return refresh() else null
        chosen = device
        track?.prefer(device.device())
        refresh()
        listener?.resume(Interruption.NO_OUTPUT)
    }

    /** Silence first, everything else afterwards. */
    private fun gone() {
        if (chosen == null) return
        listener?.interrupt(Interruption.NO_OUTPUT)
        refresh()
    }

    /** Android says this before it changes the route, so that nobody hears anything by accident. */
    private val unplugged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = gone()
    }

    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesRemoved(removed: Array<AudioDeviceInfo>) = devicesChanged()
        override fun onAudioDevicesAdded(added: Array<AudioDeviceInfo>) = devicesChanged()
    }

    /** Something was plugged in or out. Android also calls this for everything that was connected before. */
    internal fun devicesChanged() {
        val now = headphones()
        val new = now.firstOrNull { it.id !in known }
        known = now.map { it.id }.toSet()
        // Headphones that come back have a new number. So after an interruption the user always chooses.
        if (chosen != null && now.none { it.id == chosen?.id }) gone()
        // From the loudspeaker to new headphones is what everybody expects, and more private.
        else if (new != null && chosen == null) {
            chosen = new
            track?.prefer(new.device())
        }
        refresh()
        main.postDelayed(::refresh, 500)                   // every output has its own volume, and Android changes it a bit later
    }

    private fun outputs() = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).asList()

    /** Everything that is connected to the phone and is not its own loudspeaker. A test can make some up. */
    @Volatile internal var headphones: () -> List<Headphones> = {
        outputs().filter { it.type in EXTERNAL }.map { Headphones(it.id, it.type, it) }
    }

    /** What Android is asked to use. Without headphones, that is the loudspeaker. */
    private fun Headphones?.device() = if (this == null) outputs().firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER } else device

    // ---------- Calls and other apps ----------

    /** Asks Android for the output. Call when both sides have agreed. */
    fun takeFocus() {
        if (focus != null) return
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioOutput.ATTRIBUTES)
            .setAcceptsDelayedFocusGain(true)
            .setOnAudioFocusChangeListener(::focusChanged, main)
            .build()
        focus = request
        when (audio.requestAudioFocus(request)) {
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED -> Unit
            // During a call. Android says when it is over.
            AudioManager.AUDIOFOCUS_REQUEST_DELAYED -> pause()
            else -> listener?.lostForGood()
        }
    }

    private fun focusChanged(change: Int) {
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                main.removeCallbacks(watchForCall)
                listener?.resume(Interruption.OTHER_APP)
                listener?.resume(Interruption.CALL)
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> pause()
            AudioManager.AUDIOFOCUS_LOSS -> listener?.lostForGood()
            // For a short sound of another app, Android itself plays this one more quietly.
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> Unit
        }
    }

    /** Silence first. The reason can change a moment later, see [watchForCall]. */
    private fun pause() {
        listener?.interrupt(if (inCall()) Interruption.CALL else Interruption.OTHER_APP)
        main.removeCallbacks(watchForCall)
        main.post(watchForCall)
    }

    /**
     * For a call, Android takes the output away first and only then says that the phone is ringing.
     * So a pause that looks like another app is checked again until the sound comes back or the
     * session ends.
     */
    private val watchForCall = object : Runnable {
        override fun run() {
            if (inCall()) listener?.interrupt(Interruption.CALL) else main.postDelayed(this, 250)
        }
    }

    /** What the phone is doing: nothing special, ringing or in a call. A test can make it up. */
    @Volatile internal var mode: () -> Int = { audio.mode }

    private fun inCall() = mode() != AudioManager.MODE_NORMAL

    private companion object {
        val EXTERNAL = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_LINE_ANALOG,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE,
            // Newer versions of Android: hearing aid, Bluetooth LE headset, Bluetooth LE speaker.
            23, 26, 27,
        )
    }
}
