package com.karanysingh.watchbridge.ui

import android.os.Build
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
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
import com.karanysingh.watchbridge.AppSettings
import com.karanysingh.watchbridge.ancs.AppRegistry
import com.karanysingh.watchbridge.ble.BridgeState
import com.karanysingh.watchbridge.health.HealthStore
import java.text.DateFormat
import java.util.Date

@Composable
fun SettingsScreen(
    settings: AppSettings.Values,
    apps: List<AppRegistry.App>,
    health: HealthStore.Stats,
    state: BridgeState.Snapshot,
    appVersion: String,
    onChange: ((AppSettings.Values) -> AppSettings.Values) -> Unit,
    onOpenApps: () -> Unit,
    onSyncHealth: () -> Unit,
    onRepair: () -> Unit,
    onForget: () -> Unit,
    onOpenDebug: () -> Unit,
) {
    var confirmForget by remember { mutableStateOf(false) }
    MaterialTheme {
        Scaffold(timeText = { TimeText() }) {
            ScalingLazyColumn(state = rememberScalingLazyListState(), modifier = Modifier.fillMaxWidth()) {
                item { Text("Settings", style = MaterialTheme.typography.title3, textAlign = TextAlign.Center) }

                section("iPhone")
                item {
                    Toggle("Notifications", "Show iPhone notifications", settings.notifications) {
                        onChange { s -> s.copy(notifications = it) }
                    }
                }
                item {
                    Chip(
                        onClick = onOpenApps,
                        label = { Text("iPhone apps") },
                        secondaryLabel = {
                            val muted = apps.count { it.muted }
                            Text(if (apps.isEmpty()) "None yet" else "${apps.size} apps · $muted muted")
                        },
                        colors = ChipDefaults.secondaryChipColors(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                section("Health")
                item {
                    val last = health.lastSyncMillis?.let { DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(it)) }
                    Toggle(
                        "Sync to Apple Health",
                        if (settings.health) "${health.pending} waiting" + (last?.let { " · synced $it" } ?: "") else "Off",
                        settings.health,
                    ) { onChange { s -> s.copy(health = it) } }
                }
                if (settings.health) {
                    item {
                        Chip(
                            onClick = onSyncHealth,
                            label = { Text("Sync now") },
                            colors = ChipDefaults.secondaryChipColors(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                section("Media")
                item {
                    Toggle("Album art", "Looked up online by song", settings.albumArt) {
                        onChange { s -> s.copy(albumArt = it) }
                    }
                }

                section("Weather")
                item {
                    Toggle("Weather", "Tile, from the watch's Wi-Fi", settings.weather) {
                        onChange { s -> s.copy(weather = it) }
                    }
                }
                if (settings.weather) {
                    item {
                        Chip(
                            onClick = {
                                val units = AppSettings.TempUnit.entries
                                onChange { s -> s.copy(unit = units[(units.indexOf(s.unit) + 1) % units.size]) }
                            },
                            label = { Text("Units") },
                            secondaryLabel = { Text(settings.unit.label) },
                            colors = ChipDefaults.secondaryChipColors(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                section("Battery")
                item {
                    Toggle("Power-saving link", "Slower Bluetooth when idle", settings.lowPowerLink) {
                        onChange { s -> s.copy(lowPowerLink = it) }
                    }
                }

                section("Connection")
                item {
                    Chip(
                        onClick = onRepair,
                        label = { Text("Re-pair iPhone") },
                        secondaryLabel = {
                            Text("Forget this watch on the iPhone first", maxLines = 2, overflow = TextOverflow.Ellipsis)
                        },
                        colors = ChipDefaults.secondaryChipColors(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (state.iphoneAddress != null) {
                    item {
                        Chip(
                            onClick = {
                                if (confirmForget) {
                                    confirmForget = false
                                    onForget()
                                } else {
                                    confirmForget = true
                                }
                            },
                            label = { Text(if (confirmForget) "Tap again to forget" else "Forget iPhone") },
                            colors = if (confirmForget) {
                                ChipDefaults.primaryChipColors(backgroundColor = Color(0xFFF28B82))
                            } else {
                                ChipDefaults.secondaryChipColors()
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                section("About")
                item {
                    Chip(
                        onClick = onOpenDebug,
                        label = { Text("Debug") },
                        secondaryLabel = { Text("Ping, test notification, log") },
                        colors = ChipDefaults.secondaryChipColors(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                item {
                    Text(
                        "Watch Bridge $appVersion · ${Build.MODEL}" +
                            (state.protocolVersion?.let { " · iPhone protocol v$it" } ?: ""),
                        style = MaterialTheme.typography.caption3,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun AppsScreen(apps: List<AppRegistry.App>, onToggleApp: (AppRegistry.App) -> Unit) {
    MaterialTheme {
        Scaffold(timeText = { TimeText() }) {
            ScalingLazyColumn(state = rememberScalingLazyListState(), modifier = Modifier.fillMaxWidth()) {
                item { Text("iPhone apps", style = MaterialTheme.typography.title3) }
                item {
                    Text(
                        if (apps.isEmpty()) "Apps appear here after they send a notification" else "Turn off to mute on the watch",
                        style = MaterialTheme.typography.caption3,
                        textAlign = TextAlign.Center,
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
        }
    }
}

@Composable
fun DebugScreen(state: BridgeState.Snapshot, onPing: () -> Unit, onTestNotification: () -> Unit) {
    MaterialTheme {
        Scaffold(timeText = { TimeText() }) {
            ScalingLazyColumn(state = rememberScalingLazyListState(), modifier = Modifier.fillMaxWidth()) {
                item { Text("Debug", style = MaterialTheme.typography.title3) }
                item {
                    Chip(
                        onClick = onPing,
                        label = { Text("Ping iPhone") },
                        secondaryLabel = state.lastPingMs?.let { { Text("Last: $it ms") } },
                        colors = ChipDefaults.secondaryChipColors(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                item {
                    Chip(
                        onClick = onTestNotification,
                        label = { Text("Test notification") },
                        colors = ChipDefaults.secondaryChipColors(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                item { Text("Log", style = MaterialTheme.typography.caption1, modifier = Modifier.padding(top = 8.dp)) }
                items(state.log.take(30)) { line ->
                    Text(line, style = MaterialTheme.typography.caption3, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}

private fun ScalingLazyListScope.section(title: String) {
    item {
        Text(
            title,
            style = MaterialTheme.typography.caption1,
            color = Color(0xFF8AB4F8),
            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, top = 8.dp),
        )
    }
}

@Composable
private fun Toggle(label: String, secondary: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    ToggleChip(
        checked = checked,
        onCheckedChange = onChange,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        secondaryLabel = { Text(secondary, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        toggleControl = {
            Icon(
                imageVector = ToggleChipDefaults.switchIcon(checked = checked),
                contentDescription = if (checked) "On" else "Off",
            )
        },
        modifier = Modifier.fillMaxWidth(),
    )
}
