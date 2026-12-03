package com.karanysingh.watchbridge.ancs

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.karanysingh.watchbridge.ble.BridgeService

/** Shows iPhone notifications as native Wear OS notifications. */
class NotificationMirror(private val context: Context, private val apps: AppRegistry) {

    private val manager = context.getSharedNotificationManager()

    init {
        manager.createNotificationChannels(
            listOf(
                NotificationChannel(CHANNEL_ALERTS, "iPhone notifications", NotificationManager.IMPORTANCE_HIGH),
                NotificationChannel(CHANNEL_CALLS, "iPhone calls", NotificationManager.IMPORTANCE_HIGH),
                NotificationChannel(CHANNEL_QUIET, "iPhone notifications (silent)", NotificationManager.IMPORTANCE_LOW),
            ),
        )
    }

    /** Returns false if the app is muted and nothing was shown. */
    fun show(n: IosNotification, appName: String): Boolean {
        if (apps.isMuted(n.appId)) return false

        // Already on the iPhone before we connected, or marked silent by iOS: show, but don't buzz.
        val channel = when {
            n.isPreExisting || n.isSilent -> CHANNEL_QUIET
            n.category.isCall -> CHANNEL_CALLS
            else -> CHANNEL_ALERTS
        }
        val title = n.title.ifBlank { appName }
        val body = listOf(n.subtitle, n.message).filter { it.isNotBlank() }.joinToString("\n")

        val builder = Notification.Builder(context, channel)
            .setSmallIcon(if (n.category.isCall) android.R.drawable.sym_call_incoming else android.R.drawable.stat_notify_chat)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setSubText(appName)
            .setAutoCancel(false)
            .setOnlyAlertOnce(n.isPreExisting)
            .setCategory(if (n.category.isCall) Notification.CATEGORY_CALL else Notification.CATEGORY_MESSAGE)

        n.dateMillis?.let { builder.setWhen(it).setShowWhen(true) }

        if (n.hasPositiveAction) {
            builder.addAction(action(n.uid, positive = true, label = n.positiveLabel ?: "OK"))
        }
        if (n.hasNegativeAction) {
            builder.addAction(action(n.uid, positive = false, label = n.negativeLabel ?: "Clear"))
        }

        manager.notify(TAG, n.uid, builder.build())
        return true
    }

    fun remove(uid: Int) = manager.cancel(TAG, uid)

    /** Clear everything mirrored; iOS resends what's still on the iPhone after reconnecting. */
    fun clearAll() {
        manager.activeNotifications.filter { it.tag == TAG }.forEach { manager.cancel(TAG, it.id) }
    }

    private fun action(uid: Int, positive: Boolean, label: String): Notification.Action {
        val intent = Intent(context, BridgeService::class.java)
            .setAction(BridgeService.ACTION_ANCS_PERFORM)
            .putExtra(BridgeService.EXTRA_UID, uid)
            .putExtra(BridgeService.EXTRA_POSITIVE, positive)
        val pending = PendingIntent.getService(
            context,
            uid * 2 + if (positive) 0 else 1,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Action.Builder(null, label, pending).build()
    }

    companion object {
        const val TAG = "ios"
        const val CHANNEL_ALERTS = "ios_alerts"
        const val CHANNEL_CALLS = "ios_calls"
        const val CHANNEL_QUIET = "ios_quiet"

        private fun Context.getSharedNotificationManager() =
            getSystemService(NotificationManager::class.java)
    }
}
