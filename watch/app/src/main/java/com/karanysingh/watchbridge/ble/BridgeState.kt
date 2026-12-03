package com.karanysingh.watchbridge.ble

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Process-wide connection state, written by [BridgeService] and read by the UI. */
object BridgeState {
    enum class Phase(val label: String) {
        IDLE("Not connected"),
        NEEDS_PERMISSION("Needs permission"),
        BLUETOOTH_OFF("Bluetooth is off"),
        SCANNING("Looking for iPhone…"),
        CONNECTING("Connecting…"),
        PAIRING("Tap Pair on iPhone"),
        CONNECTED("Connected"),
        RECONNECTING("Waiting for iPhone…"),
    }

    data class Snapshot(
        val phase: Phase = Phase.IDLE,
        val iphoneName: String? = null,
        val iphoneAddress: String? = null,
        val bridgeAppReachable: Boolean = false,
        val ancsAvailable: Boolean = false,
        val protocolVersion: Int? = null,
        val lastPingMs: Long? = null,
        val notificationsReceived: Int = 0,
        val phoneBatteryPercent: Int? = null,
        val phoneCharging: Boolean = false,
        /** Watch clock minus iPhone clock, in seconds (from the iPhone's Current Time Service). */
        val clockOffsetSec: Long? = null,
        val findingPhone: Boolean = false,
        val watchRinging: Boolean = false,
        val log: List<String> = emptyList(),
    )

    private val _state = MutableStateFlow(Snapshot())
    val state: StateFlow<Snapshot> = _state

    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

    fun update(transform: (Snapshot) -> Snapshot) = _state.update(transform)

    fun setPhase(phase: Phase) = _state.update { it.copy(phase = phase) }

    fun log(message: String) {
        android.util.Log.i("WatchBridge", message)
        val line = "${timeFormat.format(Date())} $message"
        _state.update { it.copy(log = (listOf(line) + it.log).take(50)) }
    }
}
