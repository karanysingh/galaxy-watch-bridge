package com.karanysingh.watchbridge.ui

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Card
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import com.karanysingh.watchbridge.meds.MedsStore
import com.karanysingh.watchbridge.meds.MedsStore.Status
import java.util.Date

/** Today's medications and doses from Apple Health. Logging a dose happens on the iPhone. */
@Composable
fun MedsScreen(feed: MedsStore.Feed, onRefresh: () -> Unit) {
    val context = LocalContext.current
    val timeFormat = DateFormat.getTimeFormat(context)
    MaterialTheme {
        Scaffold(timeText = { TimeText() }) {
            ScalingLazyColumn(state = rememberScalingLazyListState(), modifier = Modifier.fillMaxWidth()) {
                item { Text("Medications", style = MaterialTheme.typography.title3) }
                when {
                    feed.receivedAtMillis == null -> item { Note("Open Watch Bridge on the iPhone to load your medications.") }
                    feed.noAccess -> item { Note("On the iPhone: Watch Bridge → Settings → Medications → Allow.") }
                    feed.meds.isEmpty() -> item { Note("No medications shared. Add them in the Health app, then choose them in Watch Bridge on the iPhone.") }
                    else -> {
                        if (!feed.isToday) item { Note("Showing an earlier day. Connect to the iPhone to update.") }
                        items(feed.meds) { med ->
                            Card(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) {
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(med.name, style = MaterialTheme.typography.title3, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    val kind = listOfNotNull(
                                        med.form.takeIf { it.isNotBlank() && it != "unknown" },
                                        if (med.hasSchedule) null else "as needed",
                                    ).joinToString(" · ")
                                    if (kind.isNotEmpty()) {
                                        Text(kind, style = MaterialTheme.typography.caption2, color = MaterialTheme.colors.onSurfaceVariant)
                                    }
                                    if (med.doses.isEmpty() || !feed.isToday) {
                                        Text("Nothing logged today", style = MaterialTheme.typography.caption2)
                                    } else {
                                        med.doses.forEach { dose ->
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text(timeFormat.format(Date(dose.timeSec * 1000)), style = MaterialTheme.typography.body2)
                                                Text(
                                                    dose.status.label,
                                                    style = MaterialTheme.typography.body2,
                                                    color = statusColor(dose.status),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                item {
                    Chip(
                        onClick = onRefresh,
                        label = { Text("Refresh") },
                        colors = ChipDefaults.secondaryChipColors(),
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                }
                item {
                    Text(
                        "Log doses in the Health app on the iPhone.",
                        style = MaterialTheme.typography.caption3,
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colors.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.body2, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 8.dp))
}

private fun statusColor(status: Status) = when (status) {
    Status.TAKEN -> Color(0xFF7CE0A3)
    Status.SKIPPED -> Color(0xFFBDC1C6)
    Status.DUE, Status.SNOOZED -> Color(0xFFFDD663)
    else -> Color(0xFFF28B82)
}
