package com.karanysingh.watchbridge.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import com.karanysingh.watchbridge.AppSettings
import com.karanysingh.watchbridge.ams.AmsClient
import com.karanysingh.watchbridge.ble.BridgeState
import com.karanysingh.watchbridge.ble.BridgeState.Phase
import com.karanysingh.watchbridge.calendar.CalendarStore
import com.karanysingh.watchbridge.meds.MedsStore
import com.karanysingh.watchbridge.weather.WeatherStore
import com.karanysingh.watchbridge.weather.deg

/** Everyday controls. Per-app mutes, re-pairing and debug tools live in Settings. */
@Composable
fun HomeScreen(
    state: BridgeState.Snapshot,
    settings: AppSettings.Values,
    nowPlaying: AmsClient.NowPlaying,
    calendar: CalendarStore.Feed,
    weather: WeatherStore.State,
    onConnect: () -> Unit,
    onFindPhone: () -> Unit,
    onFoundWatch: () -> Unit,
    onOpenMedia: () -> Unit,
    onOpenAgenda: () -> Unit,
    meds: MedsStore.Feed,
    onOpenMeds: () -> Unit,
    onRefreshWeather: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    MaterialTheme {
        Scaffold(timeText = { TimeText() }) {
            ScalingLazyColumn(state = rememberScalingLazyListState(), modifier = Modifier.fillMaxWidth()) {
                item {
                    Text(state.iphoneName ?: "Watch Bridge", style = MaterialTheme.typography.title3, textAlign = TextAlign.Center)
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
                            if (!settings.notifications) add("Notifications off")
                            else if (!state.ancsAvailable) add("Notifications ✗")
                            if (!state.bridgeAppReachable) add("iPhone app closed")
                            state.phoneBatteryPercent?.let { add("🔋 $it%${if (state.phoneCharging) "⚡" else ""}") }
                            state.clockOffsetSec?.let { if (kotlin.math.abs(it) > 2) add("Clock ${it}s off") }
                        }.joinToString(" · ")
                        if (details.isNotEmpty()) {
                            Text(
                                details,
                                style = MaterialTheme.typography.caption3,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 8.dp),
                            )
                        }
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
                    }
                    else -> Unit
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
                            colors = ChipDefaults.secondaryChipColors(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                if (meds.meds.isNotEmpty() && !meds.noAccess) {
                    item {
                        val context = LocalContext.current
                        val next = meds.meds
                            .mapNotNull { med -> med.nextDue()?.let { med to it } }
                            .minByOrNull { it.second.timeSec }
                        Chip(
                            onClick = onOpenMeds,
                            label = { Text("Medications") },
                            secondaryLabel = {
                                Text(
                                    when {
                                        !meds.isToday -> "Tap to see"
                                        next != null -> "${android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(next.second.timeSec * 1000))} ${next.first.name}"
                                        else -> "Nothing due today"
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            colors = ChipDefaults.secondaryChipColors(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                if (settings.weather) {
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
                }

                item {
                    Chip(
                        onClick = onOpenSettings,
                        label = { Text("Settings") },
                        colors = ChipDefaults.secondaryChipColors(),
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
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
