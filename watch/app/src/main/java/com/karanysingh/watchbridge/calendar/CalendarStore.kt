package com.karanysingh.watchbridge.calendar

import android.content.ComponentName
import android.content.Context
import android.text.format.DateFormat
import android.util.Log
import androidx.wear.tiles.TileService
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Calendar
import java.util.Date

/**
 * The iPhone's next 24 hours of events (spec/BLE_SPEC.md "Calendar"). Pieces arrive as
 * Bluetooth notifications; a complete feed replaces the list and is saved, so the tile,
 * complication and agenda still work while the iPhone is away.
 */
class CalendarStore private constructor(private val context: Context) {

    data class Event(
        val startSec: Long,
        val endSec: Long,
        val allDay: Boolean,
        val color: Int,
        val title: String,
        val location: String,
    ) {
        fun isOngoing(nowSec: Long) = startSec <= nowSec && endSec > nowSec

        /** "10:30", "Tmrw 09:00", "Now" or "All day". */
        fun timeLabel(context: Context, nowSec: Long = System.currentTimeMillis() / 1000): String {
            if (allDay) return "All day"
            if (isOngoing(nowSec)) return "Now"
            val time = DateFormat.getTimeFormat(context).format(Date(startSec * 1000))
            return if (sameDay(startSec, nowSec)) time else "Tmrw $time"
        }

        /** "10:30 – 11:00" */
        fun rangeLabel(context: Context): String {
            if (allDay) return "All day"
            val f = DateFormat.getTimeFormat(context)
            return "${f.format(Date(startSec * 1000))} – ${f.format(Date(endSec * 1000))}"
        }
    }

    data class Feed(val events: List<Event> = emptyList(), val receivedAtMillis: Long? = null)

    private val file = File(context.filesDir, "calendar.json")
    private val _feed = MutableStateFlow(load())
    val feed: StateFlow<Feed> = _feed

    // Reassembly of the feed currently arriving.
    private var feedId = -1
    private var pieces: Array<ByteArray?> = emptyArray()

    /** Events not yet over, soonest first. */
    fun upcoming(nowSec: Long = System.currentTimeMillis() / 1000): List<Event> =
        _feed.value.events.filter { it.endSec > nowSec }

    /** The event to show in glanceable places: the next timed one (or one in progress), else an all-day one. */
    fun next(nowSec: Long = System.currentTimeMillis() / 1000): Event? {
        val events = upcoming(nowSec)
        return events.firstOrNull { !it.allDay } ?: events.firstOrNull()
    }

    /** One Calendar notification: u8 feedId, u8 index, u8 count, then part of the feed. Returns the event count when a feed completes. */
    @Synchronized
    fun onPiece(value: ByteArray): Int? {
        if (value.size < 3) return null
        val id = value[0].toInt() and 0xFF
        val index = value[1].toInt() and 0xFF
        val count = value[2].toInt() and 0xFF
        if (count == 0 || index >= count) return null
        if (id != feedId || pieces.size != count) {
            feedId = id
            pieces = arrayOfNulls(count)
        }
        pieces[index] = value.copyOfRange(3, value.size)
        if (pieces.any { it == null }) return null

        val bytes = pieces.fold(ByteArray(0)) { acc, piece -> acc + piece!! }
        pieces = emptyArray()
        feedId = -1
        val events = runCatching { parse(bytes) }
            .onFailure { Log.w("WatchBridge", "Bad calendar feed", it) }
            .getOrNull() ?: return null
        _feed.value = Feed(events, System.currentTimeMillis())
        save()
        refreshSurfaces(context)
        return events.size
    }

    private fun parse(bytes: ByteArray): List<Event> {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        require(buf.get().toInt() == 1) { "unknown calendar feed version" }
        buf.int // generatedAt
        val count = buf.get().toInt() and 0xFF
        fun u32() = buf.int.toLong() and 0xFFFF_FFFFL
        fun string(): String {
            val length = buf.get().toInt() and 0xFF
            val raw = ByteArray(length).also { buf.get(it) }
            return String(raw, Charsets.UTF_8)
        }
        return List(count) {
            val start = u32()
            val end = u32()
            val flags = buf.get().toInt()
            val r = buf.get().toInt() and 0xFF
            val g = buf.get().toInt() and 0xFF
            val b = buf.get().toInt() and 0xFF
            Event(start, end, flags and 1 != 0, (0xFF shl 24) or (r shl 16) or (g shl 8) or b, string(), string())
        }
    }

    private fun save() {
        val feed = _feed.value
        val json = JSONObject()
            .put("receivedAt", feed.receivedAtMillis ?: 0)
            .put("events", JSONArray(feed.events.map {
                JSONObject()
                    .put("start", it.startSec).put("end", it.endSec).put("allDay", it.allDay)
                    .put("color", it.color).put("title", it.title).put("location", it.location)
            }))
        runCatching { file.writeText(json.toString()) }
    }

    private fun load(): Feed = runCatching {
        val json = JSONObject(file.readText())
        val array = json.getJSONArray("events")
        Feed(
            List(array.length()) { i ->
                val e = array.getJSONObject(i)
                Event(
                    e.getLong("start"), e.getLong("end"), e.getBoolean("allDay"),
                    e.getInt("color"), e.getString("title"), e.getString("location"),
                )
            },
            json.getLong("receivedAt").takeIf { it > 0 },
        )
    }.getOrDefault(Feed())

    companion object {
        @Volatile private var instance: CalendarStore? = null

        fun get(context: Context): CalendarStore = instance ?: synchronized(this) {
            instance ?: CalendarStore(context.applicationContext).also { instance = it }
        }

        /** Ask Wear OS to redraw the calendar tile and complication. */
        fun refreshSurfaces(context: Context) {
            runCatching { TileService.getUpdater(context).requestUpdate(CalendarTileService::class.java) }
            runCatching {
                ComplicationDataSourceUpdateRequester
                    .create(context, ComponentName(context, NextEventComplicationService::class.java))
                    .requestUpdateAll()
            }
        }

        private fun sameDay(aSec: Long, bSec: Long): Boolean {
            val a = Calendar.getInstance().apply { timeInMillis = aSec * 1000 }
            val b = Calendar.getInstance().apply { timeInMillis = bSec * 1000 }
            return a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
        }
    }
}
