package com.karanysingh.watchbridge.weather

import android.text.format.DateFormat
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
import com.karanysingh.watchbridge.AppSettings
import java.util.Date

/** Tile: current weather and the next few hours. Tap to refresh. */
class WeatherTileService : TileService() {

    companion object {
        private const val RESOURCES = "1"
        private const val REFRESH_ID = "refresh"
        private const val STALE_MS = 90 * 60 * 1000L
        private const val WHITE = 0xFFFFFFFF.toInt()
        private const val GREY = 0xFFB0B0B0.toInt()
        private const val ACCENT = 0xFFFDD663.toInt()
    }

    override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> {
        val state = WeatherStore.get(this).state.value
        if (!AppSettings.get(this).current.weather) {
            val off = TileBuilders.Tile.Builder()
                .setResourcesVersion(RESOURCES)
                .setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(layout(null, "Weather is off. Turn it on in Watch Bridge settings.", refreshing = false, tappable = false)))
                .build()
            return Futures.immediateFuture(off)
        }
        val weather = state.weather
        val tapped = requestParams.currentState.lastClickableId == REFRESH_ID
        val stale = weather == null || System.currentTimeMillis() - weather.fetchedAtMillis > STALE_MS
        if (tapped || stale) WeatherWorker.refreshNow(this)

        val tile = TileBuilders.Tile.Builder()
            .setResourcesVersion(RESOURCES)
            .setFreshnessIntervalMillis(60 * 60 * 1000L)
            .setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(layout(weather, state.problem, refreshing = tapped || state.refreshing)))
            .build()
        return Futures.immediateFuture(tile)
    }

    override fun onTileResourcesRequest(requestParams: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> =
        Futures.immediateFuture(ResourceBuilders.Resources.Builder().setVersion(RESOURCES).build())

    private fun layout(weather: Weather?, problem: String?, refreshing: Boolean, tappable: Boolean = true): LayoutElement {
        val column = LayoutElementBuilders.Column.Builder()
            .setWidth(expand())
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)

        if (weather == null) {
            column.addContent(text("Weather", 14f, ACCENT, bold = true))
                .addContent(spacer(8f))
                .addContent(text(if (refreshing) "Loading…" else problem ?: "Tap to load", 14f, WHITE, lines = 3))
        } else {
            val now = System.currentTimeMillis() / 1000
            column.addContent(text(weather.place ?: "Weather", 13f, ACCENT, bold = true))
                .addContent(text("${weather.emoji} ${deg(weather.temp)}", 32f, WHITE, bold = true))
                .addContent(text(weather.label, 13f, WHITE))
                .addContent(
                    text(
                        buildString {
                            append("H ${deg(weather.high)} · L ${deg(weather.low)}")
                            weather.rainChance?.takeIf { it > 0 }?.let { append(" · 💧$it%") }
                        },
                        12f, GREY,
                    ),
                )
            val hours = weather.upcomingHours(now)
            if (hours.isNotEmpty()) {
                val row = LayoutElementBuilders.Row.Builder()
                    .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
                hours.forEachIndexed { i, hour ->
                    if (i > 0) row.addContent(LayoutElementBuilders.Spacer.Builder().setWidth(dp(14f)).build())
                    row.addContent(
                        LayoutElementBuilders.Column.Builder()
                            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
                            .addContent(text(hourLabel(hour.timeSec), 10f, GREY))
                            .addContent(text(WeatherCodes.emoji(hour.code, hour.isDay), 14f, WHITE))
                            .addContent(text(deg(hour.temp), 12f, WHITE))
                            .build(),
                    )
                }
                column.addContent(spacer(6f)).addContent(row.build())
            }
            val footer = when {
                refreshing -> "Updating…"
                problem != null && System.currentTimeMillis() - weather.fetchedAtMillis > STALE_MS -> problem
                else -> "Updated ${DateFormat.getTimeFormat(this).format(Date(weather.fetchedAtMillis))}"
            }
            column.addContent(spacer(4f)).addContent(text(footer, 10f, GREY))
        }

        val refresh = ModifiersBuilders.Clickable.Builder()
            .setId(REFRESH_ID)
            .setOnClick(ActionBuilders.LoadAction.Builder().build())
            .build()
        return LayoutElementBuilders.Box.Builder()
            .setWidth(expand())
            .setHeight(expand())
            .setModifiers(
                ModifiersBuilders.Modifiers.Builder()
                    .apply { if (tappable) setClickable(refresh) }
                    .setPadding(ModifiersBuilders.Padding.Builder().setStart(dp(20f)).setEnd(dp(20f)).build())
                    .build(),
            )
            .addContent(column.build())
            .build()
    }

    /** "3 PM" / "15:00" following the watch's 12/24-hour setting. */
    private fun hourLabel(timeSec: Long): String {
        val pattern = if (DateFormat.is24HourFormat(this)) "HH:mm" else "h a"
        return DateFormat.format(pattern, Date(timeSec * 1000)).toString()
    }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false, lines: Int = 1): LayoutElement =
        LayoutElementBuilders.Text.Builder()
            .setText(value)
            .setMaxLines(lines)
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
