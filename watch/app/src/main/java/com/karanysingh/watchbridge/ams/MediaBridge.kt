package com.karanysingh.watchbridge.ams

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.MediaMetadata
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.SystemClock
import com.karanysingh.watchbridge.MainActivity
import com.karanysingh.watchbridge.ble.BridgeService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Presents the iPhone's player as a media session on the watch, so Wear OS's own media
 * controls, the media notification and the volume keys/bezel all drive the iPhone.
 * Everything the session is asked to do is forwarded to the iPhone via [send].
 */
class MediaBridge(
    private val context: Context,
    private val send: (AmsClient.Command) -> Unit,
) {
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val volume = object : VolumeProvider(VOLUME_CONTROL_RELATIVE, VOLUME_STEPS, VOLUME_STEPS / 2) {
        override fun onAdjustVolume(direction: Int) {
            when {
                direction > 0 -> send(AmsClient.Command.VOLUME_UP)
                direction < 0 -> send(AmsClient.Command.VOLUME_DOWN)
            }
        }
    }

    private val session = MediaSession(context, "WatchBridge-iPhone").apply {
        setCallback(object : MediaSession.Callback() {
            override fun onPlay() = send(AmsClient.Command.PLAY)
            override fun onPause() = send(AmsClient.Command.PAUSE)
            override fun onSkipToNext() = send(AmsClient.Command.NEXT_TRACK)
            override fun onSkipToPrevious() = send(AmsClient.Command.PREVIOUS_TRACK)
            override fun onFastForward() = send(AmsClient.Command.SKIP_FORWARD)
            override fun onRewind() = send(AmsClient.Command.SKIP_BACKWARD)
        })
        setPlaybackToRemote(volume)
        setSessionActivity(
            PendingIntent.getActivity(
                context, 0,
                // SINGLE_TOP + CLEAR_TOP: if the app is already open, it gets onNewIntent and switches
                // to Now Playing instead of just coming to the front on whatever screen it was on.
                Intent(context, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_SCREEN, "media")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        )
    }

    init {
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, "iPhone media", NotificationManager.IMPORTANCE_LOW),
        )
        scope.launch {
            AmsClient.state.collect(::render)
        }
    }

    fun release() {
        scope.cancel()
        notifications.cancel(NOTIFICATION_ID)
        session.release()
    }

    private fun render(np: AmsClient.NowPlaying) {
        if (!np.available || !np.hasTrack) {
            session.isActive = false
            notifications.cancel(NOTIFICATION_ID)
            return
        }

        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, np.title.ifBlank { np.playerName })
                .putString(MediaMetadata.METADATA_KEY_ARTIST, np.artist)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, np.album)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, (np.durationSec * 1000).toLong())
                .build(),
        )
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                        PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS,
                )
                .setState(
                    if (np.isPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    (np.elapsedSec * 1000).toLong(),
                    if (np.isPlaying) np.rate.toFloat() else 0f,
                    np.elapsedAt.takeIf { it > 0 } ?: SystemClock.elapsedRealtime(),
                )
                .build(),
        )
        np.volume?.let { volume.currentVolume = (it * VOLUME_STEPS).roundToInt().coerceIn(0, VOLUME_STEPS) }
        session.isActive = true

        notifications.notify(NOTIFICATION_ID, buildNotification(np))
    }

    private fun buildNotification(np: AmsClient.NowPlaying): Notification {
        val playPause = if (np.isPlaying) {
            action(android.R.drawable.ic_media_pause, "Pause", AmsClient.Command.PAUSE)
        } else {
            action(android.R.drawable.ic_media_play, "Play", AmsClient.Command.PLAY)
        }
        return Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(np.title.ifBlank { np.playerName })
            .setContentText(np.artist)
            .setSubText(np.playerName.ifBlank { "iPhone" })
            .setOngoing(np.isPlaying)
            .setGroup("media") // keep it out of the iPhone notifications' bundle (see BridgeService)
            .setOnlyAlertOnce(true)
            .setContentIntent(session.controller.sessionActivity)
            .addAction(action(android.R.drawable.ic_media_previous, "Previous", AmsClient.Command.PREVIOUS_TRACK))
            .addAction(playPause)
            .addAction(action(android.R.drawable.ic_media_next, "Next", AmsClient.Command.NEXT_TRACK))
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(session.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2),
            )
            .build()
    }

    private fun action(icon: Int, title: String, command: AmsClient.Command): Notification.Action {
        val intent = Intent(context, BridgeService::class.java)
            .setAction(BridgeService.ACTION_MEDIA)
            .putExtra(BridgeService.EXTRA_MEDIA_COMMAND, command.name)
        val pending = PendingIntent.getService(
            context, 100 + command.id, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(context, icon), title, pending)
            .build()
    }

    private companion object {
        const val CHANNEL = "ios_media"
        const val NOTIFICATION_ID = 3
        const val VOLUME_STEPS = 16
    }
}
