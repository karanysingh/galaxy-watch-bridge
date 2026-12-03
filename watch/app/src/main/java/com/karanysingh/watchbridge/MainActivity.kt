package com.karanysingh.watchbridge

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.karanysingh.watchbridge.ams.AmsClient
import androidx.core.content.ContextCompat
import com.karanysingh.watchbridge.ancs.AppRegistry
import com.karanysingh.watchbridge.ble.BridgeService
import com.karanysingh.watchbridge.ble.BridgeState
import com.karanysingh.watchbridge.calendar.CalendarStore
import com.karanysingh.watchbridge.health.HealthStore
import com.karanysingh.watchbridge.ui.AgendaScreen
import com.karanysingh.watchbridge.weather.WeatherStore
import com.karanysingh.watchbridge.weather.WeatherWorker
import com.karanysingh.watchbridge.ui.HomeScreen
import com.karanysingh.watchbridge.ui.MediaScreen

class MainActivity : ComponentActivity() {

    companion object {
        const val EXTRA_SCREEN = "screen"
    }

    private val permissions = arrayOf(
        Manifest.permission.BLUETOOTH_SCAN,
        Manifest.permission.BLUETOOTH_CONNECT,
        Manifest.permission.POST_NOTIFICATIONS,
        Manifest.permission.BODY_SENSORS,
        Manifest.permission.ACTIVITY_RECOGNITION,
        Manifest.permission.ACCESS_COARSE_LOCATION,
    )

    /**
     * Android only lets apps ask for background access (sensors, location) after the
     * foreground grant, and one at a time. Each is asked at most once per launch.
     */
    private val requestBackground =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            BridgeService.start(this, BridgeService.ACTION_HEALTH_REGISTER)
            askBackground()
        }
    private val askedBackground = mutableSetOf<String>()

    private val requestPermissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            BridgeService.start(this)
            BridgeService.start(this, BridgeService.ACTION_HEALTH_REGISTER)
            WeatherWorker.refreshNow(this)
            askBackground()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val state by BridgeState.state.collectAsState()
            val registry = AppRegistry.get(this)
            val apps by registry.apps.collectAsState()
            val nowPlaying by AmsClient.state.collectAsState()
            val healthStats by HealthStore.get(this).stats.collectAsState()
            val calendarFeed by CalendarStore.get(this).feed.collectAsState()
            val weather by WeatherStore.get(this).state.collectAsState()
            var screen by rememberSaveable { mutableStateOf(intent.getStringExtra(EXTRA_SCREEN) ?: "home") }

            if (screen == "media") {
                BackHandler { screen = "home" }
                MediaScreen(np = nowPlaying, onCommand = { BridgeService.media(this, it) })
                return@setContent
            }
            if (screen == "agenda") {
                BackHandler { screen = "home" }
                AgendaScreen(feed = calendarFeed, onRefresh = { BridgeService.start(this, BridgeService.ACTION_CALENDAR_REFRESH) })
                return@setContent
            }
            HomeScreen(
                state = state,
                apps = apps,
                nowPlaying = nowPlaying,
                health = healthStats,
                calendar = calendarFeed,
                weather = weather,
                onRefreshWeather = { WeatherWorker.refreshNow(this) },
                onOpenAgenda = { screen = "agenda" },
                onSyncHealth = { BridgeService.start(this, BridgeService.ACTION_HEALTH_SYNC) },
                onOpenMedia = { screen = "media" },
                onConnect = { connect() },
                onPing = { BridgeService.start(this, BridgeService.ACTION_PING) },
                onTestNotification = { BridgeService.start(this, BridgeService.ACTION_TEST_NOTIFICATION) },
                onFindPhone = { BridgeService.start(this, BridgeService.ACTION_FIND_PHONE) },
                onFoundWatch = { BridgeService.start(this, BridgeService.ACTION_FOUND_WATCH) },
                onToggleApp = { app -> registry.setMuted(app.id, !app.muted) },
                onForget = { BridgeService.start(this, BridgeService.ACTION_FORGET) },
            )
        }
        // Resume the background connection whenever the app opens.
        WeatherWorker.schedule(this)
        if (hasBluetooth()) {
            BridgeService.start(this)
            // New permissions added by an update (health, location) are asked once, not every launch.
            val prefs = getSharedPreferences("bridge_ui", MODE_PRIVATE)
            val missing = permissions.filterNot(::granted)
            if (missing.isNotEmpty() && !prefs.getStringSet("asked", emptySet())!!.containsAll(missing)) {
                prefs.edit().putStringSet("asked", permissions.toSet()).apply()
                requestPermissions.launch(permissions)
            } else {
                askBackground()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // A fresh location is only allowed while the app is open (unless "all the time" is granted).
        val weather = WeatherStore.get(this).state.value.weather
        if (weather == null || System.currentTimeMillis() - weather.fetchedAtMillis > 15 * 60 * 1000L) {
            WeatherWorker.refreshNow(this)
        }
    }

    private fun askBackground() {
        val pairs = listOf(
            Manifest.permission.BODY_SENSORS to Manifest.permission.BODY_SENSORS_BACKGROUND,
            Manifest.permission.ACCESS_COARSE_LOCATION to Manifest.permission.ACCESS_BACKGROUND_LOCATION,
        )
        val next = pairs.firstOrNull { (foreground, background) ->
            granted(foreground) && !granted(background) && background !in askedBackground
        }?.second ?: return
        askedBackground += next
        requestBackground.launch(next)
    }

    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun hasBluetooth() = listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT).all {
        ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
    }

    private fun connect() {
        if (hasBluetooth()) BridgeService.start(this) else requestPermissions.launch(permissions)
    }

}
