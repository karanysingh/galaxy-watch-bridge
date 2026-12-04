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
import androidx.compose.runtime.produceState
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
import com.karanysingh.watchbridge.ui.AppsScreen
import com.karanysingh.watchbridge.ui.DebugScreen
import com.karanysingh.watchbridge.ui.SettingsScreen
import com.karanysingh.watchbridge.weather.WeatherStore
import com.karanysingh.watchbridge.weather.WeatherWorker
import com.karanysingh.watchbridge.ui.HomeScreen
import com.karanysingh.watchbridge.ams.CoverArt
import com.karanysingh.watchbridge.ui.MediaScreen

class MainActivity : ComponentActivity() {

    companion object {
        const val EXTRA_SCREEN = "screen"
    }

    /** A screen asked for by an intent while the app is already open (e.g. the watch face's music icon). */
    private val requestedScreen = mutableStateOf<Pair<String, Long>?>(null)

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(EXTRA_SCREEN)?.let { requestedScreen.value = it to System.nanoTime() }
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
            val requested by requestedScreen
            androidx.compose.runtime.LaunchedEffect(requested) { requested?.let { screen = it.first } }

            val settings by AppSettings.get(this).values.collectAsState()
            if (screen == "media") {
                BackHandler { screen = "home" }
                val cover by produceState<android.graphics.Bitmap?>(null, settings.albumArt, nowPlaying.artist, nowPlaying.title) {
                    value = if (settings.albumArt) CoverArt.load(this@MainActivity, nowPlaying.artist, nowPlaying.title) else null
                }
                MediaScreen(np = nowPlaying, cover = cover, onCommand = { BridgeService.media(this, it) })
                return@setContent
            }
            val medsFeed by com.karanysingh.watchbridge.meds.MedsStore.get(this).feed.collectAsState()
            if (screen == "meds") {
                BackHandler { screen = "home" }
                com.karanysingh.watchbridge.ui.MedsScreen(feed = medsFeed, onRefresh = { BridgeService.start(this, BridgeService.ACTION_MEDS_REFRESH) })
                return@setContent
            }
            if (screen == "agenda") {
                BackHandler { screen = "home" }
                AgendaScreen(feed = calendarFeed, onRefresh = { BridgeService.start(this, BridgeService.ACTION_CALENDAR_REFRESH) })
                return@setContent
            }
            when (screen) {
                "settings" -> {
                    BackHandler { screen = "home" }
                    SettingsScreen(
                        settings = settings,
                        apps = apps,
                        health = healthStats,
                        state = state,
                        appVersion = appVersion(),
                        onChange = { change ->
                            AppSettings.get(this).update(change)
                            BridgeService.start(this, BridgeService.ACTION_SETTINGS_CHANGED)
                        },
                        onOpenApps = { screen = "apps" },
                        onSyncHealth = { BridgeService.start(this, BridgeService.ACTION_HEALTH_SYNC) },
                        onRepair = {
                            BridgeService.start(this, BridgeService.ACTION_REPAIR)
                            screen = "home"
                        },
                        onForget = {
                            BridgeService.start(this, BridgeService.ACTION_FORGET)
                            screen = "home"
                        },
                        onOpenDebug = { screen = "debug" },
                    )
                }
                "apps" -> {
                    BackHandler { screen = "settings" }
                    AppsScreen(apps = apps, onToggleApp = { app -> registry.setMuted(app.id, !app.muted) })
                }
                "debug" -> {
                    BackHandler { screen = "settings" }
                    DebugScreen(
                        state = state,
                        onPing = { BridgeService.start(this, BridgeService.ACTION_PING) },
                        onTestNotification = { BridgeService.start(this, BridgeService.ACTION_TEST_NOTIFICATION) },
                    )
                }
                else -> HomeScreen(
                    state = state,
                    settings = settings,
                    nowPlaying = nowPlaying,
                    calendar = calendarFeed,
                    weather = weather,
                    onConnect = { connect() },
                    onFindPhone = { BridgeService.start(this, BridgeService.ACTION_FIND_PHONE) },
                    onFoundWatch = { BridgeService.start(this, BridgeService.ACTION_FOUND_WATCH) },
                    onOpenMedia = { screen = "media" },
                    onOpenAgenda = { screen = "agenda" },
                    meds = medsFeed,
                    onOpenMeds = { screen = "meds" },
                    onRefreshWeather = { WeatherWorker.refreshNow(this) },
                    onOpenSettings = { screen = "settings" },
                )
            }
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


    private fun appVersion(): String =
        runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "?"
}
