package com.karanysingh.watchbridge.weather

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Current conditions plus the next hours, as fetched from Open-Meteo. */
data class Weather(
    val place: String?,
    val fahrenheit: Boolean,
    val temp: Double,
    val feelsLike: Double,
    val code: Int,
    val isDay: Boolean,
    val high: Double,
    val low: Double,
    /** Today's highest chance of rain, 0–100; null if unknown. */
    val rainChance: Int?,
    val hours: List<Hour>,
    val fetchedAtMillis: Long,
) {
    data class Hour(val timeSec: Long, val temp: Double, val code: Int, val isDay: Boolean, val rainChance: Int?)

    val emoji get() = WeatherCodes.emoji(code, isDay)
    val label get() = WeatherCodes.label(code)

    /** Every [step] hours after now, [count] of them. */
    fun upcomingHours(nowSec: Long, count: Int = 3, step: Int = 2): List<Hour> =
        hours.filter { it.timeSec > nowSec }.filterIndexed { i, _ -> (i + 1) % step == 0 }.take(count)
}

fun deg(value: Double) = "${Math.round(value)}°"

/** WMO weather codes used by Open-Meteo. */
object WeatherCodes {
    fun label(code: Int): String = when (code) {
        0 -> "Clear"
        1 -> "Mostly clear"
        2 -> "Partly cloudy"
        3 -> "Cloudy"
        45, 48 -> "Fog"
        51, 53, 55 -> "Drizzle"
        56, 57 -> "Freezing drizzle"
        61 -> "Light rain"
        63 -> "Rain"
        65 -> "Heavy rain"
        66, 67 -> "Freezing rain"
        71 -> "Light snow"
        73 -> "Snow"
        75 -> "Heavy snow"
        77 -> "Snow grains"
        80, 81 -> "Showers"
        82 -> "Heavy showers"
        85, 86 -> "Snow showers"
        95 -> "Thunderstorm"
        96, 99 -> "Thunderstorm, hail"
        else -> "—"
    }

    fun emoji(code: Int, isDay: Boolean): String = when (code) {
        0 -> if (isDay) "☀️" else "🌙"
        1 -> if (isDay) "🌤️" else "🌙"
        2 -> if (isDay) "⛅" else "☁️"
        3 -> "☁️"
        45, 48 -> "🌫️"
        51, 53, 55, 80, 81 -> if (isDay) "🌦️" else "🌧️"
        56, 57, 61, 63, 65, 66, 67, 82 -> "🌧️"
        71, 73, 75, 77, 85, 86 -> "🌨️"
        95, 96, 99 -> "⛈️"
        else -> "🌡️"
    }
}

/** The last weather fetched (saved, so the tile works offline) and the refresh status. */
class WeatherStore private constructor(context: Context) {
    data class State(val weather: Weather? = null, val refreshing: Boolean = false, val problem: String? = null)

    private val file = File(context.filesDir, "weather.json")
    private val prefs = context.getSharedPreferences("weather", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(State(weather = load()))
    val state: StateFlow<State> = _state

    fun setRefreshing(on: Boolean) = _state.update { it.copy(refreshing = on) }

    fun setProblem(problem: String?) = _state.update { it.copy(problem = problem, refreshing = false) }

    fun save(weather: Weather) {
        _state.value = State(weather = weather)
        runCatching { file.writeText(toJson(weather).toString()) }
    }

    /** Last location used, so the weather can refresh when a fresh fix isn't allowed (app in background). */
    data class Place(val lat: Double, val lon: Double, val name: String?)

    fun lastPlace(): Place? {
        if (!prefs.contains("lat")) return null
        return Place(
            prefs.getFloat("lat", 0f).toDouble(),
            prefs.getFloat("lon", 0f).toDouble(),
            prefs.getString("name", null),
        )
    }

    fun savePlace(place: Place) {
        prefs.edit()
            .putFloat("lat", place.lat.toFloat())
            .putFloat("lon", place.lon.toFloat())
            .putString("name", place.name)
            .apply()
    }

    private fun toJson(w: Weather) = JSONObject()
        .put("place", w.place ?: JSONObject.NULL)
        .put("fahrenheit", w.fahrenheit)
        .put("temp", w.temp).put("feelsLike", w.feelsLike)
        .put("code", w.code).put("isDay", w.isDay)
        .put("high", w.high).put("low", w.low)
        .put("rainChance", w.rainChance ?: -1)
        .put("fetchedAt", w.fetchedAtMillis)
        .put("hours", JSONArray(w.hours.map {
            JSONObject().put("t", it.timeSec).put("temp", it.temp).put("code", it.code)
                .put("isDay", it.isDay).put("rain", it.rainChance ?: -1)
        }))

    private fun load(): Weather? = runCatching {
        val j = JSONObject(file.readText())
        val hours = j.getJSONArray("hours")
        Weather(
            place = j.optString("place").takeIf { !j.isNull("place") && it.isNotBlank() },
            fahrenheit = j.getBoolean("fahrenheit"),
            temp = j.getDouble("temp"), feelsLike = j.getDouble("feelsLike"),
            code = j.getInt("code"), isDay = j.getBoolean("isDay"),
            high = j.getDouble("high"), low = j.getDouble("low"),
            rainChance = j.getInt("rainChance").takeIf { it >= 0 },
            hours = List(hours.length()) { i ->
                val h = hours.getJSONObject(i)
                Weather.Hour(h.getLong("t"), h.getDouble("temp"), h.getInt("code"), h.getBoolean("isDay"), h.getInt("rain").takeIf { it >= 0 })
            },
            fetchedAtMillis = j.getLong("fetchedAt"),
        )
    }.getOrNull()

    companion object {
        @Volatile private var instance: WeatherStore? = null

        fun get(context: Context): WeatherStore = instance ?: synchronized(this) {
            instance ?: WeatherStore(context.applicationContext).also { instance = it }
        }
    }
}
