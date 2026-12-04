package com.karanysingh.watchbridge.ams

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * AMS (Apple Media Service): now-playing info and remote control for whatever is
 * playing on the iPhone (Music, Spotify, YouTube, podcasts…). Main-thread only.
 *
 * Setup: subscribe to Remote Command and Entity Update, then write which attributes
 * we want ([registrations]). iOS then pushes changes as (entity, attribute, flags, value).
 */
object AmsClient {

    // Entities and attributes (Apple "AMS Specification")
    private const val ENTITY_PLAYER = 0
    private const val ENTITY_TRACK = 2
    private const val PLAYER_NAME = 0
    private const val PLAYER_PLAYBACK_INFO = 1
    private const val PLAYER_VOLUME = 2
    private const val TRACK_ARTIST = 0
    private const val TRACK_ALBUM = 1
    private const val TRACK_TITLE = 2
    private const val TRACK_DURATION = 3

    enum class Command(val id: Byte) {
        PLAY(0), PAUSE(1), TOGGLE_PLAY_PAUSE(2), NEXT_TRACK(3), PREVIOUS_TRACK(4),
        VOLUME_UP(5), VOLUME_DOWN(6), ADVANCE_REPEAT(7), ADVANCE_SHUFFLE(8),
        SKIP_FORWARD(9), SKIP_BACKWARD(10), LIKE(11), DISLIKE(12), BOOKMARK(13);

        companion object {
            fun from(id: Int) = entries.firstOrNull { it.id.toInt() == id }
        }
    }

    enum class PlaybackState { PAUSED, PLAYING, REWINDING, FAST_FORWARDING }

    data class NowPlaying(
        val available: Boolean = false,
        val playerName: String = "",
        val title: String = "",
        val artist: String = "",
        val album: String = "",
        val durationSec: Double = 0.0,
        val state: PlaybackState = PlaybackState.PAUSED,
        val rate: Double = 0.0,
        val elapsedSec: Double = 0.0,
        /** elapsedRealtime when [elapsedSec] was reported, to extrapolate progress. */
        val elapsedAt: Long = 0L,
        val volume: Float? = null,
        val supported: Set<Command> = emptySet(),
    ) {
        val isPlaying get() = state == PlaybackState.PLAYING
        val hasTrack get() = title.isNotBlank() || playerName.isNotBlank()

        fun positionSec(now: Long = SystemClock.elapsedRealtime()): Double {
            val moved = if (isPlaying) (now - elapsedAt) / 1000.0 * rate else 0.0
            val pos = elapsedSec + moved
            return if (durationSec > 0) pos.coerceIn(0.0, durationSec) else pos.coerceAtLeast(0.0)
        }
    }

    private val _state = MutableStateFlow(NowPlaying())
    val state: StateFlow<NowPlaying> = _state

    /** Writes to Entity Update that register for the attributes we show. */
    val registrations: List<ByteArray> = listOf(
        byteArrayOf(ENTITY_PLAYER.toByte(), PLAYER_NAME.toByte(), PLAYER_PLAYBACK_INFO.toByte(), PLAYER_VOLUME.toByte()),
        byteArrayOf(
            ENTITY_TRACK.toByte(), TRACK_ARTIST.toByte(), TRACK_ALBUM.toByte(),
            TRACK_TITLE.toByte(), TRACK_DURATION.toByte(),
        ),
    )

    fun onSubscribed() = _state.update { it.copy(available = true) }

    fun reset() {
        _state.value = NowPlaying()
    }

    /** Remote Command notifications list the commands the current player supports. */
    fun onRemoteCommand(value: ByteArray) {
        val supported = value.asList().mapNotNull { Command.from(it.toInt() and 0xFF) }.toSet()
        _state.update { it.copy(supported = supported) }
    }

    fun onEntityUpdate(value: ByteArray) {
        if (value.size < 3) return
        val entity = value[0].toInt() and 0xFF
        val attribute = value[1].toInt() and 0xFF
        // value[2] bit 0 = truncated; with MTU 247 titles fit, so the short value is used as-is.
        val text = String(value, 3, value.size - 3, Charsets.UTF_8)
        android.util.Log.d("WatchBridge", "AMS update: entity $entity attribute $attribute, ${text.length} chars")

        _state.update { s ->
            when (entity) {
                ENTITY_PLAYER -> when (attribute) {
                    PLAYER_NAME -> s.copy(playerName = text)
                    PLAYER_PLAYBACK_INFO -> parsePlaybackInfo(s, text)
                    PLAYER_VOLUME -> s.copy(volume = text.toFloatOrNull())
                    else -> s
                }
                ENTITY_TRACK -> when (attribute) {
                    TRACK_ARTIST -> s.copy(artist = text)
                    TRACK_ALBUM -> s.copy(album = text)
                    TRACK_TITLE -> s.copy(title = text)
                    TRACK_DURATION -> s.copy(durationSec = text.toDoubleOrNull() ?: 0.0)
                    else -> s
                }
                else -> s
            }
        }
    }

    /** "state,rate,elapsed", e.g. "1,1.0,42.17". Any field may be empty. */
    private fun parsePlaybackInfo(s: NowPlaying, text: String): NowPlaying {
        val parts = text.split(',')
        val state = parts.getOrNull(0)?.toIntOrNull()?.let { PlaybackState.entries.getOrNull(it) } ?: s.state
        return s.copy(
            state = state,
            rate = parts.getOrNull(1)?.toDoubleOrNull() ?: s.rate,
            elapsedSec = parts.getOrNull(2)?.toDoubleOrNull() ?: s.elapsedSec,
            elapsedAt = SystemClock.elapsedRealtime(),
        )
    }
}
