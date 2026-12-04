package com.karanysingh.watchbridge.ble

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelUuid
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.karanysingh.watchbridge.AppSettings
import com.karanysingh.watchbridge.MainActivity
import com.karanysingh.watchbridge.ams.AmsClient
import com.karanysingh.watchbridge.ams.MediaBridge
import com.karanysingh.watchbridge.ancs.AncsClient
import com.karanysingh.watchbridge.ancs.AppRegistry
import com.karanysingh.watchbridge.ancs.IosNotification
import com.karanysingh.watchbridge.ancs.NotificationMirror
import com.karanysingh.watchbridge.ble.BridgeState.Phase
import com.karanysingh.watchbridge.calendar.CalendarStore
import com.karanysingh.watchbridge.find.WatchFinder
import com.karanysingh.watchbridge.health.HealthStore
import com.karanysingh.watchbridge.health.HealthSync
import com.karanysingh.watchbridge.health.PassiveHealth
import com.karanysingh.watchbridge.weather.WeatherWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.UUID

/**
 * Keeps the watch connected to the iPhone (docs/ARCHITECTURE.md §2) and mirrors its
 * notifications over ANCS (§3).
 *
 * First time: scan for the bridge service the iOS app advertises → connect → bond
 * (iOS shows "Pair") → remember the iPhone. After that: reconnect to the bonded iPhone
 * with autoConnect, which waits in the background until it's in range. The iOS app
 * does not need to be open; ANCS is served by iOS itself.
 *
 * All Bluetooth callbacks are funnelled onto the main thread so state is single-threaded,
 * and every GATT read/write goes through [GattQueue].
 */
@SuppressLint("MissingPermission") // checked in hasPermissions() before any Bluetooth call
class BridgeService : Service() {

