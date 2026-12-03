package com.karanysingh.watchbridge.ancs

/** One iPhone notification, as delivered by ANCS (Apple Notification Center Service). */
data class IosNotification(
    val uid: Int,
    val flags: Int,
    val category: Category,
    val appId: String,
    val title: String,
    val subtitle: String,
    val message: String,
    val dateMillis: Long?,
    val positiveLabel: String?,
    val negativeLabel: String?,
) {
    val isSilent get() = flags and Ancs.FLAG_SILENT != 0
    val isImportant get() = flags and Ancs.FLAG_IMPORTANT != 0
    val isPreExisting get() = flags and Ancs.FLAG_PRE_EXISTING != 0
    val hasPositiveAction get() = flags and Ancs.FLAG_POSITIVE_ACTION != 0
    val hasNegativeAction get() = flags and Ancs.FLAG_NEGATIVE_ACTION != 0

    enum class Category(val id: Int) {
        OTHER(0), INCOMING_CALL(1), MISSED_CALL(2), VOICEMAIL(3), SOCIAL(4), SCHEDULE(5),
        EMAIL(6), NEWS(7), HEALTH_AND_FITNESS(8), BUSINESS_AND_FINANCE(9), LOCATION(10), ENTERTAINMENT(11);

        val isCall get() = this == INCOMING_CALL

        companion object {
            fun from(id: Int) = entries.firstOrNull { it.id == id } ?: OTHER
        }
    }
}

/** ANCS protocol constants (Apple "ANCS Specification"). */
object Ancs {
    // Notification Source event IDs
    const val EVENT_ADDED = 0
    const val EVENT_MODIFIED = 1
    const val EVENT_REMOVED = 2

    // Event flags
    const val FLAG_SILENT = 1 shl 0
    const val FLAG_IMPORTANT = 1 shl 1
    const val FLAG_PRE_EXISTING = 1 shl 2
    const val FLAG_POSITIVE_ACTION = 1 shl 3
    const val FLAG_NEGATIVE_ACTION = 1 shl 4

    // Control Point command IDs
    const val CMD_GET_NOTIFICATION_ATTRIBUTES: Byte = 0
    const val CMD_GET_APP_ATTRIBUTES: Byte = 1
    const val CMD_PERFORM_NOTIFICATION_ACTION: Byte = 2

    // Notification attribute IDs
    const val ATTR_APP_IDENTIFIER: Byte = 0
    const val ATTR_TITLE: Byte = 1
    const val ATTR_SUBTITLE: Byte = 2
    const val ATTR_MESSAGE: Byte = 3
    const val ATTR_DATE: Byte = 5
    const val ATTR_POSITIVE_ACTION_LABEL: Byte = 6
    const val ATTR_NEGATIVE_ACTION_LABEL: Byte = 7

    // App attribute IDs
    const val APP_ATTR_DISPLAY_NAME: Byte = 0

    // Action IDs
    const val ACTION_POSITIVE: Byte = 0
    const val ACTION_NEGATIVE: Byte = 1

    /** Control Point errors arrive as the GATT status of the write. */
    fun errorName(status: Int) = when (status) {
        0xA0 -> "unknown command"
        0xA1 -> "invalid command"
        0xA2 -> "invalid parameter (notification gone?)"
        0xA3 -> "action failed"
        else -> "status $status"
    }
}
