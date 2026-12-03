package com.karanysingh.watchbridge.health

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Health readings waiting to reach the iPhone. Rows are deleted only after the iPhone
 * confirms Apple Health saved them (spec/BLE_SPEC.md "Health upload").
 */
class HealthStore private constructor(context: Context) :
    SQLiteOpenHelper(context, "health.db", null, 1) {

    enum class Type(val code: Int, val label: String) {
        HEART_RATE(1, "heart rate"),
        STEPS(2, "steps"),
        ACTIVE_ENERGY(3, "calories"),
        DISTANCE(4, "distance"),
        FLOORS(5, "floors"),
    }

    data class Sample(val id: Long, val type: Type, val startSec: Long, val durationSec: Int, val value: Float)

    data class Stats(val pending: Int = 0, val uploaded: Int = 0, val lastSyncMillis: Long? = null)

    private val _stats = MutableStateFlow(Stats())
    val stats: StateFlow<Stats> = _stats

    /** Set by BridgeService so new readings trigger an upload when the iPhone is connected. */
    @Volatile var onNewData: (() -> Unit)? = null

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE samples (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                type INTEGER NOT NULL,
                start_sec INTEGER NOT NULL,
                duration_sec INTEGER NOT NULL,
                value REAL NOT NULL,
                UNIQUE(type, start_sec) ON CONFLICT REPLACE
            )
            """.trimIndent(),
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    @Synchronized
    fun add(samples: List<Sample>) {
        if (samples.isEmpty()) return
        writableDatabase.run {
            beginTransaction()
            try {
                samples.forEach { s ->
                    insert(
                        "samples", null,
                        ContentValues().apply {
                            put("type", s.type.code)
                            put("start_sec", s.startSec)
                            put("duration_sec", s.durationSec)
                            put("value", s.value)
                        },
                    )
                }
                setTransactionSuccessful()
            } finally {
                endTransaction()
            }
        }
        refreshStats()
        onNewData?.invoke()
    }

    @Synchronized
    fun oldest(limit: Int): List<Sample> =
        readableDatabase.rawQuery(
            "SELECT id, type, start_sec, duration_sec, value FROM samples ORDER BY id LIMIT ?",
            arrayOf(limit.toString()),
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val type = Type.entries.firstOrNull { it.code == c.getInt(1) } ?: continue
                    add(Sample(c.getLong(0), type, c.getLong(2), c.getInt(3), c.getFloat(4)))
                }
            }
        }

    /** The iPhone saved everything up to [id]. */
    @Synchronized
    fun confirmUpTo(id: Long): Int {
        val deleted = writableDatabase.delete("samples", "id <= ?", arrayOf(id.toString()))
        _stats.value = _stats.value.copy(uploaded = _stats.value.uploaded + deleted, lastSyncMillis = System.currentTimeMillis())
        refreshStats()
        return deleted
    }

    @Synchronized
    fun refreshStats() {
        val pending = readableDatabase.rawQuery("SELECT COUNT(*) FROM samples", null).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }
        _stats.value = _stats.value.copy(pending = pending)
    }

    companion object {
        @Volatile private var instance: HealthStore? = null

        fun get(context: Context): HealthStore = instance ?: synchronized(this) {
            instance ?: HealthStore(context.applicationContext).also {
                instance = it
                it.refreshStats()
            }
        }
    }
}