    companion object {
        const val ACTION_START = "com.karanysingh.watchbridge.START"
        const val ACTION_PING = "com.karanysingh.watchbridge.PING"
        const val ACTION_FORGET = "com.karanysingh.watchbridge.FORGET"
        const val ACTION_TEST_NOTIFICATION = "com.karanysingh.watchbridge.TEST_NOTIFICATION"
        const val ACTION_ANCS_PERFORM = "com.karanysingh.watchbridge.ANCS_PERFORM"
        const val EXTRA_UID = "uid"
        const val EXTRA_POSITIVE = "positive"
        const val ACTION_MEDIA = "com.karanysingh.watchbridge.MEDIA"
        const val EXTRA_MEDIA_COMMAND = "command"
        const val ACTION_FIND_PHONE = "com.karanysingh.watchbridge.FIND_PHONE"
        const val ACTION_FOUND_WATCH = "com.karanysingh.watchbridge.FOUND_WATCH"
        const val ACTION_SETTINGS_CHANGED = "com.karanysingh.watchbridge.SETTINGS_CHANGED"
        /** Forget the iPhone on the watch, then scan and pair again. */
        const val ACTION_REPAIR = "com.karanysingh.watchbridge.REPAIR"
        const val ACTION_CALENDAR_REFRESH = "com.karanysingh.watchbridge.CALENDAR_REFRESH"
        const val ACTION_MEDS_REFRESH = "com.karanysingh.watchbridge.MEDS_REFRESH"
        const val ACTION_HEALTH_SYNC = "com.karanysingh.watchbridge.HEALTH_SYNC"
        /** Re-register passive health monitoring (after the health permissions are granted). */
        const val ACTION_HEALTH_REGISTER = "com.karanysingh.watchbridge.HEALTH_REGISTER"

        /** Sends an AMS remote command (play, next, volume…) to the iPhone. */
        fun media(context: Context, command: AmsClient.Command) {
            val intent = Intent(context, BridgeService::class.java)
                .setAction(ACTION_MEDIA)
                .putExtra(EXTRA_MEDIA_COMMAND, command.name)
            ContextCompat.startForegroundService(context, intent)
        }

        private const val CHANNEL_ID = "bridge"
        private const val NOTIFICATION_ID = 1
        private const val PREFS = "bridge"
        private const val KEY_ADDRESS = "iphone_address"
        private const val KEY_NAME = "iphone_name"
        private const val SCAN_TIMEOUT_MS = 60_000L
        private const val MTU = 247
        /** Time to let a connection-parameter change settle before the next GATT operation. */
        private const val LINK_CHANGE_MS = 400L
        private const val IOS_APP_ID = "com.karanysingh.watchbridge"

        fun start(context: Context, action: String = ACTION_START) {
            val intent = Intent(context, BridgeService::class.java).setAction(action)
            ContextCompat.startForegroundService(context, intent)
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val adapter: BluetoothAdapter? by lazy {
        getSystemService(BluetoothManager::class.java)?.adapter
    }
    private val prefs by lazy { getSharedPreferences(PREFS, MODE_PRIVATE) }
    private val apps by lazy { AppRegistry.get(this) }
    private val mirror by lazy { NotificationMirror(this, apps) }
    private val queue = GattQueue(main) { name -> BridgeState.log("Timed out: $name") }
    private lateinit var ancs: AncsClient
    private lateinit var media: MediaBridge
    private val finder by lazy { WatchFinder(this, main) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val healthStore by lazy { HealthStore.get(this) }
    private val calendar by lazy { CalendarStore.get(this) }
    private val meds by lazy { com.karanysingh.watchbridge.meds.MedsStore.get(this) }
    private val settings by lazy { AppSettings.get(this) }
    /** The settings last applied, to see what changed. */
    private lateinit var applied: AppSettings.Values
    private lateinit var health: HealthSync

    private var gatt: BluetoothGatt? = null
    private var scanning = false
    private var reconnectAttempt = 0
    private var pingSentAt: Long? = null
    /** Android starts every link at BALANCED; we drop to LOW_POWER once nothing needs a fast link. */
    private var fastLink = true
    /** Why the link must stay fast right now ("setup", "health"). */
    private val fastReasons = mutableSetOf<String>()
    private var servicesRequested = false // iOS starts its own MTU exchange; discover only once per link

    // MARK: lifecycle

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForeground(
            NOTIFICATION_ID,
            buildNotification(BridgeState.state.value.phase.label),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
        )
        ancs = AncsClient(main, apps, ::writeControlPoint, ancsListener)
        media = MediaBridge(this) { command -> sendMediaCommand(command) }
        applied = settings.current
        health = HealthSync(
            main, healthStore, ::writeHealthUpload, BridgeState::log,
            setFastLink = { fast -> needFastLink("health", fast) },
            isEnabled = { settings.current.health },
        )
        healthStore.onNewData = { main.post { health.onNewData() } }
        if (applied.health) registerHealth()
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
        }
        registerReceiver(systemReceiver, filter, RECEIVER_EXPORTED)
        BridgeState.update {
            it.copy(iphoneName = prefs.getString(KEY_NAME, null), iphoneAddress = prefs.getString(KEY_ADDRESS, null))
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PING -> ping()
            ACTION_FORGET -> forget()
            ACTION_TEST_NOTIFICATION -> requestTestNotification()
            ACTION_FIND_PHONE -> toggleFindPhone()
            ACTION_HEALTH_SYNC -> health.sync()
            ACTION_SETTINGS_CHANGED -> applySettings()
            ACTION_REPAIR -> {
                forget()
                begin()
            }
            ACTION_CALENDAR_REFRESH -> if (sendCommand(BleSpec.Opcode.CALENDAR_REQUEST, "calendar request")) BridgeState.log("→ asked iPhone for the calendar")
            ACTION_MEDS_REFRESH -> if (sendCommand(BleSpec.Opcode.MEDS_REQUEST, "medications request")) BridgeState.log("→ asked iPhone for medications")
            ACTION_HEALTH_REGISTER -> if (settings.current.health) registerHealth()
            ACTION_FOUND_WATCH -> {
                stopRinging()
                sendCommand(BleSpec.Opcode.FIND_WATCH_STOP, "found watch")
            }
            ACTION_MEDIA -> intent.getStringExtra(EXTRA_MEDIA_COMMAND)
                ?.let { name -> AmsClient.Command.entries.firstOrNull { it.name == name } }
                ?.let(::sendMediaCommand)
            ACTION_ANCS_PERFORM -> {
                val uid = intent.getIntExtra(EXTRA_UID, -1)
                val positive = intent.getBooleanExtra(EXTRA_POSITIVE, false)
                if (uid >= 0) {
                    BridgeState.log("→ ${if (positive) "positive" else "negative"} action on #$uid")
                    ancs.performAction(uid, positive)
                }
            }
            else -> begin()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        media.release()
        healthStore.onNewData = null
        health.onLinkDown()
        scope.cancel()
        finder.stop()
        stopScan()
        queue.clear()
        gatt?.close()
        gatt = null
        unregisterReceiver(systemReceiver)
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    // MARK: connection flow

    private fun begin() {
        if (!hasPermissions()) {
            setPhase(Phase.NEEDS_PERMISSION)
            return
        }
        val bt = adapter
        if (bt == null || !bt.isEnabled) {
            setPhase(Phase.BLUETOOTH_OFF)
            return
        }
        if (gatt != null || scanning) return // already working on it

        val known = knownIphone()
        if (known != null) {
            BridgeState.log("Reconnecting to iPhone")
            setPhase(Phase.RECONNECTING)
            connect(known, autoConnect = true)
        } else {
            startScan()
        }
    }

    /** The remembered iPhone, if it is still bonded. */
    private fun knownIphone(): BluetoothDevice? {
        val address = prefs.getString(KEY_ADDRESS, null) ?: return null
        val bonded = adapter?.bondedDevices.orEmpty()
        return bonded.firstOrNull { it.address == address }
            ?: run {
                BridgeState.log("Saved iPhone is no longer paired; scanning again")
                prefs.edit().remove(KEY_ADDRESS).remove(KEY_NAME).apply()
                null
            }
    }

    private fun startScan() {
        val scanner = adapter?.bluetoothLeScanner ?: return
        val filters = listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(BleSpec.Bridge.SERVICE)).build())
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner.startScan(filters, settings, scanCallback)
        scanning = true
        setPhase(Phase.SCANNING)
        BridgeState.log("Scanning for the iPhone app…")
        main.postDelayed(scanTimeout, SCAN_TIMEOUT_MS)
    }

    private fun stopScan() {
        main.removeCallbacks(scanTimeout)
        if (!scanning) return
        scanning = false
        if (hasPermissions()) adapter?.bluetoothLeScanner?.stopScan(scanCallback)
    }

    private val scanTimeout = Runnable {
        stopScan()
        BridgeState.log("iPhone not found. Open Watch Bridge on the iPhone and tap Connect again.")
        setPhase(Phase.IDLE)
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            main.post {
                if (!scanning) return@post
                stopScan()
                BridgeState.log("Found ${result.device.address} (RSSI ${result.rssi})")
                connect(result.device, autoConnect = false)
            }
        }

        override fun onScanFailed(errorCode: Int) {
            main.post {
                scanning = false
                BridgeState.log("Scan failed: $errorCode")
                setPhase(Phase.IDLE)
            }
        }
    }

