package com.karanysingh.watchbridge.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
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
import com.karanysingh.watchbridge.calendar.CalendarStore
import java.text.DateFormat
import java.util.Date

@Composable
fun AgendaScreen(feed: CalendarStore.Feed, onRefresh: () -> Unit) {
    val context = LocalContext.current
    val now = System.currentTimeMillis() / 1000
    val events = feed.events.filter { it.endSec > now }
    MaterialTheme {
        Scaffold(timeText = { TimeText() }) {
            ScalingLazyColumn(state = rememberScalingLazyListState(), modifier = Modifier.fillMaxWidth()) {
                item { Text("Next 24 hours", style = MaterialTheme.typography.title3, textAlign = TextAlign.Center) }
                if (events.isEmpty()) {
                    item {
                        Text(
                            if (feed.receivedAtMillis == null) "No calendar from the iPhone yet" else "Nothing coming up",
                            style = MaterialTheme.typography.body2,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                items(events) { event ->
                    Card(onClick = {}, modifier = Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(8.dp).background(Color(event.color), CircleShape))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                if (event.isOngoing(now)) "Now · ${event.rangeLabel(context)}" else event.rangeLabel(context),
                                style = MaterialTheme.typography.caption2,
                            )
                        }
                        Text(
                            event.title.ifBlank { "(No title)" },
                            style = MaterialTheme.typography.button,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (event.location.isNotBlank()) {
                            Text(event.location, style = MaterialTheme.typography.caption3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                item {
                    Chip(
                        onClick = onRefresh,
                        label = { Text("Refresh") },
                        secondaryLabel = feed.receivedAtMillis?.let { at ->
                            { Text("Updated ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(at))}") }
                        },
                        colors = ChipDefaults.secondaryChipColors(),
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                }
            }
        }
    }
}
