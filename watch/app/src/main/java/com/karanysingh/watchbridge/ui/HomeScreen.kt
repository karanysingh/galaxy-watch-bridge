package com.karanysingh.watchbridge.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import androidx.wear.compose.material.ToggleChip
import androidx.wear.compose.material.ToggleChipDefaults
import com.karanysingh.watchbridge.ams.AmsClient
import com.karanysingh.watchbridge.ancs.AppRegistry
import com.karanysingh.watchbridge.ble.BridgeState
import com.karanysingh.watchbridge.ble.BridgeState.Phase
import com.karanysingh.watchbridge.calendar.CalendarStore
import com.karanysingh.watchbridge.health.HealthStore
import com.karanysingh.watchbridge.weather.WeatherStore
import com.karanysingh.watchbridge.weather.deg
import androidx.compose.ui.platform.LocalContext
import java.text.DateFormat
import java.util.Date

@Composable
fun HomeScreen(
    state: BridgeState.Snapshot,
    apps: List<AppRegistry.App>,
    nowPlaying: AmsClient.NowPlaying,
    health: HealthStore.Stats,
    calendar: CalendarStore.Feed,
    weather: WeatherStore.State,
    onRefreshWeather: () -> Unit,
    onOpenAgenda: () -> Unit,
    onSyncHealth: () -> Unit,
    onOpenMedia: () -> Unit,
    onConnect: () -> Unit,
    onPing: () -> Unit,
    onTestNotification: () -> Unit,
    onFindPhone: () -> Unit,
    onFoundWatch: () -> Unit,
    onToggleApp: (AppRegistry.App) -> Unit,
    onForget: () -> Unit,
) {
    val listState = rememberScalingLazyListState()
    MaterialTheme {
        Scaffold(timeText = { TimeText() }) {
            ScalingLazyColumn(state = listState, modifier = Modifier.fillMaxWidth()) {
                item {
                    Text(
                        state.iphoneName ?: "Watch Bridge",
                        style = MaterialTheme.typography.title3,
                        textAlign = TextAlign.Center,
                    )
                }
                item {
                    Text(
                        state.phase.label,
                        style = MaterialTheme.typography.body2,
                        color = phaseColor(state.phase),
                        textAlign = TextAlign.Center,
                    )
                }
                if (state.phase == Phase.CONNECTED) {
                    item {
                        val details = buildList {
                            add(if (state.ancsAvailable) "Notifications ✓" else "Notifications ✗")
                            add(if (state.bridgeAppReachable) "iPhone app ✓" else "iPhone app closed")
                            state.lastPingMs?.let { add("Ping $it ms") }
                            state.phoneBatteryPercent?.let { add("🔋 $it%${if (state.phoneCharging) "⚡" else ""}") }
                            state.clockOffsetSec?.let { add(if (kotlin.math.abs(it) <= 2) "Clock ✓" else "Clock ${it}s off") }
                        }.joinToString(" · ")
                        Text(
                            details,
                            style = MaterialTheme.typography.caption3,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                    }
                }

                when (state.phase) {
                    Phase.IDLE, Phase.NEEDS_PERMISSION -> item {
                        Chip(
                            onClick = onConnect,
                            label = { Text("Connect") },
                            colors = ChipDefaults.primaryChipColors(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Phase.CONNECTED -> {
                        if (state.watchRinging) {
                            item {
                                Chip(
                                    onClick = onFoundWatch,
                                    label = { Text("Found it — stop") },
                                    colors = ChipDefaults.primaryChipColors(backgroundColor = Color(0xFFF28B82)),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                        if (state.bridgeAppReachable) {
                            item {
                                Chip(
                                    onClick = onFindPhone,
                                    label = { Text(if (state.findingPhone) "Stop ringing iPhone" else "Find my iPhone") },
                                    colors = if (state.findingPhone) {
                                        ChipDefaults.primaryChipColors(backgroundColor = Color(0xFFFDD663))
                                    } else {
                                        ChipDefaults.primaryChipColors()
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                        item {
                            Chip(
                                onClick = onOpenMedia,
                                label = { Text("Media") },
                                secondaryLabel = {
                                    Text(
                                        when {
                                            !nowPlaying.hasTrack -> "Nothing playing"
                                            nowPlaying.isPlaying -> "▶ ${nowPlaying.title}"
                                            else -> "❚❚ ${nowPlaying.title}"
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                colors = ChipDefaults.primaryChipColors(),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        item {
                            Chip(
                                onClick = onSyncHealth,
                                label = { Text("Sync health") },
                                secondaryLabel = {
                                    val last = health.lastSyncMillis?.let { DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(it)) }
                                    Text(
                                        buildString {
                                            append("${health.pending} waiting")
                                            if (last != null) append(" · synced $last")
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                colors = ChipDefaults.secondaryChipColors(),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        item {
                            Chip(
                                onClick = onPing,
                                label = { Text("Ping iPhone") },
                                colors = ChipDefaults.primaryChipColors(),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (state.bridgeAppReachable) {
                            item {
                                Chip(
                                    onClick = onTestNotification,
                                    label = { Text("Test notification") },
                                    colors = ChipDefaults.secondaryChipColors(),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                    else -> Unit
                }

                item {
                    val w = weather.weather
                    Chip(
                        onClick = onRefreshWeather,
                        label = { Text(w?.let { "${it.emoji} ${deg(it.temp)} ${it.label}" } ?: "Weather") },
                        secondaryLabel = {
                            Text(
                                when {
                                    weather.refreshing -> "Updating…"
                                    weather.problem != null -> weather.problem
                                    w != null -> listOfNotNull(w.place, "H ${deg(w.high)} L ${deg(w.low)}").joinToString(" · ")
                                    else -> "Tap to load"
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        colors = ChipDefaults.secondaryChipColors(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (calendar.receivedAtMillis != null) {
                    item {
                        val context = LocalContext.current
                        val nowSec = System.currentTimeMillis() / 1000
                        val upcoming = calendar.events.filter { it.endSec > nowSec }
                        val next = upcoming.firstOrNull { !it.allDay } ?: upcoming.firstOrNull()
                        Chip(
                            onClick = onOpenAgenda,
                            label = { Text("Calendar") },
                            secondaryLabel = {
                                Text(
                                    next?.let { "${it.timeLabel(context, nowSec)} ${it.title}" } ?: "Nothing coming up",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            colors = ChipDefaults.primaryChipColors(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                if (apps.isNotEmpty()) {
                    item {
                        Text(
                            "iPhone apps (tap to mute)",
                            style = MaterialTheme.typography.caption1,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                    items(apps, key = { it.id }) { app ->
                        ToggleChip(
                            checked = !app.muted,
                            onCheckedChange = { onToggleApp(app) },
                            label = { Text(app.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            toggleControl = {
                                Icon(
                                    imageVector = ToggleChipDefaults.switchIcon(checked = !app.muted),
                                    contentDescription = if (app.muted) "Muted" else "On",
                                )
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                if (state.iphoneAddress != null) {
                    item {
                        Chip(
                            onClick = onForget,
                            label = { Text("Forget iPhone") },
                            colors = ChipDefaults.secondaryChipColors(),
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        )
                    }
                }

                if (state.log.isNotEmpty()) {
                    item {
                        Text("Log", style = MaterialTheme.typography.caption1, modifier = Modifier.padding(top = 8.dp))
                    }
                    items(state.log.take(15)) { line ->
                        Text(line, style = MaterialTheme.typography.caption3, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}

private fun phaseColor(phase: Phase): Color = when (phase) {
    Phase.CONNECTED -> Color(0xFF7CE0A3)
    Phase.PAIRING -> Color(0xFF8AB4F8)
    Phase.BLUETOOTH_OFF, Phase.NEEDS_PERMISSION -> Color(0xFFF28B82)
    else -> Color(0xFFFDD663)
}