    private fun connect(device: BluetoothDevice, autoConnect: Boolean) {
        gatt?.close()
        resetLinkState()
        if (!autoConnect) setPhase(Phase.CONNECTING)
        gatt = device.connectGatt(this, autoConnect, gattCallback, BluetoothDevice.TRANSPORT_LE)
    }

    private fun resetLinkState() {
        servicesRequested = false
        fastLink = true
        fastReasons.clear()
        fastReasons += "setup"
        if (!settings.current.lowPowerLink) fastReasons += "user"
        if (::health.isInitialized) health.onLinkDown()
        queue.clear()
        if (::ancs.isInitialized) ancs.reset()
        AmsClient.reset()
    }

    private fun scheduleReconnect() {
        val device = knownIphone()
        if (device == null) {
            setPhase(Phase.IDLE)
            return
        }
        setPhase(Phase.RECONNECTING)
        // autoConnect waits for the iPhone itself; the delay only guards against tight error loops.
        val delay = (1_000L shl reconnectAttempt.coerceAtMost(5)).coerceAtMost(30_000L)
        reconnectAttempt++
        main.postDelayed({ if (gatt == null) connect(device, autoConnect = true) }, delay)
    }

    private fun onLinkUp(g: BluetoothGatt) {
        val device = g.device
        if (device.bondState == BluetoothDevice.BOND_BONDED) {
            g.requestMtu(MTU)
        } else {
            setPhase(Phase.PAIRING)
            BridgeState.log("Pairing… tap Pair on the iPhone")
            if (device.bondState == BluetoothDevice.BOND_NONE && !device.createBond()) {
                BridgeState.log("Could not start pairing")
            }
            // Continues in systemReceiver when the bond completes.
        }
    }

