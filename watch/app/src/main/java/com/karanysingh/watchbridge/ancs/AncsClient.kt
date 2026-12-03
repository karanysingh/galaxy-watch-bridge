package com.karanysingh.watchbridge.ancs

import android.os.Handler
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Talks ANCS to the iPhone. Main-thread only.
 *
 * 1. Notification Source tells us a notification was added / modified / removed (8 bytes).
 * 2. For added/modified, we write "Get Notification Attributes" to the Control Point.
 * 3. The answer streams back on Data Source, possibly split over several packets.
 * 4. If we don't know the app's display name yet, we ask with "Get App Attributes" first.
 *
 * ANCS answers one request at a time, so requests are sent one by one.
 */
class AncsClient(
    private val handler: Handler,
    private val apps: AppRegistry,
    /** Writes to the Control Point; onFailed gets the GATT status if iOS rejects it. */
    private val writeControlPoint: (bytes: ByteArray, onFailed: (Int) -> Unit) -> Unit,
    private val listener: Listener,
) {
    interface Listener {
        fun onNotification(notification: IosNotification, appName: String)
        fun onRemoved(uid: Int)
        fun log(message: String)
    }

    private data class Event(val id: Int, val flags: Int, val category: Int, val uid: Int)

    private sealed interface Request {
        data class Notification(val event: Event) : Request
        data class App(val appId: String) : Request
    }

    private val queue = ArrayDeque<Request>()
    private var current: Request? = null
    private val buffer = ByteArrayOutputStream()
    private val waitingForName = mutableMapOf<String, MutableList<IosNotification>>()

    private val timeout = Runnable {
        listener.log("ANCS: no answer for $current, skipping")
        finishCurrent()
    }

    // MARK: input from GATT

    fun onNotificationSource(value: ByteArray) {
        if (value.size < 8) return
        val event = Event(
            id = value[0].toInt() and 0xFF,
            flags = value[1].toInt() and 0xFF,
            category = value[2].toInt() and 0xFF,
            uid = le32(value, 4),
        )
        when (event.id) {
            Ancs.EVENT_REMOVED -> {
                queue.removeAll { it is Request.Notification && it.event.uid == event.uid }
                listener.onRemoved(event.uid)
            }
            Ancs.EVENT_ADDED, Ancs.EVENT_MODIFIED -> {
                // A modification replaces any fetch still waiting for the same notification.
                queue.removeAll { it is Request.Notification && it.event.uid == event.uid }
                queue.addLast(Request.Notification(event))
                sendNext()
            }
        }
    }

    fun onDataSource(value: ByteArray) {
        if (current == null) return
        buffer.write(value)
        when (val request = current) {
            is Request.Notification -> parseNotification(request.event)
            is Request.App -> parseApp(request.appId)
            null -> Unit
        }
    }

    // MARK: actions

    fun performAction(uid: Int, positive: Boolean) {
        val bytes = byteArrayOf(Ancs.CMD_PERFORM_NOTIFICATION_ACTION) + le32Bytes(uid) +
            byteArrayOf(if (positive) Ancs.ACTION_POSITIVE else Ancs.ACTION_NEGATIVE)
        writeControlPoint(bytes) { status -> listener.log("ANCS action failed: ${Ancs.errorName(status)}") }
    }

    /** Link dropped: anything in flight is gone. iOS resends existing notifications on reconnect. */
    fun reset() {
        handler.removeCallbacks(timeout)
        queue.clear()
        current = null
        buffer.reset()
        waitingForName.clear()
    }

    // MARK: request pipeline

    private fun sendNext() {
        if (current != null) return
        val request = queue.removeFirstOrNull() ?: return
        current = request
        buffer.reset()
        handler.postDelayed(timeout, REQUEST_TIMEOUT_MS)
        writeControlPoint(encode(request)) { status ->
            if (current == request) {
                listener.log("ANCS request failed: ${Ancs.errorName(status)}")
                finishCurrent()
            }
        }
    }

    private fun finishCurrent() {
        handler.removeCallbacks(timeout)
        current = null
        buffer.reset()
        sendNext()
    }

    private fun encode(request: Request): ByteArray = when (request) {
        is Request.Notification -> byteArrayOf(Ancs.CMD_GET_NOTIFICATION_ATTRIBUTES) +
            le32Bytes(request.event.uid) +
            byteArrayOf(
                Ancs.ATTR_APP_IDENTIFIER,
                Ancs.ATTR_TITLE, *le16Bytes(MAX_TITLE),
                Ancs.ATTR_SUBTITLE, *le16Bytes(MAX_TITLE),
                Ancs.ATTR_MESSAGE, *le16Bytes(MAX_MESSAGE),
                Ancs.ATTR_DATE,
                Ancs.ATTR_POSITIVE_ACTION_LABEL,
                Ancs.ATTR_NEGATIVE_ACTION_LABEL,
            )
        is Request.App -> byteArrayOf(Ancs.CMD_GET_APP_ATTRIBUTES) +
            request.appId.toByteArray(Charsets.UTF_8) +
            byteArrayOf(0, Ancs.APP_ATTR_DISPLAY_NAME)
    }

    // MARK: response parsing

    private fun parseNotification(event: Event) {
        val data = buffer.toByteArray()
        if (data.size < 5) return
        if (data[0] != Ancs.CMD_GET_NOTIFICATION_ATTRIBUTES || le32(data, 1) != event.uid) {
            listener.log("ANCS: unexpected response, dropping")
            finishCurrent()
            return
        }
        val attributes = parseAttributes(data, offset = 5, expected = NOTIFICATION_ATTRIBUTE_COUNT) ?: return

        val notification = IosNotification(
            uid = event.uid,
            flags = event.flags,
            category = IosNotification.Category.from(event.category),
            appId = attributes[Ancs.ATTR_APP_IDENTIFIER].orEmpty(),
            title = attributes[Ancs.ATTR_TITLE].orEmpty(),
            subtitle = attributes[Ancs.ATTR_SUBTITLE].orEmpty(),
            message = attributes[Ancs.ATTR_MESSAGE].orEmpty(),
            dateMillis = attributes[Ancs.ATTR_DATE]?.let(::parseDate),
            positiveLabel = attributes[Ancs.ATTR_POSITIVE_ACTION_LABEL]?.ifEmpty { null },
            negativeLabel = attributes[Ancs.ATTR_NEGATIVE_ACTION_LABEL]?.ifEmpty { null },
        )
        finishCurrentWithoutSending()

        val name = apps.displayName(notification.appId)
        if (name != null || notification.appId.isEmpty()) {
            listener.onNotification(notification, name ?: "iPhone")
        } else {
            val waiting = waitingForName.getOrPut(notification.appId) { mutableListOf() }
            waiting += notification
            if (waiting.size == 1) queue.addFirst(Request.App(notification.appId))
        }
        sendNext()
    }

    private fun parseApp(appId: String) {
        val data = buffer.toByteArray()
        if (data.isEmpty()) return
        if (data[0] != Ancs.CMD_GET_APP_ATTRIBUTES) {
            finishCurrent()
            return
        }
        val nul = data.indexOfFirst(from = 1) { it == 0.toByte() } ?: return
        val attributes = parseAttributes(data, offset = nul + 1, expected = 1) ?: return
        val name = attributes[Ancs.APP_ATTR_DISPLAY_NAME]?.ifEmpty { null } ?: fallbackName(appId)
        apps.remember(appId, name)
        finishCurrentWithoutSending()
        waitingForName.remove(appId)?.forEach { listener.onNotification(it, name) }
        sendNext()
    }

    private fun finishCurrentWithoutSending() {
        handler.removeCallbacks(timeout)
        current = null
        buffer.reset()
    }

    /** Reads `expected` (id, u16 length, value) tuples; null if more packets are still coming. */
    private fun parseAttributes(data: ByteArray, offset: Int, expected: Int): Map<Byte, String>? {
        val result = mutableMapOf<Byte, String>()
        var i = offset
        repeat(expected) {
            if (i + 3 > data.size) return null
            val id = data[i]
            val length = le16(data, i + 1)
            if (i + 3 + length > data.size) return null
            result[id] = String(data, i + 3, length, Charsets.UTF_8)
            i += 3 + length
        }
        return result
    }

    private fun parseDate(value: String): Long? = runCatching {
        SimpleDateFormat("yyyyMMdd'T'HHmmss", Locale.US).parse(value)?.time
    }.getOrNull()

    private fun fallbackName(appId: String) =
        appId.substringAfterLast('.').replaceFirstChar { it.uppercase() }.ifEmpty { "iPhone" }

    private inline fun ByteArray.indexOfFirst(from: Int, predicate: (Byte) -> Boolean): Int? {
        for (i in from until size) if (predicate(this[i])) return i
        return null
    }

    private companion object {
        const val REQUEST_TIMEOUT_MS = 4_000L
        const val NOTIFICATION_ATTRIBUTE_COUNT = 7
        const val MAX_TITLE = 64
        const val MAX_MESSAGE = 300

        fun le16(b: ByteArray, i: Int) = (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8)
        fun le32(b: ByteArray, i: Int) = (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8) or
            ((b[i + 2].toInt() and 0xFF) shl 16) or ((b[i + 3].toInt() and 0xFF) shl 24)
        fun le16Bytes(v: Int) = byteArrayOf((v and 0xFF).toByte(), ((v shr 8) and 0xFF).toByte())
        fun le32Bytes(v: Int) = byteArrayOf(
            (v and 0xFF).toByte(), ((v shr 8) and 0xFF).toByte(),
            ((v shr 16) and 0xFF).toByte(), ((v shr 24) and 0xFF).toByte(),
        )
    }
}
