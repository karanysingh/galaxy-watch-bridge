package com.karanysingh.watchbridge.calendar

import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.DimensionBuilders.sp
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.LayoutElementBuilders.LayoutElement
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.karanysingh.watchbridge.MainActivity

/** Tile: the next few events from the iPhone's calendar. Tapping opens the agenda. */
class CalendarTileService : TileService() {

    companion object {
        private const val RESOURCES = "1"
        private const val SHOWN = 3
        private const val WHITE = 0xFFFFFFFF.toInt()
        private const val GREY = 0xFFB0B0B0.toInt()
        private const val ACCENT = 0xFF8AB4F8.toInt()
    }

    override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> {
        val store = CalendarStore.get(this)
        val nowSec = System.currentTimeMillis() / 1000
        val events = store.upcoming(nowSec).take(SHOWN)

        // Redraw when the first shown event starts or ends (so "Now" and the list stay right), at most every 15 min.
        val nextChangeSec = events.flatMap { listOf(it.startSec, it.endSec) }.filter { it > nowSec }.minOrNull()
        val freshness = ((nextChangeSec?.minus(nowSec) ?: 900L).coerceIn(60L, 900L)) * 1000

        val tile = TileBuilders.Tile.Builder()
            .setResourcesVersion(RESOURCES)
            .setFreshnessIntervalMillis(freshness)
            .setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(layout(events, nowSec)))
            .build()
        return Futures.immediateFuture(tile)
    }

    override fun onTileResourcesRequest(requestParams: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> =
        Futures.immediateFuture(ResourceBuilders.Resources.Builder().setVersion(RESOURCES).build())

    private fun layout(events: List<CalendarStore.Event>, nowSec: Long): LayoutElement {
        val column = LayoutElementBuilders.Column.Builder()
            .setWidth(expand())
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .addContent(text("iPhone calendar", 12f, ACCENT, bold = true))
            .addContent(spacer(6f))
        if (events.isEmpty()) {
            column.addContent(text("Nothing in the next 24 h", 14f, WHITE))
        } else {
            events.forEachIndexed { i, e ->
                if (i > 0) column.addContent(spacer(6f))
                column.addContent(text(e.timeLabel(this, nowSec), 12f, e.color or (0xFF shl 24), bold = true))
                column.addContent(text(e.title.ifBlank { "(No title)" }, if (i == 0) 16f else 14f, WHITE, bold = i == 0))
                if (i == 0 && e.location.isNotBlank()) column.addContent(text(e.location, 12f, GREY))
            }
        }

        val open = ModifiersBuilders.Clickable.Builder()
            .setId("open_agenda")
            .setOnClick(
                ActionBuilders.LaunchAction.Builder()
                    .setAndroidActivity(
                        ActionBuilders.AndroidActivity.Builder()
                            .setPackageName(packageName)
                            .setClassName(MainActivity::class.java.name)
                            .addKeyToExtraMapping(MainActivity.EXTRA_SCREEN, ActionBuilders.stringExtra("agenda"))
                            .build(),
                    )
                    .build(),
            )
            .build()

        return LayoutElementBuilders.Box.Builder()
            .setWidth(expand())
            .setHeight(expand())
            .setModifiers(
                ModifiersBuilders.Modifiers.Builder()
                    .setClickable(open)
                    .setPadding(ModifiersBuilders.Padding.Builder().setStart(dp(24f)).setEnd(dp(24f)).build())
                    .build(),
            )
            .addContent(column.build())
            .build()
    }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false): LayoutElement =
        LayoutElementBuilders.Text.Builder()
            .setText(value)
            .setMaxLines(1)
            .setOverflow(LayoutElementBuilders.TEXT_OVERFLOW_ELLIPSIZE_END)
            .setFontStyle(
                LayoutElementBuilders.FontStyle.Builder()
                    .setSize(sp(size))
                    .setColor(argb(color))
                    .setWeight(if (bold) LayoutElementBuilders.FONT_WEIGHT_BOLD else LayoutElementBuilders.FONT_WEIGHT_NORMAL)
                    .build(),
            )
            .build()

    private fun spacer(height: Float): LayoutElement =
        LayoutElementBuilders.Spacer.Builder().setHeight(dp(height)).build()
}