    /** Runs after every (re)discovery: subscribe to ANCS and to the iOS app's service. */
    private fun setUpServices(g: BluetoothGatt) {
        queue.clear()
        // The queue was just emptied, so a pending speed change may be lost: re-assert "fast" for setup.
        fastLink = false
        needFastLink("setup", true)
        ancs.reset()

        val ancsService = g.getService(BleSpec.Ancs.SERVICE)
        val bridge = g.getService(BleSpec.Bridge.SERVICE)
        BridgeState.update { it.copy(ancsAvailable = ancsService != null, bridgeAppReachable = bridge != null) }
        BridgeState.log("Services: bridge=${bridge != null} ancs=${ancsService != null}")
        g.services.filter { it.uuid == BleSpec.Bridge.SERVICE }.forEachIndexed { i, svc ->
            android.util.Log.d("WatchBridge", "bridge service #$i: " + svc.characteristics.joinToString { nameOf(it.uuid) })
        }
        rememberIphone(g.device)
        markConnected()

        bridge?.getCharacteristic(BleSpec.Bridge.VERSION)?.let { enqueueRead(g, it) }
        bridge?.getCharacteristic(BleSpec.Bridge.COMMAND)?.let { command ->
            // Without this subscription the iPhone app never sees the watch, so start over.
            enqueueSubscribe(g, command) { status -> setupFailed(g, "subscribe Command ($status)") }
            queue.enqueue("ping") { sendPing(g) }
        }
        bridge?.getCharacteristic(BleSpec.Bridge.PHONE_BATTERY)?.let { battery ->
            enqueueRead(g, battery)
            enqueueSubscribe(g, battery)
        }
        // Subscribing makes the iPhone send the calendar feed.
        bridge?.getCharacteristic(BleSpec.Bridge.CALENDAR)?.let { enqueueSubscribe(g, it) }
        // Likewise for today's medications (older iPhone apps don't have it).
        bridge?.getCharacteristic(BleSpec.Bridge.MEDICATIONS)?.let { enqueueSubscribe(g, it) }
        bridge?.getCharacteristic(BleSpec.Bridge.HEALTH_ACK)?.let { ack ->
            health.onLinkDown() // new link: forget any batch that was in flight
            enqueueSubscribe(g, ack)
            queue.enqueue("health ready") {
                health.onReady()
                false
            }
        }
        g.getService(BleSpec.Cts.SERVICE)?.getCharacteristic(BleSpec.Cts.CURRENT_TIME)?.let { enqueueRead(g, it) }

        if (ancsService != null) {
            // iOS resends everything still on the iPhone, flagged pre-existing; start clean.
            mirror.clearAll()
            // Data Source first, so no attribute response can arrive before we listen.
            ancsService.getCharacteristic(BleSpec.Ancs.DATA_SOURCE)?.let { enqueueSubscribe(g, it) }
            ancsService.getCharacteristic(BleSpec.Ancs.NOTIFICATION_SOURCE)?.let { enqueueSubscribe(g, it) }
        }

        val amsService = g.getService(BleSpec.Ams.SERVICE)
        val remoteCommand = amsService?.getCharacteristic(BleSpec.Ams.REMOTE_COMMAND)
        val entityUpdate = amsService?.getCharacteristic(BleSpec.Ams.ENTITY_UPDATE)
        if (remoteCommand != null && entityUpdate != null) {
            // Keep what we know: on the same link iOS treats us as already registered and only
            // sends changes, so clearing here would leave the song blank. Link down clears it.
            enqueueSubscribe(g, remoteCommand)
            enqueueSubscribe(g, entityUpdate)
            AmsClient.registrations.forEach { reg ->
                enqueueWrite(g, entityUpdate, reg, "AMS register") { status -> BridgeState.log("Now playing setup failed ($status)") }
            }
            queue.enqueue("AMS ready") {
                AmsClient.onSubscribed()
                false // nothing to wait for
            }
        }
        // Setup done: keep the idle link cheap. Health uploads speed it up again while they run.
        queue.enqueue("setup done") {
            needFastLink("setup", false)
            false
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            main.post {
                if (g != gatt) return@post
                if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                    BridgeState.log("Link up")
                    onLinkUp(g)
                } else {
                    BridgeState.log("Link down (status $status)")
                    g.close()
                    gatt = null
                    resetLinkState()
                    BridgeState.update { it.copy(bridgeAppReachable = false) }
                    scheduleReconnect()
                }
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            main.post {
                if (g != gatt) return@post
                BridgeState.log("MTU $mtu")
                if (!servicesRequested && g.device.bondState == BluetoothDevice.BOND_BONDED) {
                    servicesRequested = true
                    refreshCache(g)
                    g.discoverServices()
                }
            }
        }

        /** iOS signals this when the iOS app starts or stops (its service appears or disappears). */
        override fun onServiceChanged(g: BluetoothGatt) {
            main.post {
                if (g != gatt) return@post
                BridgeState.log("iPhone services changed; rediscovering")
                // Don't let the MTU callback start a second discovery on top of this one: refreshing
                // the cache while a read is in flight loses its answer, and Android then refuses
                // every later read/write on this link.
                servicesRequested = true
                queue.clear()
                // Discovery on the power-saving link takes ~30 s; speed it up (setup slows it down again).
                fastReasons += "setup"
                fastLink = g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_BALANCED)
                refreshCache(g)
                g.discoverServices()
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            main.post {
                if (g != gatt) return@post
                setUpServices(g)
            }
        }

        override fun onCharacteristicRead(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int,
        ) {
            main.post {
                if (g != gatt) return@post
                if (status == BluetoothGatt.GATT_SUCCESS && value.isNotEmpty()) {
                    when (characteristic.uuid) {
                        BleSpec.Bridge.VERSION -> {
                            val version = value[0].toInt() and 0xFF
                            BridgeState.update { it.copy(protocolVersion = version) }
                            BridgeState.log("iPhone protocol v$version")
                        }
                        BleSpec.Bridge.PHONE_BATTERY -> onPhoneBattery(value)
                        BleSpec.Cts.CURRENT_TIME -> onIphoneTime(value)
                    }
                }
                queue.done(status)
            }
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            main.post {
                if (g != gatt) return@post
                queue.done(status)
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            main.post {
                if (g != gatt) return@post
                val what = nameOf(descriptor.characteristic.uuid)
                BridgeState.log(if (status == BluetoothGatt.GATT_SUCCESS) "Subscribed: $what" else "Subscribe $what failed ($status)")
                queue.done(status)
            }
        }

        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            main.post {
                if (g != gatt || value.isEmpty()) return@post
                when (characteristic.uuid) {
                    // When notifications are off, ignore new ones (no attribute fetches either).
                    BleSpec.Ancs.NOTIFICATION_SOURCE -> if (settings.current.notifications) ancs.onNotificationSource(value)
                    BleSpec.Ancs.DATA_SOURCE -> ancs.onDataSource(value)
                    BleSpec.Bridge.COMMAND -> handleCommand(value)
                    BleSpec.Ams.REMOTE_COMMAND -> AmsClient.onRemoteCommand(value)
                    BleSpec.Ams.ENTITY_UPDATE -> AmsClient.onEntityUpdate(value)
                    BleSpec.Bridge.PHONE_BATTERY -> onPhoneBattery(value)
                    BleSpec.Bridge.HEALTH_ACK -> health.onAck(value)
                    BleSpec.Bridge.CALENDAR -> calendar.onPiece(value)?.let { BridgeState.log("← calendar: $it events") }
                    BleSpec.Bridge.MEDICATIONS -> meds.onPiece(value)?.let { BridgeState.log("← medications: $it") }
                }
            }
        }
    }

