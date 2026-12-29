package io.github.hamzax82ik.pocketmic

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import io.github.hamzax82ik.pocketmic.core.SpeakerStatus
import io.github.hamzax82ik.pocketmic.ui.speakerCard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Keeps playback alive while the screen is off, and shows the notification with Mute and Stop.
 * The work itself happens in [Speaker]. This service only follows its status: it ends with the
 * session, and the session ends with it. It is a media service and never uses the microphone.
 */
class SpeakerService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val card = SessionNotification(this, CHANNEL, "Playing sound from the laptop", R.drawable.ic_stat_speaker, R.drawable.ic_stat_speaker_muted)
    private var locks: SessionLocks? = null
    private var following: Job? = null
    private var laptop = ""
    private var lastStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        val session = intent?.data?.schemeSpecificPart
        when (intent?.action) {
            SessionCommand.START -> begin(session.orEmpty())
            SessionCommand.MUTE -> Speaker.setMuted(this, true, session)
            SessionCommand.UNMUTE -> Speaker.setMuted(this, false, session)
            SessionCommand.STOP -> Speaker.stop(session)
        }
        // A button from an earlier session, or Android restarted the app. Nothing plays by itself.
        if (Speaker.session == null) end()
        return START_NOT_STICKY
    }

    private fun begin(session: String) {
        // Must happen within seconds of startForegroundService, even if the session is over already.
        val notification = card.build(session, Speaker.status.value.muted) { speakerCard(Speaker.status.value) }
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            else startForeground(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            return Speaker.stop()
        } catch (_: IllegalStateException) {
            return Speaker.stop()
        }
        if (following != null) return
        locks = SessionLocks(this, wifi = true, Speaker::retryNow)
        following = scope.launch(start = CoroutineStart.LAZY) { Speaker.status.collect(::show) }.also { it.start() }
    }

    private fun show(status: SpeakerStatus) {
        val session = Speaker.session ?: return end()
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, card.build(session, status.muted) { speakerCard(status) })
    }

    private fun end() {
        release()
        stopForeground(STOP_FOREGROUND_REMOVE)
        // With the id, Android keeps the service if the user has already pressed Start again.
        stopSelf(lastStartId)
    }

    private fun release() {
        following?.cancel()
        following = null
        locks?.release()
        locks = null
    }

    override fun onDestroy() {
        // Android ended the service during a session. Never play on without the notification. After a
        // normal end, a newer session may have started already. That one is not touched.
        if (following != null) Speaker.stop()
        release()
        scope.cancel()
        // Android has removed the notification already. But if the status changed at that very moment,
        // [show] has put it up again, and then nobody would ever take it away.
        getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        super.onDestroy()
    }

    companion object {
        internal const val CHANNEL = "speaker"
        private const val NOTIFICATION_ID = 2

        /** Call only while the app is visible. False if Android refuses. */
        internal fun start(context: Context): Boolean = try {
            context.startForegroundService(SessionCommand.intent(context, SpeakerService::class.java, SessionCommand.START, Speaker.session.orEmpty()))
            true
        } catch (_: IllegalStateException) {
            false
        }
    }
}
