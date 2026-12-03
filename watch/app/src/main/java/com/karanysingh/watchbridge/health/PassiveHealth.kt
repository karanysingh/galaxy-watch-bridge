package com.karanysingh.watchbridge.health

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.health.services.client.HealthServices
import androidx.health.services.client.PassiveListenerService
import androidx.health.services.client.data.DataPointContainer
import androidx.health.services.client.data.DataType
import androidx.health.services.client.data.IntervalDataPoint
import androidx.health.services.client.data.PassiveListenerConfig
import kotlinx.coroutines.guava.await
import java.time.Instant

/**
 * Background health collection via Wear OS Health Services. Wear OS batches readings and
 * wakes [PassiveHealthService] with them, even when the app isn't running.
 */
object PassiveHealth {
    private const val TAG = "WatchBridge"

    /** Interval types (deltas) we'd like; each is used only if this watch supports it passively. */
    private val wanted = mapOf(
        DataType.HEART_RATE_BPM to HealthStore.Type.HEART_RATE,
        DataType.STEPS to HealthStore.Type.STEPS,
        DataType.CALORIES to HealthStore.Type.ACTIVE_ENERGY,
        DataType.DISTANCE to HealthStore.Type.DISTANCE,
        DataType.FLOORS to HealthStore.Type.FLOORS,
    )

    fun hasPermissions(context: Context) = listOf(
        Manifest.permission.BODY_SENSORS,
        Manifest.permission.ACTIVITY_RECOGNITION,
    ).all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

    /** Registers (or re-registers) for passive data. Safe to call repeatedly. Returns what is collected. */
    suspend fun register(context: Context): List<HealthStore.Type> {
        if (!hasPermissions(context)) return emptyList()
        val client = HealthServices.getClient(context).passiveMonitoringClient
        val supported = client.getCapabilitiesAsync().await().supportedDataTypesPassiveMonitoring
        val types = wanted.keys.filter { it in supported }.toSet()
        Log.i(TAG, "Passive health: supported=${supported.map { it.name }} using=${types.map { it.name }}")
        if (types.isEmpty()) return emptyList()

        val config = PassiveListenerConfig.builder().setDataTypes(types).build()
        client.setPassiveListenerServiceAsync(PassiveHealthService::class.java, config).await()
        return types.mapNotNull { wanted[it] }
    }

    /** Stops background collection (the "Sync to Apple Health" setting was turned off). */
    suspend fun unregister(context: Context) {
        HealthServices.getClient(context).passiveMonitoringClient.clearPassiveListenerServiceAsync().await()
    }

    /** Converts Health Services data points into store rows. */
    fun toSamples(container: DataPointContainer): List<HealthStore.Sample> {
        val boot = Instant.ofEpochMilli(System.currentTimeMillis() - SystemClock.elapsedRealtime())
        val out = mutableListOf<HealthStore.Sample>()

        container.getData(DataType.HEART_RATE_BPM).forEach { p ->
            if (p.value > 0) {
                out += HealthStore.Sample(0, HealthStore.Type.HEART_RATE, p.getTimeInstant(boot).epochSecond, 0, p.value.toFloat())
            }
        }

        fun <T : Number> intervals(points: List<IntervalDataPoint<T>>, storeType: HealthStore.Type) {
            points.forEach { p ->
                val v = p.value.toDouble()
                if (v <= 0.0) return@forEach
                val start = p.getStartInstant(boot).epochSecond
                val end = p.getEndInstant(boot).epochSecond
                out += HealthStore.Sample(0, storeType, start, (end - start).coerceIn(0, 65_535).toInt(), v.toFloat())
            }
        }
        intervals(container.getData(DataType.STEPS), HealthStore.Type.STEPS)
        intervals(container.getData(DataType.CALORIES), HealthStore.Type.ACTIVE_ENERGY)
        intervals(container.getData(DataType.DISTANCE), HealthStore.Type.DISTANCE)
        intervals(container.getData(DataType.FLOORS), HealthStore.Type.FLOORS)
        return out
    }
}

class PassiveHealthService : PassiveListenerService() {
    override fun onNewDataPointsReceived(dataPoints: DataPointContainer) {
        val samples = PassiveHealth.toSamples(dataPoints)
        Log.i("WatchBridge", "Passive health: ${samples.size} new readings")
        HealthStore.get(this).add(samples)
    }
}