    // MARK: GATT operations (all through the queue)

    /**
     * Setup couldn't reach the iOS app's service (for example Android refuses every request after a
     * lost reply). Drop the link; the normal reconnect sets everything up from scratch.
     */
    private var lastSetupRetry = -60_000L

    private fun setupFailed(g: BluetoothGatt, what: String) {
        if (g != gatt) return
        // At most once a minute, so a lasting problem (like a broken pairing) can't loop.
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastSetupRetry < 60_000L) {
            BridgeState.log("Setup failed again: $what")
            return
        }
        lastSetupRetry = now
        BridgeState.log("Setup failed: $what; reconnecting")
        queue.clear()
        g.disconnect()
    }

    private fun enqueueRead(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) =
        queue.enqueue("read ${nameOf(characteristic.uuid)}") { g == gatt && g.readCharacteristic(characteristic) }

    private fun enqueueSubscribe(
        g: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        onFailed: ((Int) -> Unit)? = null,
    ) = queue.enqueue("subscribe ${nameOf(characteristic.uuid)}", onFailed) {
            val cccd = characteristic.getDescriptor(BleSpec.CCCD)
            g == gatt && cccd != null &&
                g.setCharacteristicNotification(characteristic, true) &&
                g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothStatusCodes.SUCCESS
        }

    private fun enqueueWrite(
        g: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray,
        name: String,
        onFailed: ((Int) -> Unit)? = null,
    ) = queue.enqueue(name, onFailed) {
        g == gatt && g.writeCharacteristic(characteristic, value, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) ==
            BluetoothStatusCodes.SUCCESS
    }

    private fun writeControlPoint(bytes: ByteArray, onFailed: (Int) -> Unit) {
        val g = gatt
        val controlPoint = g?.getService(BleSpec.Ancs.SERVICE)?.getCharacteristic(BleSpec.Ancs.CONTROL_POINT)
        if (g == null || controlPoint == null) {
            onFailed(-1)
            return
        }
        enqueueWrite(g, controlPoint, bytes, "ANCS control point", onFailed)
    }

    /**
     * Bluetooth connection speed. BALANCED (≈30–50 ms between radio events) for bulk transfers;
     * LOW_POWER (≈100–125 ms, the iPhone may skip 2) otherwise. Notifications and media still
     * arrive in well under a second, and the radio wakes about a third as often.
     */
    private fun needFastLink(reason: String, needed: Boolean) {
        if (needed) fastReasons += reason else fastReasons -= reason
        val want = fastReasons.isNotEmpty()
        if (want == fastLink) return
        fastLink = want
        val g = gatt ?: return
        // Runs in the GATT queue: a read/write started during the parameter change can be refused.
        queue.enqueue("link ${if (want) "balanced" else "low power"}") {
            val started = g == gatt && g.requestConnectionPriority(
                if (want) BluetoothGatt.CONNECTION_PRIORITY_BALANCED else BluetoothGatt.CONNECTION_PRIORITY_LOW_POWER,
            )
            if (started) {
                android.util.Log.d("WatchBridge", "Link: ${if (want) "balanced" else "low power"}")
                main.postDelayed({ queue.done() }, LINK_CHANGE_MS)
            }
            started
        }
    }

    private fun writeHealthUpload(bytes: ByteArray, onFailed: (Int) -> Unit): Boolean {
        val g = gatt
        val upload = g?.getService(BleSpec.Bridge.SERVICE)?.getCharacteristic(BleSpec.Bridge.HEALTH_UPLOAD)
        if (g == null || upload == null) return false
        enqueueWrite(g, upload, bytes, "health upload", onFailed)
        return true
    }

    /** Applies whatever changed since the last time (the UI sends ACTION_SETTINGS_CHANGED after each change). */
    private fun applySettings() {
        val old = applied
        val new = settings.current
        applied = new
        if (old.notifications != new.notifications) {
            if (!new.notifications) mirror.clearAll()
            BridgeState.log(if (new.notifications) "Notifications on" else "Notifications off")
        }
        if (old.health != new.health) {
            if (new.health) {
                registerHealth()
                health.sync()
            } else {
                scope.launch {
                    runCatching { PassiveHealth.unregister(this@BridgeService) }
                    BridgeState.log("Health: stopped collecting")
                }
            }
        }
        if (old.weather != new.weather || old.unit != new.unit) {
            if (new.weather) {
                WeatherWorker.schedule(this)
                WeatherWorker.refreshNow(this)
            } else {
                WeatherWorker.cancel(this)
            }
        }
        if (old.lowPowerLink != new.lowPowerLink) needFastLink("user", !new.lowPowerLink)
        if (old.albumArt && !new.albumArt) com.karanysingh.watchbridge.ams.CoverArt.clear(this)
    }

    private fun registerHealth() {
        if (!PassiveHealth.hasPermissions(this)) {
            BridgeState.log("Health: permission needed")
            return
        }
        scope.launch {
            runCatching { PassiveHealth.register(this@BridgeService) }
                .onSuccess { types -> BridgeState.log("Health: collecting ${types.joinToString { it.label }}") }
                .onFailure { BridgeState.log("Health setup failed: ${it.message}") }
        }
    }

    private fun sendMediaCommand(command: AmsClient.Command) {
        val g = gatt
        val remote = g?.getService(BleSpec.Ams.SERVICE)?.getCharacteristic(BleSpec.Ams.REMOTE_COMMAND)
        if (g == null || remote == null) {
            BridgeState.log("Media: iPhone not connected")
            return
        }
        enqueueWrite(g, remote, byteArrayOf(command.id), "AMS ${command.name}") { status ->
            BridgeState.log("Media ${command.name} failed (status $status)")
        }
    }

    /**
     * Android caches a paired device's services. The iOS app's service changes between app
     * versions, so drop the cache (hidden API, works on Wear OS 4) before discovering.
     */
    private fun refreshCache(g: BluetoothGatt) {
        runCatching { g.javaClass.getMethod("refresh").invoke(g) }
            .onFailure { android.util.Log.w("WatchBridge", "GATT cache refresh unavailable", it) }
    }

    private fun bridgeCommand(g: BluetoothGatt): BluetoothGattCharacteristic? =
        g.getService(BleSpec.Bridge.SERVICE)?.getCharacteristic(BleSpec.Bridge.COMMAND)

    // MARK: ANCS → watch notifications

    private val ancsListener = object : AncsClient.Listener {
        override fun onNotification(notification: IosNotification, appName: String) {
            // Our own iOS app's find-my-phone alert would just echo back to the watch.
            if (notification.appId == IOS_APP_ID && notification.title.startsWith("Your watch is looking")) return
            val shown = mirror.show(notification, appName)
            if (!notification.isPreExisting) {
                val what = if (shown) "" else " (muted)"
                BridgeState.log("🔔 $appName: ${notification.title.ifBlank { notification.message }.take(40)}$what")
            }
            BridgeState.update { it.copy(notificationsReceived = it.notificationsReceived + 1) }
        }

        override fun onRemoved(uid: Int) = mirror.remove(uid)

        override fun log(message: String) = BridgeState.log(message)
    }

    // MARK: bridge commands

    private fun handleCommand(value: ByteArray) {
        when (value[0]) {
            BleSpec.Opcode.PING -> {
                BridgeState.log("← PING, replying PONG")
                gatt?.let { g -> bridgeCommand(g)?.let { enqueueWrite(g, it, byteArrayOf(BleSpec.Opcode.PONG), "pong") } }
            }
            BleSpec.Opcode.PONG -> {
                val sent = pingSentAt
                pingSentAt = null
                if (sent != null) {
                    val ms = SystemClock.elapsedRealtime() - sent
                    BridgeState.update { it.copy(lastPingMs = ms) }
                    BridgeState.log("← PONG in $ms ms")
                }
            }
            BleSpec.Opcode.FIND_WATCH_START -> {
                BridgeState.log("← iPhone is looking for this watch")
                finder.start()
                BridgeState.update { it.copy(watchRinging = true) }
            }
            BleSpec.Opcode.FIND_WATCH_STOP -> {
                BridgeState.log("← iPhone stopped looking")
                stopRinging()
            }
            BleSpec.Opcode.FIND_PHONE_STOP -> {
                BridgeState.log("← iPhone sound stopped on the iPhone")
                BridgeState.update { it.copy(findingPhone = false) }
            }
            else -> BridgeState.log("← opcode 0x%02x (later phase)".format(value[0]))
        }
    }

    private fun ping() {
        val g = gatt ?: return
        queue.enqueue("ping") { sendPing(g) }
    }

    /** Runs inside the queue; returns whether the write started. */
    private fun sendPing(g: BluetoothGatt): Boolean {
        val command = bridgeCommand(g) ?: return false
        val started = g == gatt && g.writeCharacteristic(
            command, byteArrayOf(BleSpec.Opcode.PING), BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT,
        ) == BluetoothStatusCodes.SUCCESS
        if (started) {
            pingSentAt = SystemClock.elapsedRealtime()
            BridgeState.log("→ PING")
        }
        return started
    }

    private fun toggleFindPhone() {
        val start = !BridgeState.state.value.findingPhone
        val opcode = if (start) BleSpec.Opcode.FIND_PHONE_START else BleSpec.Opcode.FIND_PHONE_STOP
        if (sendCommand(opcode, if (start) "find phone" else "stop find phone")) {
            BridgeState.update { it.copy(findingPhone = start) }
            BridgeState.log(if (start) "→ ring the iPhone" else "→ stop ringing the iPhone")
        }
    }

    private fun stopRinging() {
        finder.stop()
        BridgeState.update { it.copy(watchRinging = false) }
    }

    /** Queues a bridge command; false if the iOS app isn't reachable. */
    private fun sendCommand(opcode: Byte, name: String): Boolean {
        val g = gatt
        val command = g?.let(::bridgeCommand)
        if (g == null || command == null) {
            BridgeState.log("Open Watch Bridge on the iPhone first")
            return false
        }
        enqueueWrite(g, command, byteArrayOf(opcode), name)
        return true
    }

    private fun onPhoneBattery(value: ByteArray) {
        val percent = value[0].toInt() and 0xFF
        val charging = value.size > 1 && (value[1].toInt() and 1) != 0
        if (percent > 100) return // unknown
        BridgeState.update { it.copy(phoneBatteryPercent = percent, phoneCharging = charging) }
    }

    /**
     * Current Time Service: year (u16 LE), month, day, hours, minutes, seconds, … in the iPhone's
     * local time. Apps can't set the watch clock (it syncs itself over Wi-Fi), so we only report drift.
     */
    private fun onIphoneTime(value: ByteArray) {
        if (value.size < 7) return
        val phone = Calendar.getInstance().apply {
            clear()
            set(
                (value[0].toInt() and 0xFF) or ((value[1].toInt() and 0xFF) shl 8),
                (value[2].toInt() and 0xFF) - 1,
                value[3].toInt() and 0xFF,
                value[4].toInt() and 0xFF,
                value[5].toInt() and 0xFF,
                value[6].toInt() and 0xFF,
            )
        }
        val offset = (System.currentTimeMillis() - phone.timeInMillis) / 1000
        BridgeState.update { it.copy(clockOffsetSec = offset) }
        BridgeState.log(
            if (kotlin.math.abs(offset) <= 2) "Clock matches iPhone" else "Clock differs from iPhone by ${offset}s (check time zone / Wi-Fi time)",
        )
    }

    private fun requestTestNotification() {
        val g = gatt
        val command = g?.let(::bridgeCommand)
        if (g == null || command == null) {
            BridgeState.log("Open Watch Bridge on the iPhone first")
            return
        }
        enqueueWrite(g, command, byteArrayOf(BleSpec.Opcode.TEST_NOTIFICATION), "test notification")
        BridgeState.log("→ asked iPhone for a test notification")
    }

    // MARK: state

    private fun markConnected() {
        reconnectAttempt = 0
        setPhase(Phase.CONNECTED)
    }

    private fun rememberIphone(device: BluetoothDevice) {
        if (device.bondState != BluetoothDevice.BOND_BONDED) return
        // device.name is the iOS app's advertised name ("WatchBridge", cut short), not the phone's.
        val name = "iPhone"
        prefs.edit().putString(KEY_ADDRESS, device.address).putString(KEY_NAME, name).apply()
        BridgeState.update { it.copy(iphoneName = name, iphoneAddress = device.address) }
    }

    private fun forget() {
        stopScan()
        // Drop the watch's side of the pairing too, so the next Connect pairs from scratch.
        val address = prefs.getString(KEY_ADDRESS, null)
        adapter?.bondedDevices.orEmpty().firstOrNull { it.address == address }?.let { device ->
            val removed = runCatching { device.javaClass.getMethod("removeBond").invoke(device) as Boolean }
                .getOrDefault(false)
            BridgeState.log(if (removed) "Removed pairing on the watch" else "Remove the iPhone in Settings → Connections → Bluetooth")
        }
        resetLinkState()
        gatt?.disconnect()
        gatt?.close()
        gatt = null
        mirror.clearAll()
        prefs.edit().clear().apply()
        BridgeState.update { BridgeState.Snapshot(log = it.log) }
        BridgeState.log("Forgot iPhone. Tap Connect to pair again.")
        setPhase(Phase.IDLE)
    }

    // MARK: system events

    private val systemReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    val device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    val bond = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR)
                    val g = gatt ?: return
                    if (device?.address != g.device.address) return
                    when (bond) {
                        BluetoothDevice.BOND_BONDED -> {
                            BridgeState.log("Paired")
                            g.requestMtu(MTU)
                        }
                        BluetoothDevice.BOND_NONE -> {
                            BridgeState.log("Pairing declined or failed")
                            g.disconnect()
                        }
                    }
                }
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
                        BluetoothAdapter.STATE_OFF -> {
                            stopScan()
                            resetLinkState()
                            gatt?.close()
                            gatt = null
                            setPhase(Phase.BLUETOOTH_OFF)
                        }
                        BluetoothAdapter.STATE_ON -> begin()
                    }
                }
            }
        }
    }

    // MARK: helpers

    private fun nameOf(uuid: UUID): String = when (uuid) {
        BleSpec.Ancs.NOTIFICATION_SOURCE -> "ANCS notifications"
        BleSpec.Ancs.DATA_SOURCE -> "ANCS data"
        BleSpec.Ancs.CONTROL_POINT -> "ANCS control"
        BleSpec.Bridge.VERSION -> "Version"
        BleSpec.Bridge.COMMAND -> "Command"
        BleSpec.Ams.REMOTE_COMMAND -> "AMS commands"
        BleSpec.Ams.ENTITY_UPDATE -> "AMS now playing"
        BleSpec.Bridge.PHONE_BATTERY -> "iPhone battery"
        BleSpec.Bridge.HEALTH_UPLOAD -> "Health upload"
        BleSpec.Bridge.HEALTH_ACK -> "Health ack"
        BleSpec.Bridge.CALENDAR -> "Calendar"
        BleSpec.Bridge.MEDICATIONS -> "Medications"
        BleSpec.Cts.CURRENT_TIME -> "iPhone time"
        else -> uuid.toString().take(8)
    }

    private fun hasPermissions(): Boolean = listOf(
        Manifest.permission.BLUETOOTH_SCAN,
        Manifest.permission.BLUETOOTH_CONNECT,
    ).all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }

    private fun setPhase(phase: Phase) {
        BridgeState.setPhase(phase)
        getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, buildNotification(phase.label))
    }

    private fun createChannel() {
        val channel = NotificationChannel(CHANNEL_ID, "iPhone connection", NotificationManager.IMPORTANCE_MIN)
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("Watch Bridge")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            // Its own group: otherwise Android bundles it with the mirrored iPhone notifications,
            // the bundle becomes "ongoing", and Clear all skips all of them.
            .setGroup("bridge_status")
            .build()
    }
}
