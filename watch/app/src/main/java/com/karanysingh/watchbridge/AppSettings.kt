package com.karanysingh.watchbridge

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** User settings on the watch. Changes are applied by BridgeService (ACTION_SETTINGS_CHANGED). */
class AppSettings private constructor(private val prefs: SharedPreferences) {

    enum class TempUnit(val label: String) { AUTO("Auto"), CELSIUS("°C"), FAHRENHEIT("°F") }

    data class Values(
        /** Mirror iPhone notifications on the watch. */
        val notifications: Boolean = true,
        /** Collect health readings and send them to Apple Health. */
        val health: Boolean = true,
        /** Fetch weather for the tile. */
        val weather: Boolean = true,
        val unit: TempUnit = TempUnit.AUTO,
        /** Use the low-power Bluetooth link when idle (see BridgeService.needFastLink). */
        val lowPowerLink: Boolean = true,
        /** Look up album covers online for the media screen. */
        val albumArt: Boolean = true,
    )

    private val _values = MutableStateFlow(load())
    val values: StateFlow<Values> = _values

    val current: Values get() = _values.value

    fun update(transform: (Values) -> Values) {
        val next = transform(_values.value)
        prefs.edit()
            .putBoolean("notifications", next.notifications)
            .putBoolean("health", next.health)
            .putBoolean("weather", next.weather)
            .putString("unit", next.unit.name)
            .putBoolean("lowPowerLink", next.lowPowerLink)
            .putBoolean("albumArt", next.albumArt)
            .apply()
        _values.value = next
    }

    private fun load(): Values {
        val d = Values()
        return Values(
            notifications = prefs.getBoolean("notifications", d.notifications),
            health = prefs.getBoolean("health", d.health),
            weather = prefs.getBoolean("weather", d.weather),
            unit = runCatching { TempUnit.valueOf(prefs.getString("unit", d.unit.name)!!) }.getOrDefault(d.unit),
            lowPowerLink = prefs.getBoolean("lowPowerLink", d.lowPowerLink),
            albumArt = prefs.getBoolean("albumArt", d.albumArt),
        )
    }

    companion object {
        @Volatile private var instance: AppSettings? = null

        fun get(context: Context): AppSettings = instance ?: synchronized(this) {
            instance ?: AppSettings(
                context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE),
            ).also { instance = it }
        }
    }
}
