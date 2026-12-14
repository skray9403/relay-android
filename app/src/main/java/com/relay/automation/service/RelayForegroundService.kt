package com.relay.automation.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.app.UiModeManager
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.relay.automation.R
import com.relay.automation.RelayApplication
import com.relay.automation.model.TriggerSpec
import com.relay.automation.model.TypedValue
import com.relay.automation.model.Workflow
import com.relay.automation.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.ConcurrentHashMap

/**
 * Demand-driven automation foreground service.
 * Registers ONLY the system receivers, network callbacks, and loopback webhook server
 * actually required by currently enabled workflows, and stops itself when zero live
 * triggers are active.
 */
class RelayForegroundService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lastTriggerMap = ConcurrentHashMap<String, Long>()
    private val batteryArmedMap = ConcurrentHashMap<String, Boolean>()

    private var systemReceiverRegistered = false
    private var registeredSystemActions: Set<String> = emptySet()
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var customIntentReceiver: BroadcastReceiver? = null
    private var registeredCustomActions: Set<String> = emptySet()
    private val webhookServer by lazy { WebhookServer(scope) }
    private var webhookRunning = false
    private var smart5gController: Smart5gController? = null
    private var smart5gWorkflowId: String? = null

    private val systemReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_POWER_CONNECTED -> dispatchCharging(true)
                Intent.ACTION_POWER_DISCONNECTED -> dispatchCharging(false)
                Intent.ACTION_SCREEN_ON -> {
                    smart5gController?.onScreenEvent(true)
                    dispatchScreenEvent("SCREEN_ON")
                }
                Intent.ACTION_SCREEN_OFF -> {
                    smart5gController?.onScreenEvent(false)
                    dispatchScreenEvent("SCREEN_OFF")
                }
                Intent.ACTION_USER_PRESENT -> dispatchScreenEvent("USER_PRESENT")
                Intent.ACTION_BATTERY_CHANGED -> {
                    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                    if (level >= 0 && scale > 0) dispatchBattery((level * 100) / scale)
                }
                BluetoothDevice.ACTION_ACL_CONNECTED -> {
                    val dev = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    dispatchBluetooth(safeBluetoothName(context, dev), true)
                }
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                    val dev = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    dispatchBluetooth(safeBluetoothName(context, dev), false)
                }
                PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> {
                    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                    dispatchPowerSaving(pm?.isPowerSaveMode == true)
                }
                NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED -> {
                    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    val dndOn = (nm?.currentInterruptionFilter ?: NotificationManager.INTERRUPTION_FILTER_ALL) != NotificationManager.INTERRUPTION_FILTER_ALL
                    dispatchDnd(dndOn)
                }
                UiModeManager.ACTION_ENTER_CAR_MODE -> dispatchAndroidAuto(true)
                UiModeManager.ACTION_EXIT_CAR_MODE -> dispatchAndroidAuto(false)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        startAsForeground("Starting demand-driven engine")
        observeActiveWorkflows()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val current = RelayApplication.instance.repository.workflows.value
        if (!needsLiveForegroundService(current)) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        unregisterSystemReceiver()
        unregisterCustomIntentReceiver()
        unregisterWifiCallback()
        smart5gController?.stop()
        smart5gController = null
        smart5gWorkflowId = null
        if (webhookRunning) {
            webhookServer.stop()
            webhookRunning = false
        }
        scope.cancel()
    }

    private fun startAsForeground(statusText: String) {
        val channelId = "relay_engine_service"
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(channelId, "Relay Automation Engine", NotificationManager.IMPORTANCE_MIN)
        )
        val openPi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notif = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.drawable.ic_stat_relay)
            .setContentTitle("Relay Automation Engine")
            .setContentText(statusText)
            .setOngoing(true)
            .setContentIntent(openPi)
            .build()
        ServiceCompat.startForeground(
            this,
            1001,
            notif,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else 0
        )
    }

    private fun observeActiveWorkflows() {
        scope.launch {
            RelayApplication.instance.repository.workflows.collectLatest { workflows ->
                if (!needsLiveForegroundService(workflows)) {
                    stopSelf()
                    return@collectLatest
                }
                reconcileListeners(workflows)
            }
        }
    }

    @Synchronized
    private fun reconcileListeners(workflows: List<Workflow>) {
        val activeTriggers = workflows.filter { it.enabled }.flatMap { it.triggers }

        // 1. Register ONLY the system broadcast actions required by enabled rules
        val neededSystemActions = buildSet {
            if (activeTriggers.any { it is TriggerSpec.ChargingState }) {
                add(Intent.ACTION_POWER_CONNECTED)
                add(Intent.ACTION_POWER_DISCONNECTED)
            }
            if (activeTriggers.any { it is TriggerSpec.BatteryLevel }) {
                add(Intent.ACTION_BATTERY_CHANGED)
            }
            if (activeTriggers.any { it is TriggerSpec.ScreenEvent || it is TriggerSpec.Smart5gBoost }) {
                add(Intent.ACTION_SCREEN_ON)
                add(Intent.ACTION_SCREEN_OFF)
                add(Intent.ACTION_USER_PRESENT)
            }
            if (activeTriggers.any { it is TriggerSpec.BluetoothDevice }) {
                add(BluetoothDevice.ACTION_ACL_CONNECTED)
                add(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            }
            if (activeTriggers.any { it is TriggerSpec.PowerSavingState }) {
                add(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            }
            if (activeTriggers.any { it is TriggerSpec.DndState }) {
                add(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
            }
            if (activeTriggers.any { it is TriggerSpec.AndroidAutoState }) {
                add(UiModeManager.ACTION_ENTER_CAR_MODE)
                add(UiModeManager.ACTION_EXIT_CAR_MODE)
            }
        }
        if (neededSystemActions != registeredSystemActions) {
            unregisterSystemReceiver()
            if (neededSystemActions.isNotEmpty()) {
                val filter = IntentFilter().apply { neededSystemActions.forEach { addAction(it) } }
                ContextCompat.registerReceiver(this, systemReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
                systemReceiverRegistered = true
            }
            registeredSystemActions = neededSystemActions
        }

        // 2. Wi-Fi NetworkCallback only when an enabled WifiState rule exists
        val needsWifi = activeTriggers.any { it is TriggerSpec.WifiState || it is TriggerSpec.Smart5gBoost }
        if (needsWifi && networkCallback == null) {
            registerWifiCallback()
        } else if (!needsWifi && networkCallback != null) {
            unregisterWifiCallback()
        }

        // 3. Loopback WebhookServer only when an enabled Webhook rule exists
        val needsWebhook = activeTriggers.any { it is TriggerSpec.Webhook }
        if (needsWebhook && !webhookRunning) {
            webhookServer.start()
            webhookRunning = true
        } else if (!needsWebhook && webhookRunning) {
            webhookServer.stop()
            webhookRunning = false
        }

        // 4. Custom IntentReceived dynamic receiver
        val customActions = activeTriggers
            .filterIsInstance<TriggerSpec.IntentReceived>()
            .map { it.actionName.trim() }
            .filter { it.isNotBlank() }
            .toSet()
        if (customActions != registeredCustomActions) {
            updateCustomIntentReceiver(customActions)
        }

        // 5. Unified Smart 5G Boost & Stall-Healer state machine
        val activeSmart5g = Smart5gController.findActiveSpec(workflows)
        if (activeSmart5g == null) {
            smart5gController?.stop()
            smart5gController = null
            smart5gWorkflowId = null
        } else {
            val (wf, trig) = activeSmart5g
            val cfg = Smart5gConfig.fromTrigger(trig)
            if (smart5gController == null || smart5gWorkflowId != wf.id) {
                smart5gController?.stop()
                smart5gWorkflowId = wf.id
                smart5gController = Smart5gController(applicationContext, wf.id, wf.name, cfg).also {
                    it.start()
                }
            } else {
                smart5gController?.updateConfig(cfg)
            }
        }

        val liveCount = activeTriggers.count { isLiveTrigger(it) }
        startAsForeground("Monitoring $liveCount active trigger(s)")
    }

    private fun unregisterSystemReceiver() {
        if (systemReceiverRegistered) {
            runCatching { unregisterReceiver(systemReceiver) }
            systemReceiverRegistered = false
        }
        registeredSystemActions = emptySet()
    }

    private fun unregisterCustomIntentReceiver() {
        customIntentReceiver?.let { runCatching { unregisterReceiver(it) } }
        customIntentReceiver = null
        registeredCustomActions = emptySet()
    }

    private fun updateCustomIntentReceiver(actions: Set<String>) {
        unregisterCustomIntentReceiver()
        registeredCustomActions = actions
        if (actions.isEmpty()) return

        val filter = IntentFilter().apply { actions.forEach { addAction(it) } }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val action = intent.action ?: return
                if (!debounce("intent_$action", 500L)) return
                val extrasJson = buildJsonObject {
                    put("action", action)
                    val bundle = intent.extras
                    if (bundle != null) {
                        put("extras", buildJsonObject {
                            for (key in bundle.keySet()) {
                                @Suppress("DEPRECATION")
                                val value = bundle.get(key)
                                put(key, value?.toString().orEmpty())
                            }
                        })
                    }
                }.toString()
                val app = RelayApplication.instance
                app.repository.workflows.value.filter { it.enabled }.forEach { wf ->
                    val matched = wf.triggers.filterIsInstance<TriggerSpec.IntentReceived>()
                        .any { it.actionName.trim() == action }
                    if (matched) {
                        scope.launch {
                            app.runner.run(
                                wf,
                                "Intent: $action",
                                TypedValue.Json(extrasJson),
                                isUntrustedExternal = true
                            )
                        }
                    }
                }
            }
        }
        runCatching {
            ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
            customIntentReceiver = receiver
        }
    }

    private fun registerWifiCallback() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val req = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                smart5gController?.onWifiStateChanged(true)
                dispatchWifi(true)
            }
            override fun onLost(network: Network) {
                smart5gController?.onWifiStateChanged(false)
                dispatchWifi(false)
            }
        }
        networkCallback = cb
        runCatching { cm.registerNetworkCallback(req, cb) }
    }

    private fun unregisterWifiCallback() {
        networkCallback?.let { cb ->
            runCatching {
                val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                cm.unregisterNetworkCallback(cb)
            }
        }
        networkCallback = null
    }

    private fun debounce(key: String, windowMs: Long = 3500L): Boolean {
        val now = System.currentTimeMillis()
        val prev = lastTriggerMap[key] ?: 0L
        if (now - prev < windowMs) return false
        lastTriggerMap[key] = now
        return true
    }

    private fun dispatchScreenEvent(event: String) {
        if (!debounce("screen_$event", 1200L)) return
        val app = RelayApplication.instance
        app.repository.workflows.value.filter { it.enabled }.forEach { wf ->
            wf.triggers.filterIsInstance<TriggerSpec.ScreenEvent>().forEach { trig ->
                if (trig.event.equals(event, ignoreCase = true)) {
                    scope.launch { app.runner.run(wf, trig.summary, TypedValue.Text(event)) }
                } else if (event == "SCREEN_OFF" && trig.event.equals("SCREEN_ON", ignoreCase = true) && wf.exitActions.isNotEmpty()) {
                    scope.launch { app.runner.run(wf, "Screen Off Exit", TypedValue.Text(event), isExitRun = true) }
                }
            }
        }
    }

    private fun dispatchWifi(connected: Boolean) {
        if (!debounce("wifi_$connected")) return
        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        @Suppress("DEPRECATION")
        val ssid = wm?.connectionInfo?.ssid?.trim('"').orEmpty()
        val app = RelayApplication.instance
        app.repository.workflows.value.filter { it.enabled }.forEach { wf ->
            wf.triggers.filterIsInstance<TriggerSpec.WifiState>().forEach { trig ->
                val matchesSsid = trig.ssidFilter.isBlank() || trig.ssidFilter.equals(ssid, ignoreCase = true)
                if (matchesSsid && trig.onConnect == connected) {
                    scope.launch { app.runner.run(wf, "Wi-Fi ${if (connected) "Connected" else "Disconnected"} ($ssid)", TypedValue.Text(ssid)) }
                } else if (matchesSsid && trig.onConnect && !connected && wf.exitActions.isNotEmpty()) {
                    scope.launch { app.runner.run(wf, "Wi-Fi Exit ($ssid)", TypedValue.Text(ssid), isExitRun = true) }
                }
            }
        }
    }

    private fun dispatchCharging(pluggedIn: Boolean) {
        if (!debounce("charging_$pluggedIn")) return
        val app = RelayApplication.instance
        app.repository.workflows.value.filter { it.enabled }.forEach { wf ->
            wf.triggers.filterIsInstance<TriggerSpec.ChargingState>().forEach { trig ->
                if (trig.pluggedIn == pluggedIn) {
                    scope.launch { app.runner.run(wf, if (pluggedIn) "Charger Connected" else "Charger Unplugged") }
                } else if (trig.pluggedIn && !pluggedIn && wf.exitActions.isNotEmpty()) {
                    scope.launch { app.runner.run(wf, "Charger Exit", isExitRun = true) }
                }
            }
        }
    }

    private fun dispatchBattery(percent: Int) {
        val app = RelayApplication.instance
        app.repository.workflows.value.filter { it.enabled }.forEach { wf ->
            wf.triggers.filterIsInstance<TriggerSpec.BatteryLevel>().forEach { trig ->
                val key = "bat_${wf.id}_${trig.id}"
                val armed = batteryArmedMap[key] ?: true
                val hysteresis = trig.hysteresisPercent.coerceIn(0, 20)
                val cooldownMs = trig.cooldownSeconds.coerceIn(5, 86_400) * 1000L
                val hit = if (trig.below) percent <= trig.thresholdPercent else percent >= trig.thresholdPercent
                val rearm = if (trig.below) percent >= trig.thresholdPercent + hysteresis else percent <= trig.thresholdPercent - hysteresis

                if (rearm && !armed) {
                    batteryArmedMap[key] = true
                } else if (hit && armed && debounce(key, cooldownMs)) {
                    batteryArmedMap[key] = false
                    scope.launch { app.runner.run(wf, "Battery $percent%", TypedValue.Number(percent.toDouble())) }
                }
            }
        }
    }

    private fun dispatchPowerSaving(enabled: Boolean) {
        if (!debounce("power_saving_$enabled", 1500L)) return
        val app = RelayApplication.instance
        app.repository.workflows.value.filter { it.enabled }.forEach { wf ->
            wf.triggers.filterIsInstance<TriggerSpec.PowerSavingState>().forEach { trig ->
                if (trig.enabled == enabled) {
                    scope.launch { app.runner.run(wf, if (enabled) "Battery Saver On" else "Battery Saver Off", TypedValue.Bool(enabled)) }
                } else if (trig.enabled && !enabled && wf.exitActions.isNotEmpty()) {
                    scope.launch { app.runner.run(wf, "Battery Saver Exit", TypedValue.Bool(false), isExitRun = true) }
                }
            }
        }
    }

    private fun dispatchDnd(enabled: Boolean) {
        if (!debounce("dnd_$enabled", 1500L)) return
        val app = RelayApplication.instance
        app.repository.workflows.value.filter { it.enabled }.forEach { wf ->
            wf.triggers.filterIsInstance<TriggerSpec.DndState>().forEach { trig ->
                if (trig.enabled == enabled) {
                    scope.launch { app.runner.run(wf, if (enabled) "DND Turned On" else "DND Turned Off", TypedValue.Bool(enabled)) }
                } else if (trig.enabled && !enabled && wf.exitActions.isNotEmpty()) {
                    scope.launch { app.runner.run(wf, "DND Exit", TypedValue.Bool(false), isExitRun = true) }
                }
            }
        }
    }

    private fun dispatchAndroidAuto(connected: Boolean) {
        if (!debounce("android_auto_$connected", 1500L)) return
        val app = RelayApplication.instance
        app.repository.workflows.value.filter { it.enabled }.forEach { wf ->
            wf.triggers.filterIsInstance<TriggerSpec.AndroidAutoState>().forEach { trig ->
                if (trig.connected == connected) {
                    scope.launch { app.runner.run(wf, if (connected) "Android Auto Connected" else "Android Auto Disconnected", TypedValue.Bool(connected)) }
                } else if (trig.connected && !connected && wf.exitActions.isNotEmpty()) {
                    scope.launch { app.runner.run(wf, "Android Auto Exit", TypedValue.Bool(false), isExitRun = true) }
                }
            }
        }
    }

    private fun safeBluetoothName(context: Context, device: BluetoothDevice?): String {
        if (device == null) return ""
        val canRead = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        if (!canRead) return ""
        return runCatching { device.name.orEmpty() }.getOrDefault("")
    }

    private fun dispatchBluetooth(name: String, connected: Boolean) {
        if (!debounce("bt_${name}_$connected")) return
        val app = RelayApplication.instance
        app.repository.workflows.value.filter { it.enabled }.forEach { wf ->
            wf.triggers.filterIsInstance<TriggerSpec.BluetoothDevice>().forEach { trig ->
                val match = trig.deviceNameFilter.isBlank() || name.contains(trig.deviceNameFilter, ignoreCase = true)
                if (match && trig.onConnect == connected) {
                    scope.launch { app.runner.run(wf, "Bluetooth ${if (connected) "Connected" else "Disconnected"} ($name)", TypedValue.Text(name)) }
                } else if (match && trig.onConnect && !connected && wf.exitActions.isNotEmpty()) {
                    scope.launch { app.runner.run(wf, "Bluetooth Exit ($name)", TypedValue.Text(name), isExitRun = true) }
                }
            }
        }
    }

    companion object {
        fun isLiveTrigger(trigger: TriggerSpec): Boolean = when (trigger) {
            is TriggerSpec.WifiState,
            is TriggerSpec.BluetoothDevice,
            is TriggerSpec.ChargingState,
            is TriggerSpec.BatteryLevel,
            is TriggerSpec.ScreenEvent,
            is TriggerSpec.IntentReceived,
            is TriggerSpec.Webhook,
            is TriggerSpec.PowerSavingState,
            is TriggerSpec.DndState,
            is TriggerSpec.AndroidAutoState,
            is TriggerSpec.Smart5gBoost -> true
            else -> false
        }

        fun needsLiveForegroundService(workflows: List<Workflow>): Boolean =
            workflows.any { wf -> wf.enabled && wf.triggers.any { isLiveTrigger(it) } }

        fun syncServiceState(context: Context, workflows: List<Workflow>) {
            val intent = Intent(context, RelayForegroundService::class.java)
            if (needsLiveForegroundService(workflows)) {
                runCatching { context.startForegroundService(intent) }
            } else {
                runCatching { context.stopService(intent) }
            }
        }

        fun startIfEnabled(context: Context) {
            val workflows = runCatching { RelayApplication.instance.repository.workflows.value }.getOrDefault(emptyList())
            syncServiceState(context, workflows)
        }
    }
}
