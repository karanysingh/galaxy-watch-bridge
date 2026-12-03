package com.karanysingh.watchbridge.health

import android.os.Handler
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Uploads queued health readings to the iPhone (spec/BLE_SPEC.md "Health upload").
 * One batch is in flight at a time; rows are deleted only when the iPhone acks that
 * Apple Health saved them, so a dropped link just means the batch is sent again.
 * Runs on the main thread.
 */
class HealthSync(
    private val main: Handler,
    private val store: HealthStore,
    /** Queues a write to HealthUpload; false if the iPhone app's service isn't there. */
    private val send: (bytes: ByteArray, onFailed: (Int) -> Unit) -> Boolean,
    private val log: (String) -> Unit,
) {
    companion object {
        const val BATCH = 15
        const val RECORD_BYTES = 16
        private const val ACK_TIMEOUT_MS = 20_000L
        private const val NEW_DATA_DELAY_MS = 30_000L
    }

    private var ready = false
    private var inFlightLastId: Long? = null
    private var sentThisRound = 0

    private val ackTimeout = Runnable {
        log("Health: no reply from iPhone, will retry")
        inFlightLastId = null
    }
    private val deferredSync = Runnable { sync() }

    /** The iPhone app is reachable and HealthAck is subscribed. */
    fun onReady() {
        ready = true
        inFlightLastId = null
        sync()
    }

    fun onLinkDown() {
        ready = false
        inFlightLastId = null
        main.removeCallbacks(ackTimeout)
        main.removeCallbacks(deferredSync)
    }

    /** New readings were stored; upload them soon (batched, so a stream of readings isn't sent one by one). */
    fun onNewData() {
        if (!ready) return
        main.removeCallbacks(deferredSync)
        main.postDelayed(deferredSync, NEW_DATA_DELAY_MS)
    }

    fun sync() {
        if (!ready || inFlightLastId != null) return
        val batch = store.oldest(BATCH)
        if (batch.isEmpty()) {
            if (sentThisRound > 0) log("Health: synced $sentThisRound readings")
            sentThisRound = 0
            return
        }
        val bytes = encode(batch)
        val lastId = batch.last().id
        val queued = send(bytes) { status ->
            log("Health upload failed ($status)")
            if (inFlightLastId == lastId) {
                main.removeCallbacks(ackTimeout)
                inFlightLastId = null
            }
        }
        if (!queued) {
            ready = false
            return
        }
        inFlightLastId = lastId
        sentThisRound += batch.size
        main.removeCallbacks(ackTimeout)
        main.postDelayed(ackTimeout, ACK_TIMEOUT_MS)
    }

    /** HealthAck notification: u32 LE id of the last reading Apple Health saved. */
    fun onAck(value: ByteArray) {
        if (value.size < 4) return
        val id = ByteBuffer.wrap(value, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFF_FFFFL
        main.removeCallbacks(ackTimeout)
        store.confirmUpTo(id)
        inFlightLastId = null
        sync()
    }

    private fun encode(batch: List<HealthStore.Sample>): ByteArray {
        val buf = ByteBuffer.allocate(1 + batch.size * RECORD_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(batch.size.toByte())
        batch.forEach { s ->
            buf.putInt(s.id.toInt())
            buf.put(s.type.code.toByte())
            buf.putInt(s.startSec.toInt())
            buf.putShort(s.durationSec.coerceIn(0, 65_535).toShort())
            buf.putFloat(s.value)
            buf.put(0)
        }
        return buf.array()
    }
}
