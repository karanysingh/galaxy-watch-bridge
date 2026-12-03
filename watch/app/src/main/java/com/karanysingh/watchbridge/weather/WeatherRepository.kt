package com.karanysingh.watchbridge.weather

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.wear.tiles.TileService
import com.karanysingh.watchbridge.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Fetches the weather over the watch's own Wi-Fi from Open-Meteo (free, no key). Only the
 * location, rounded to about 1 km, is sent. The iPhone isn't involved.
 */
object WeatherRepository {
    private const val TAG = "WatchBridge"

    enum class Outcome { OK, NO_LOCATION, NETWORK_ERROR }

    suspend fun refresh(context: Context): Outcome {
        val store = WeatherStore.get(context)
        store.setRefreshing(true)

        val fix = currentLocation(context)
        val last = store.lastPlace()
        val place = when {
            fix == null -> last
            // Keep the saved name unless we moved more than ~5 km.
            last != null && distanceKm(last.lat, last.lon, fix.latitude, fix.longitude) < 5 && last.name != null ->
                WeatherStore.Place(fix.latitude, fix.longitude, last.name)
            else -> WeatherStore.Place(fix.latitude, fix.longitude, placeName(context, fix))
        }
        if (place == null) {
            store.setProblem(
                if (hasLocationPermission(context)) "Turn on Location to get weather" else "Allow location to get weather",
            )
            return Outcome.NO_LOCATION
        }
        store.savePlace(place)

        return runCatching { fetch(context, place) }
            .onSuccess {
                store.save(it)
                runCatching { TileService.getUpdater(context).requestUpdate(WeatherTileService::class.java) }
                Log.i(TAG, "Weather: ${deg(it.temp)} ${it.label} at ${it.place}")
            }
            .onFailure {
                Log.w(TAG, "Weather fetch failed", it)
                store.setProblem("Couldn't reach the weather service")
            }
            .fold({ Outcome.OK }, { Outcome.NETWORK_ERROR })
    }

    private suspend fun fetch(context: Context, place: WeatherStore.Place): Weather = withContext(Dispatchers.IO) {
        val fahrenheit = when (AppSettings.get(context).current.unit) {
            AppSettings.TempUnit.CELSIUS -> false
            AppSettings.TempUnit.FAHRENHEIT -> true
            AppSettings.TempUnit.AUTO -> Locale.getDefault().country in setOf("US", "LR", "MM", "BS", "KY", "PW")
        }
        val url = buildString {
            append("https://api.open-meteo.com/v1/forecast")
            append("?latitude=").append(String.format(Locale.US, "%.2f", place.lat))
            append("&longitude=").append(String.format(Locale.US, "%.2f", place.lon))
            append("&current=temperature_2m,apparent_temperature,weather_code,is_day")
            append("&hourly=temperature_2m,weather_code,precipitation_probability,is_day")
            append("&daily=temperature_2m_max,temperature_2m_min,precipitation_probability_max")
            append("&forecast_days=2&timezone=auto&timeformat=unixtime")
            if (fahrenheit) append("&temperature_unit=fahrenheit")
        }
        val connection = URL(url).openConnection() as HttpURLConnection
        val body = try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("User-Agent", "WatchBridge/0.1")
            check(connection.responseCode == 200) { "HTTP ${connection.responseCode}" }
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }

        val json = JSONObject(body)
        val current = json.getJSONObject("current")
        val daily = json.getJSONObject("daily")
        val hourly = json.getJSONObject("hourly")
        val times = hourly.getJSONArray("time")
        val nowSec = System.currentTimeMillis() / 1000
        val hours = (0 until times.length())
            .filter { times.getLong(it) > nowSec - 3600 }
            .take(13)
            .map { i ->
                val rain = hourly.getJSONArray("precipitation_probability")
                Weather.Hour(
                    timeSec = times.getLong(i),
                    temp = hourly.getJSONArray("temperature_2m").getDouble(i),
                    code = hourly.getJSONArray("weather_code").getInt(i),
                    isDay = hourly.getJSONArray("is_day").getInt(i) == 1,
                    rainChance = if (rain.isNull(i)) null else rain.getInt(i),
                )
            }
        val rainToday = daily.getJSONArray("precipitation_probability_max")
        Weather(
            place = place.name,
            fahrenheit = fahrenheit,
            temp = current.getDouble("temperature_2m"),
            feelsLike = current.getDouble("apparent_temperature"),
            code = current.getInt("weather_code"),
            isDay = current.getInt("is_day") == 1,
            high = daily.getJSONArray("temperature_2m_max").getDouble(0),
            low = daily.getJSONArray("temperature_2m_min").getDouble(0),
            rainChance = if (rainToday.isNull(0)) null else rainToday.getInt(0),
            hours = hours,
            fetchedAtMillis = System.currentTimeMillis(),
        )
    }

    fun hasLocationPermission(context: Context) =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /**
     * A coarse fix from Wi-Fi/network location. Works while the app is open; in the background it
     * needs "Allow all the time", otherwise this returns null and the last saved place is used.
     */
    @SuppressLint("MissingPermission")
    private suspend fun currentLocation(context: Context): Location? {
        if (!hasLocationPermission(context)) return null
        val lm = context.getSystemService(LocationManager::class.java) ?: return null
        if (!lm.isLocationEnabled) return null
        val providers = listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .filter { runCatching { lm.hasProvider(it) && lm.isProviderEnabled(it) }.getOrDefault(false) }
        for (provider in providers) {
            val fix = withTimeoutOrNull(20_000) {
                suspendCancellableCoroutine { cont ->
                    val signal = CancellationSignal()
                    cont.invokeOnCancellation { signal.cancel() }
                    runCatching {
                        lm.getCurrentLocation(provider, signal, context.mainExecutor) { location ->
                            if (cont.isActive) cont.resume(location)
                        }
                    }.onFailure { if (cont.isActive) cont.resume(null) }
                }
            }
            if (fix != null) return fix
        }
        return providers
            .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
    }

    private suspend fun placeName(context: Context, location: Location): String? {
        if (!Geocoder.isPresent()) return null
        return withTimeoutOrNull(10_000) {
            suspendCancellableCoroutine { cont ->
                runCatching {
                    Geocoder(context).getFromLocation(location.latitude, location.longitude, 1, object : Geocoder.GeocodeListener {
                        override fun onGeocode(addresses: MutableList<android.location.Address>) {
                            val a = addresses.firstOrNull()
                            if (cont.isActive) cont.resume(a?.locality ?: a?.subAdminArea ?: a?.adminArea)
                        }

                        override fun onError(errorMessage: String?) {
                            if (cont.isActive) cont.resume(null)
                        }
                    })
                }.onFailure { if (cont.isActive) cont.resume(null) }
            }
        }
    }

    private fun distanceKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val out = FloatArray(1)
        Location.distanceBetween(lat1, lon1, lat2, lon2, out)
        return out[0] / 1000.0
    }
}
