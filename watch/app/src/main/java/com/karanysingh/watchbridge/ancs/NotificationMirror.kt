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
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    init {
        manager.createNotificationChannels(
            listOf(
                NotificationChannel(CHANNEL_ALERTS, "iPhone notifications", NotificationManager.IMPORTANCE_HIGH),
                NotificationChannel(CHANNEL_CALLS, "iPhone calls", NotificationManager.IMPORTANCE_HIGH),
                NotificationChannel(CHANNEL_QUIET, "iPhone notifications (silent)", NotificationManager.IMPORTANCE_LOW),
                NotificationChannel(CHANNEL_MEDS, "Medication reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 600, 300, 600, 300, 600)
                },
            ),
        )
    }

    /** Returns false if the app is muted and nothing was shown. */
    fun show(n: IosNotification, appName: String): Boolean {
        if (apps.isMuted(n.appId)) return false

        val isMedReminder = isMedicationReminder(n)
        // Already on the iPhone before we connected, or marked silent by iOS: show, but don't buzz.
        val channel = when {
            n.isPreExisting || n.isSilent -> CHANNEL_QUIET
            isMedReminder -> CHANNEL_MEDS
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

        if (isMedReminder) {
            // Opens today's medications on the watch, also when the screen is off.
            val open = PendingIntent.getActivity(
                context, MEDS_REQUEST_CODE,
                Intent(context, com.karanysingh.watchbridge.MainActivity::class.java)
                    .putExtra(com.karanysingh.watchbridge.MainActivity.EXTRA_SCREEN, "meds")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            builder.setCategory(Notification.CATEGORY_REMINDER)
                .setContentIntent(open)
                .setFullScreenIntent(open, true)
        }

        if (n.hasPositiveAction) {
            builder.addAction(action(n.uid, positive = true, label = n.positiveLabel ?: "OK"))
        }
        if (n.hasNegativeAction) {
            builder.addAction(action(n.uid, positive = false, label = n.negativeLabel ?: "Clear"))
        }

        manager.notify(TAG, n.uid, builder.build())
        if (isMedReminder && !n.isPreExisting) remindAgain(n.uid, builder.build(), REPEATS)
        return true
    }

    /** Buzz again every [REPEAT_MS] while the reminder is still there (iOS removes it once it's handled on the iPhone). */
    private fun remindAgain(uid: Int, notification: Notification, left: Int) {
        if (left <= 0) return
        handler.postDelayed({
            val stillShown = manager.activeNotifications.any { it.tag == TAG && it.id == uid }
            if (stillShown) {
                manager.notify(TAG, uid, notification)
                remindAgain(uid, notification, left - 1)
            }
        }, REPEAT_MS)
    }

    /** Pending repeats stop by themselves once the notification is gone. */
    fun remove(uid: Int) = manager.cancel(TAG, uid)

    private fun isMedicationReminder(n: IosNotification): Boolean {
        if (n.appId != HEALTH_APP) return false
        val text = "${n.title} ${n.subtitle} ${n.message}".lowercase()
        return MED_WORDS.any { it in text }
    }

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
        const val CHANNEL_MEDS = "ios_meds"

        private const val HEALTH_APP = "com.apple.Health"
        private val MED_WORDS = listOf("medication", "medicine", "dose", "pill", "tablet")
        private const val MEDS_REQUEST_CODE = 0x6D65
        private const val REPEATS = 4
        private const val REPEAT_MS = 2 * 60_000L

        private fun Context.getSharedNotificationManager() =
            getSystemService(NotificationManager::class.java)
    }
}
