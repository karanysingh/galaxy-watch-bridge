package com.karanysingh.watchbridge.find

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Handler
import android.os.VibrationEffect
import android.os.VibratorManager
import com.karanysingh.watchbridge.ble.BridgeService

/** "Find my watch": vibrate + alarm sound + a notification with a "Found it" button. */
class WatchFinder(private val context: Context, private val handler: Handler) {

    private val vibrator = context.getSystemService(VibratorManager::class.java).defaultVibrator
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private var ringtone: Ringtone? = null
    var isRinging = false
        private set

    private val autoStop = Runnable { stop() }

    init {
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, "Find my watch", NotificationManager.IMPORTANCE_HIGH),
        )
    }

    fun start() {
        if (isRinging) return
        isRinging = true

        val pattern = longArrayOf(0, 600, 400)
        vibrator.vibrate(VibrationEffect.createWaveform(pattern, 0))

        val uri = RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        ringtone = uri?.let { RingtoneManager.getRingtone(context, it) }?.apply {
            audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            isLooping = true
            play()
        }

        val stop = PendingIntent.getService(
            context, 200,
            Intent(context, BridgeService::class.java).setAction(BridgeService.ACTION_FOUND_WATCH),
            PendingIntent.FLAG_IMMUTABLE,
        )
        notifications.notify(
            NOTIFICATION_ID,
            Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("Your iPhone is looking for this watch")
                .setContentText("Tap Found it to stop")
                .setCategory(Notification.CATEGORY_ALARM)
                .setOngoing(true)
                .setContentIntent(stop)
                .addAction(Notification.Action.Builder(null, "Found it", stop).build())
                .build(),
        )
        handler.postDelayed(autoStop, MAX_DURATION_MS)
    }

    fun stop() {
        if (!isRinging) return
        isRinging = false
        handler.removeCallbacks(autoStop)
        vibrator.cancel()
        ringtone?.stop()
        ringtone = null
        notifications.cancel(NOTIFICATION_ID)
    }

    private companion object {
        const val CHANNEL = "find_watch"
        const val NOTIFICATION_ID = 4
        const val MAX_DURATION_MS = 60_000L
    }
}
