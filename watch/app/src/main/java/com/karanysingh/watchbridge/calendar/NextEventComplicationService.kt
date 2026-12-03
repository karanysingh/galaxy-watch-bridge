package com.karanysingh.watchbridge.calendar

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService
import com.karanysingh.watchbridge.MainActivity

/** Watch-face complication: the next event from the iPhone's calendar ("10:30 Standup"). */
class NextEventComplicationService : SuspendingComplicationDataSourceService() {

    override fun getPreviewData(type: ComplicationType): ComplicationData? =
        build(type, "10:30", "Standup")

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        val next = CalendarStore.get(this).next()
        return if (next == null) {
            build(request.complicationType, "Free", "No events")
        } else {
            build(request.complicationType, next.timeLabel(this), next.title.ifBlank { "(No title)" })
        }
    }

    private fun build(type: ComplicationType, time: String, title: String): ComplicationData? {
        val icon = MonochromaticImage.Builder(Icon.createWithResource(this, android.R.drawable.ic_menu_my_calendar)).build()
        val description = PlainComplicationText.Builder("$time $title").build()
        val tap = PendingIntent.getActivity(
            this, 10,
            Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_SCREEN, "agenda"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return when (type) {
            ComplicationType.SHORT_TEXT ->
                ShortTextComplicationData.Builder(PlainComplicationText.Builder(time).build(), description)
                    .setTitle(PlainComplicationText.Builder(title).build())
                    .setMonochromaticImage(icon)
                    .setTapAction(tap)
                    .build()
            ComplicationType.LONG_TEXT ->
                LongTextComplicationData.Builder(PlainComplicationText.Builder(title).build(), description)
                    .setTitle(PlainComplicationText.Builder(time).build())
                    .setMonochromaticImage(icon)
                    .setTapAction(tap)
                    .build()
            else -> null
        }
    }
}
