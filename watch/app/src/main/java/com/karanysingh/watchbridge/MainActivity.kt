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
    )

    /** Android only lets apps ask for background sensor access after the foreground grant. */
    private val requestBackgroundSensors =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            BridgeService.start(this, BridgeService.ACTION_HEALTH_REGISTER)
        }

    private val requestPermissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            BridgeService.start(this)
            BridgeService.start(this, BridgeService.ACTION_HEALTH_REGISTER)
            askBackgroundSensors()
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
        if (hasPermissions()) {
            BridgeService.start(this)
            askBackgroundSensors()
        } else if (hasBluetooth()) {
            // Updated from an older version: ask for the new health permissions too.
            requestPermissions.launch(permissions)
        }
    }

    private fun askBackgroundSensors() {
        val bg = Manifest.permission.BODY_SENSORS_BACKGROUND
        val sensors = ContextCompat.checkSelfPermission(this, Manifest.permission.BODY_SENSORS) == PackageManager.PERMISSION_GRANTED
        if (sensors && ContextCompat.checkSelfPermission(this, bg) != PackageManager.PERMISSION_GRANTED) {
            requestBackgroundSensors.launch(bg)
        }
    }

    private fun hasBluetooth() = listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT).all {
        ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
    }

    private fun connect() {
        if (hasPermissions()) BridgeService.start(this) else requestPermissions.launch(permissions)
    }

    private fun hasPermissions() = permissions.all {
        ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
    }
}
