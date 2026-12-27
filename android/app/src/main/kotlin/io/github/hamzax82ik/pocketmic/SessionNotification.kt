package io.github.hamzax82ik.pocketmic

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import io.github.hamzax82ik.pocketmic.ui.SessionCard

/**
 * The commands for a running session. The session is part of the address, not an extra: Android treats
 * two buttons that differ only in their extras as the same one.
 */
internal object SessionCommand {
    const val START = "start"

    // Two commands instead of "toggle": tapping Mute twice in a hurry must not unmute.
    const val MUTE = "mute"
    const val UNMUTE = "unmute"
    const val STOP = "stop"

    fun uri(session: String): Uri = Uri.fromParts("duovaaz-session", session, null)

    fun intent(context: Context, service: Class<out Service>, action: String, session: String): Intent =
        Intent(context, service).setAction(action).setData(uri(session))
}

/**
 * The notification with Mute and Stop. Both modes use it, with their own channel and icons.
 *
 * While it is closed, Android draws the notification itself, from the title and the text. Opened,
 * it shows our own card with the two buttons. The same two buttons are also added as actions:
 * a watch, for example, cannot draw the card and shows the actions instead.
 */
internal class SessionNotification(
    private val service: Service, private val channel: String, private val channelName: String, private val icon: Int, private val mutedIcon: Int,
) {
    /** @param card builds the text, with or without the name of the laptop. */
    fun build(session: String, muted: Boolean, card: (hideLaptop: Boolean) -> SessionCard): Notification {
        service.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(channel, channelName, NotificationManager.IMPORTANCE_LOW))
        fun command(name: String) = PendingIntent.getService(
            service, name.hashCode(), SessionCommand.intent(service, service.javaClass, name, session), PendingIntent.FLAG_IMMUTABLE,
        )
        fun action(icon: Int, label: String, intent: PendingIntent, unlockFirst: Boolean = false) =
            Notification.Action.Builder(Icon.createWithResource(service, icon), label, intent)
                .apply { if (Build.VERSION.SDK_INT >= 31) setAuthenticationRequired(unlockFirst) }.build()
        val open = PendingIntent.getActivity(service, 0, Intent(service, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val icon = if (muted) mutedIcon else icon
        val muteLabel = if (muted) "Unmute" else "Mute"
        val stop = command(SessionCommand.STOP)
        // On a locked phone, Android asks for the PIN before it opens a window, but not before a command.
        val muteButton = if (!muted) command(SessionCommand.MUTE)
            else PendingIntent.getActivity(service, 1, UnmuteActivity.intent(service, session), PendingIntent.FLAG_IMMUTABLE)

        fun builder(card: SessionCard) = Notification.Builder(service, channel)
            .setSmallIcon(icon)
            .setContentTitle(card.title)
            .setContentText(card.text)
            .setColor(service.getColor(R.color.card))
            .setColorized(true)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(action(icon, muteLabel, command(if (muted) SessionCommand.UNMUTE else SessionCommand.MUTE), unlockFirst = muted))
            .addAction(action(R.drawable.ic_stop, service.getString(R.string.stop), stop))
            .apply { if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE) }

        // Android picks one of the two. If the user hides details on the lock screen, it shows the
        // second one there. That one has the buttons but does not name the laptop.
        val withoutDetails = card(true).let {
            builder(it).setCustomContentView(privateCard(it, muteLabel, muteButton, stop)).setVisibility(Notification.VISIBILITY_PUBLIC).build()
        }
        // Android colours only cards of a running service, and marks only the main one by itself.
        withoutDetails.flags = withoutDetails.flags or Notification.FLAG_FOREGROUND_SERVICE
        return card(false).let {
            builder(it).setCustomBigContentView(openedCard(it, icon, muteLabel, muteButton, stop))
                .setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(withoutDetails).build()
        }
    }

    private fun cardViews(layout: Int, card: SessionCard, muteLabel: String, mute: PendingIntent, stop: PendingIntent) =
        RemoteViews(service.packageName, layout).apply {
            setTextViewText(R.id.card_title, card.title)
            setTextViewText(R.id.card_mute, muteLabel)
            setOnClickPendingIntent(R.id.card_mute, mute)
            setOnClickPendingIntent(R.id.card_stop, stop)
            // Android 12 and newer add the edges, the icon and the name of the app.
            if (Build.VERSION.SDK_INT >= 31) setViewPadding(R.id.card, 0, 0, 0, 0)
        }

    /** One line without details. Its text only grows a little, or the buttons would not fit. */
    private fun privateCard(card: SessionCard, muteLabel: String, mute: PendingIntent, stop: PendingIntent) =
        cardViews(R.layout.notification_card_private, card, muteLabel, mute, stop).apply {
            val scale = service.resources.configuration.fontScale
            if (scale > 1.1f) for ((view, size) in listOf(R.id.card_title to 14, R.id.card_mute to 15, R.id.card_stop to 15)) {
                setTextViewTextSize(view, TypedValue.COMPLEX_UNIT_SP, size * 1.1f / scale)
            }
        }

    private fun openedCard(card: SessionCard, icon: Int, muteLabel: String, mute: PendingIntent, stop: PendingIntent) =
        cardViews(R.layout.notification_card, card, muteLabel, mute, stop).apply {
            setTextViewText(R.id.card_text, card.text)
            setViewVisibility(R.id.card_text, if (card.text.isEmpty()) View.GONE else View.VISIBLE)
            if (Build.VERSION.SDK_INT >= 31) {
                setViewVisibility(R.id.card_header, View.GONE)
            } else {
                setImageViewResource(R.id.card_icon, icon)
                setInt(R.id.card_icon, "setColorFilter", service.getColor(R.color.card_secondary))
            }
            // Both buttons must fit next to each other, also with very large text.
            val scale = service.resources.configuration.fontScale
            if (scale > 1f) for (button in listOf(R.id.card_mute, R.id.card_stop)) {
                setTextViewTextSize(button, TypedValue.COMPLEX_UNIT_SP, 17 * minOf(1f, 1.3f / scale))
                val edge = (14 * service.resources.displayMetrics.density).toInt()
                setViewPadding(button, edge, 0, edge, 0)
            }
        }
}
