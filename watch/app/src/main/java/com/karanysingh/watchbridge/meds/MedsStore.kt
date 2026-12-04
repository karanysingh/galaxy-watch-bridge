package com.karanysingh.watchbridge.meds

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Today's medications from Apple Health, sent by the iPhone (spec/BLE_SPEC.md "Medications").
 * Saved, so the list still shows while the iPhone is away.
 */
class MedsStore private constructor(context: Context) {

    enum class Status(val code: Int, val label: String) {
        DUE(0, "Due"), NOT_LOGGED(1, "Not logged"), NOT_SENT(2, "Not logged"), SNOOZED(3, "Snoozed"),
        TAKEN(4, "Taken"), SKIPPED(5, "Skipped"), UNDONE(6, "Not logged");

        companion object {
            fun from(code: Int) = entries.firstOrNull { it.code == code } ?: NOT_LOGGED
        }
    }

    data class Dose(val timeSec: Long, val status: Status, val asNeeded: Boolean)

    data class Med(val name: String, val form: String, val hasSchedule: Boolean, val doses: List<Dose>) {
        /** The next dose still to take today, if any. */
        fun nextDue(nowSec: Long = System.currentTimeMillis() / 1000) =
            doses.firstOrNull { it.status == Status.DUE || it.status == Status.SNOOZED || (it.status == Status.NOT_LOGGED && it.timeSec > nowSec - 3600) }
    }

    data class Feed(
        val meds: List<Med> = emptyList(),
        /** The iPhone app has no Medications access yet. */
        val noAccess: Boolean = false,
        val receivedAtMillis: Long? = null,
        /** Day the feed was made (days since epoch, local), so yesterday's doses aren't shown as today's. */
        val generatedDay: Long = 0,
    ) {
        val isToday get() = generatedDay == today()
    }

    private val file = File(context.filesDir, "medications.json")
    private val _feed = MutableStateFlow(load())
    val feed: StateFlow<Feed> = _feed

    private var feedId = -1
    private var pieces: Array<ByteArray?> = emptyArray()

    /** One Medications notification: u8 feedId, u8 index, u8 count, then part of the feed. Returns the medication count when a feed completes. */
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
        val feed = runCatching { parse(bytes) }
            .onFailure { Log.w("WatchBridge", "Bad medications feed", it) }
            .getOrNull() ?: return null
        _feed.value = feed
        save()
        return feed.meds.size
    }

    private fun parse(bytes: ByteArray): Feed {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        require(buf.get().toInt() == 1) { "unknown medications feed version" }
        fun u32() = buf.int.toLong() and 0xFFFF_FFFFL
        fun u8() = buf.get().toInt() and 0xFF
        fun string(): String = String(ByteArray(u8()).also { buf.get(it) }, Charsets.UTF_8)
        val generatedAt = u32()
        val flags = u8()
        val meds = List(u8()) {
            val medFlags = u8()
            val name = string()
            val form = string()
            val doses = List(u8()) {
                val time = u32()
                val status = u8()
                Dose(time, Status.from(status), u8() and 1 != 0)
            }
            Med(name, form, medFlags and 1 != 0, doses)
        }
        return Feed(meds, flags and 1 != 0, System.currentTimeMillis(), dayOf(generatedAt * 1000))
    }

    private fun save() {
        val feed = _feed.value
        val json = JSONObject()
            .put("receivedAt", feed.receivedAtMillis ?: 0)
            .put("noAccess", feed.noAccess)
            .put("day", feed.generatedDay)
            .put("meds", JSONArray(feed.meds.map { med ->
                JSONObject()
                    .put("name", med.name).put("form", med.form).put("scheduled", med.hasSchedule)
                    .put("doses", JSONArray(med.doses.map {
                        JSONObject().put("time", it.timeSec).put("status", it.status.code).put("asNeeded", it.asNeeded)
                    }))
            }))
        runCatching { file.writeText(json.toString()) }
    }

    private fun load(): Feed = runCatching {
        val json = JSONObject(file.readText())
        val meds = json.getJSONArray("meds")
        Feed(
            List(meds.length()) { i ->
                val m = meds.getJSONObject(i)
                val doses = m.getJSONArray("doses")
                Med(
                    m.getString("name"), m.getString("form"), m.getBoolean("scheduled"),
                    List(doses.length()) { j ->
                        val d = doses.getJSONObject(j)
                        Dose(d.getLong("time"), Status.from(d.getInt("status")), d.getBoolean("asNeeded"))
                    },
                )
            },
            json.getBoolean("noAccess"),
            json.getLong("receivedAt").takeIf { it > 0 },
            json.getLong("day"),
        )
    }.getOrDefault(Feed())

    companion object {
        @Volatile private var instance: MedsStore? = null

        fun get(context: Context): MedsStore = instance ?: synchronized(this) {
            instance ?: MedsStore(context.applicationContext).also { instance = it }
        }

        private fun dayOf(millis: Long): Long {
            val offset = java.util.TimeZone.getDefault().getOffset(millis)
            return Math.floorDiv(millis + offset, 86_400_000L)
        }

        fun today() = dayOf(System.currentTimeMillis())
    }
}
