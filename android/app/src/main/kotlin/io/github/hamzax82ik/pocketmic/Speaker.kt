package io.github.hamzax82ik.pocketmic

import android.app.KeyguardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import io.github.hamzax82ik.pocketmic.core.Interruption
import io.github.hamzax82ik.pocketmic.core.SessionState
import io.github.hamzax82ik.pocketmic.core.SpeakerClient
import io.github.hamzax82ik.pocketmic.core.SpeakerConfig
import io.github.hamzax82ik.pocketmic.core.SpeakerEnd
import io.github.hamzax82ik.pocketmic.core.SpeakerNumbers
import io.github.hamzax82ik.pocketmic.core.SpeakerPhase
import io.github.hamzax82ik.pocketmic.core.SpeakerStatus
import io.github.hamzax82ik.pocketmic.core.WifiConnector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Speaker mode on this phone: the connection (SpeakerClient), the output (PhoneOutput) and the
 * service that keeps both alive (SpeakerService). It never touches the microphone.
 *
 * It lives as long as the app's process, because a session outlives the screen. All functions
 * belong on the main thread.
 */
internal object Speaker {
    private val main = Handler(Looper.getMainLooper())
    private var client: SpeakerClient? = null
    private var paired: PairedLaptop? = null
    private var output: PhoneOutput? = null
    private var visible = false

    /** Between Start or Play and the end. Then the output is watched and the service runs. */
    private var running = false

    private val mutableStatus = MutableStateFlow(SpeakerStatus())
    val status: StateFlow<SpeakerStatus> = mutableStatus.asStateFlow()

    /** The session that the user started or accepted here, or null. Buttons carry it, so an old one does nothing. */
    val session: String? get() = status.value.takeIf { it.isOurs }?.session
    val numbers: SpeakerNumbers? get() = client?.numbers

    fun level(): Float = client?.takeLevel() ?: 0f

    fun output(context: Context) = output ?: PhoneOutput(context.applicationContext).also {
        output = it
        it.refresh()
    }

    /**
     * Tells which laptop is paired, and whether the app is open in Speaker mode. Only then the phone
     * keeps a connection, so that the laptop can ask. A locked phone or one with another app in front
     * cannot be asked at all.
     */
    fun use(context: Context, laptop: PairedLaptop?, visible: Boolean) {
        val same = laptop != null && paired?.let {
            it.credential == laptop.credential && it.fingerprint.contentEquals(laptop.fingerprint) && it.port == laptop.port && it.hosts.toSet() == laptop.hosts.toSet()
        } == true
        if (!same && !status.value.isActive) {
            client?.close()
            client = null
            paired = laptop
            mutableStatus.value = SpeakerStatus()
        }
        this.visible = visible && laptop != null
        if (this.visible) ready(context)
        client?.setStandby(this.visible)
    }

    private fun ready(context: Context): SpeakerClient? {
        client?.let { return it }
        val laptop = paired ?: return null
        val store = PairingStore(context)
        lateinit var mine: SpeakerClient
        mine = SpeakerClient(
            SpeakerConfig(laptop.fingerprint, store.deviceId, store.deviceName, laptop.credential),
            WifiConnector(laptop.hosts, laptop.port, laptop.fingerprint, store::rememberAddress),
            output(context),
            onStatus = {
                // Reads the newest status instead of the one that was sent, because other calls can come first.
                main.post { if (client === mine) changed(context.applicationContext, mine.status) }
            },
            // Unlike System.nanoTime, this clock goes on while the phone sleeps. A minute is a minute.
            clock = SystemClock::elapsedRealtimeNanos,
        )
        client = mine
        return mine
    }

    /** The user pressed Start. */
    fun start(context: Context) {
        if (MicService.state.value !is SessionState.Stopped) return
        val client = ready(context) ?: return
        if (client.request() != null) begin(context, client)
    }

    /**
     * The user pressed Play for this question.
     * Only the main window can call this, and Android keeps it behind the lock. Checked once more here.
     */
    fun accept(context: Context, session: String?) {
        if (MicService.state.value !is SessionState.Stopped || context.getSystemService(KeyguardManager::class.java).isDeviceLocked) return
        val client = client ?: return
        output(context).refresh()
        if (client.accept(session)) begin(context, client)
    }

    fun decline(session: String?) { client?.decline(session) }

    fun stop(session: String? = this.session) { if (session != null && session == this.session) client?.stop() }

    /** Only the owner may make sound audible again, so Unmute needs an unlocked phone. Mute never does. */
    fun setMuted(context: Context, muted: Boolean, session: String? = this.session) {
        if (session == null || session != this.session) return
        if (!muted && context.getSystemService(KeyguardManager::class.java).isDeviceLocked) return
        client?.setMuted(muted)
    }

    fun retryNow() { client?.retryNow() }

    private fun begin(context: Context, client: SpeakerClient) {
        running = true
        output(context).begin(object : PhoneOutput.Listener {
            override fun interrupt(reason: Interruption) = client.interrupt(reason)
            override fun resume(reason: Interruption) = client.resume(reason)
            override fun changed() = client.outputChanged()
            override fun lostForGood() = client.stop(SpeakerEnd("focus"))
        })
        // The service must exist before Android puts the app to sleep, not only when sound arrives.
        changed(context, client.status)
        if (!SpeakerService.start(context)) client.stop(SpeakerEnd("failed", "Android did not allow playback to start. Open the app and try again."))
    }

    private fun changed(context: Context, now: SpeakerStatus) {
        // The screen counts down with System.nanoTime.
        mutableStatus.value = now.copy(endsAt = now.endsAt?.let { it - SystemClock.elapsedRealtimeNanos() + System.nanoTime() })
        if (!now.isOurs && running) {
            running = false
            output?.end()
        }
        // Not earlier: while the laptop's user is still deciding, music on this phone may go on.
        if (now.phase == SpeakerPhase.CONNECTING || now.phase == SpeakerPhase.PLAYING) output(context).takeFocus()
    }
}
