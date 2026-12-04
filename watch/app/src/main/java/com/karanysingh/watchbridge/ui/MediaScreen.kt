package com.karanysingh.watchbridge.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.mutableStateOf
import kotlin.math.abs
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.CircularProgressIndicator
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.karanysingh.watchbridge.ams.AmsClient
import com.karanysingh.watchbridge.ams.AmsClient.Command
import kotlinx.coroutines.delay

@Composable
fun MediaScreen(np: AmsClient.NowPlaying, cover: Bitmap?, onCommand: (Command) -> Unit) {
    // Tick once a second so the progress ring moves between AMS updates.
    var now by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(np.isPlaying) {
        while (np.isPlaying) {
            now = android.os.SystemClock.elapsedRealtime()
            delay(1_000)
        }
    }

    // Bezel / crown: every ~45 px of rotation is one volume step on the iPhone.
    val focus = remember { FocusRequester() }
    var rotary by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) { focus.requestFocus() }

    val progress = if (np.durationSec > 0) (np.positionSec(now) / np.durationSec).toFloat() else 0f

    // Swipe up or down switches between the controls and the plain cover.
    val hasCover = cover != null && np.hasTrack
    var showCover by remember { mutableStateOf(false) }
    if (!hasCover) showCover = false
    val coverOnly by animateFloatAsState(if (showCover) 1f else 0f, tween(300), label = "cover")

    MaterialTheme {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onRotaryScrollEvent { event ->
                    rotary += event.verticalScrollPixels
                    while (rotary >= ROTARY_STEP) { onCommand(Command.VOLUME_UP); rotary -= ROTARY_STEP }
                    while (rotary <= -ROTARY_STEP) { onCommand(Command.VOLUME_DOWN); rotary += ROTARY_STEP }
                    true
                }
                .pointerInput(hasCover) {
                    if (!hasCover) return@pointerInput
                    var dragged = 0f
                    detectVerticalDragGestures(
                        onDragStart = { dragged = 0f },
                        onDragEnd = { if (abs(dragged) > SWIPE_DP.dp.toPx()) showCover = !showCover },
                    ) { _, dy -> dragged += dy }
                }
                .focusRequester(focus)
                .focusable(),
            contentAlignment = Alignment.Center,
        ) {
            if (hasCover) {
                Image(
                    bitmap = cover!!.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    // Blur softens the cover's outlines so it reads as a backdrop, not a picture.
                    modifier = Modifier.fillMaxSize().blur((14 * (1 - coverOnly)).dp),
                )
                // Dim it so the text stays readable, darker toward the round edge.
                Box(
                    Modifier.fillMaxSize().alpha(1 - coverOnly).background(
                        Brush.radialGradient(
                            0.0f to Color.Black.copy(alpha = 0.45f),
                            0.7f to Color.Black.copy(alpha = 0.6f),
                            1.0f to Color.Black.copy(alpha = 0.9f),
                        ),
                    ),
                )
            }
            CircularProgressIndicator(
                progress = progress,
                modifier = Modifier.fillMaxSize().padding(4.dp),
                startAngle = 300f,
                endAngle = 240f,
                strokeWidth = 4.dp,
                indicatorColor = Color(0xFF7CE0A3),
            )

            // Buttons need ~160 dp across; text keeps a wider inset (TEXT_INSET) for the round edge.
            // Hidden (and not tappable) while the plain cover shows.
            if (coverOnly < 1f) Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).alpha(1 - coverOnly),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                if (!np.available) {
                    Text("iPhone not connected", modifier = Modifier.padding(horizontal = TEXT_INSET), textAlign = TextAlign.Center)
                    return@Column
                }
                if (!np.hasTrack) {
                    Text("Nothing playing\non iPhone", modifier = Modifier.padding(horizontal = TEXT_INSET), textAlign = TextAlign.Center)
                    return@Column
                }

                Text(
                    np.playerName.ifBlank { "iPhone" },
                    modifier = Modifier.padding(horizontal = TEXT_INSET),
                    style = MaterialTheme.typography.caption2,
                    color = MaterialTheme.colors.onSurfaceVariant,
                )
                Text(
                    np.title.ifBlank { "—" },
                    modifier = Modifier.padding(horizontal = TEXT_INSET),
                    style = MaterialTheme.typography.title3,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
                if (np.artist.isNotBlank()) {
                    Text(
                        np.artist,
                        modifier = Modifier.padding(horizontal = TEXT_INSET),
                        style = MaterialTheme.typography.body2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colors.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(10.dp))

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallButton(MediaIcons.Previous, "Previous") { onCommand(Command.PREVIOUS_TRACK) }
                    Button(
                        onClick = { onCommand(if (np.isPlaying) Command.PAUSE else Command.PLAY) },
                        modifier = Modifier.size(ButtonDefaults.DefaultButtonSize),
                    ) {
                        Icon(if (np.isPlaying) MediaIcons.Pause else MediaIcons.Play, if (np.isPlaying) "Pause" else "Play")
                    }
                    SmallButton(MediaIcons.Next, "Next") { onCommand(Command.NEXT_TRACK) }
                }

                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SmallButton(MediaIcons.VolumeDown, "Volume down") { onCommand(Command.VOLUME_DOWN) }
                    Text(
                        np.volume?.let { "${(it * 100).toInt()}%" } ?: "",
                        style = MaterialTheme.typography.caption2,
                    )
                    SmallButton(MediaIcons.VolumeUp, "Volume up") { onCommand(Command.VOLUME_UP) }
                }
            }
        }
    }
}

@Composable
private fun SmallButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.secondaryButtonColors(),
        modifier = Modifier.size(ButtonDefaults.SmallButtonSize),
    ) {
        Icon(icon, description, modifier = Modifier.size(20.dp))
    }
}

private const val ROTARY_STEP = 45f
private const val SWIPE_DP = 40
private val TEXT_INSET = 18.dp

/** Material icon paths, so we don't pull in the whole icons library. */
private object MediaIcons {
    val Play = icon("Play", "M8 5v14l11-7z")
    val Pause = icon("Pause", "M6 19h4V5H6v14zm8-14v14h4V5h-4z")
    val Next = icon("Next", "M6 18l8.5-6L6 6v12zM16 6v12h2V6h-2z")
    val Previous = icon("Previous", "M6 6h2v12H6zm3.5 6l8.5 6V6z")
    val VolumeUp = icon(
        "VolumeUp",
        "M3 9v6h4l5 5V4L7 9H3zm13.5 3c0-1.77-1.02-3.29-2.5-4.03v8.05c1.48-.73 2.5-2.25 2.5-4.02z" +
            "M14 3.23v2.06c2.89.86 5 3.54 5 6.71s-2.11 5.85-5 6.71v2.06c4.01-.91 7-4.49 7-8.77s-2.99-7.86-7-8.77z",
    )
    val VolumeDown = icon("VolumeDown", "M18.5 12c0-1.77-1.02-3.29-2.5-4.03v8.05c1.48-.73 2.5-2.25 2.5-4.02zM5 9v6h4l5 5V4L9 9H5z")

    private fun icon(name: String, path: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(pathData = addPathNodes(path), fill = SolidColor(Color.White))
        .build()
}
