package com.karanysingh.watchbridge.ble

import android.os.Handler

/**
 * Android allows one GATT read/write at a time; a second one issued before the first
 * completes is silently dropped. Every read, write and subscribe goes through here.
 *
 * Main-thread only. Call [done] from the matching GATT callback.
 */
class GattQueue(
    private val handler: Handler,
    private val onTimeout: (String) -> Unit,
) {
    private class Op(val name: String, val onFailed: ((Int) -> Unit)?, val run: () -> Boolean)

    private val ops = ArrayDeque<Op>()
    private var busy: Op? = null

    private val timeout = Runnable {
        val op = busy
        busy = null
        if (op != null) onTimeout(op.name)
        drive()
    }

    /** [run] starts the operation and returns false if Android refused it (then it is skipped). */
    fun enqueue(name: String, onFailed: ((Int) -> Unit)? = null, run: () -> Boolean) {
        ops.addLast(Op(name, onFailed, run))
        drive()
    }

    /** The running operation finished; [status] != 0 reports a GATT error to its owner. */
    fun done(status: Int = 0) {
        handler.removeCallbacks(timeout)
        val op = busy
        busy = null
        if (status != 0) op?.onFailed?.invoke(status)
        drive()
    }

    fun clear() {
        handler.removeCallbacks(timeout)
        ops.clear()
        busy = null
    }

    /** True while [drive] is running an op; an op that enqueues more work must not start a second, nested drive. */
    private var driving = false

    private fun drive() {
        if (busy != null || driving) return
        driving = true
        try {
            while (busy == null && ops.isNotEmpty()) {
                val op = ops.removeFirst()
                if (op.run()) {
                    busy = op
                    handler.postDelayed(timeout, TIMEOUT_MS)
                } else {
                    op.onFailed?.invoke(-1)
                }
            }
        } finally {
            driving = false
        }
    }

    private companion object {
        const val TIMEOUT_MS = 5_000L
    }
}
