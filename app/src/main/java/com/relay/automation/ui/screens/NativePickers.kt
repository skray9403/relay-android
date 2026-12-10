package com.relay.automation.ui.screens

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.relay.automation.backend.DiscoveredTaskerPlugin
import com.relay.automation.backend.TaskerPluginHost
import java.net.Inet4Address

data class InstalledAppInfo(val label: String, val packageName: String)

fun queryInstalledApps(context: Context): List<InstalledAppInfo> {
    val pm = context.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(intent, 0)
        .map { InstalledAppInfo(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
        .distinctBy { it.packageName }
        .sortedBy { it.label.lowercase() }
}

@SuppressLint("MissingPermission")
fun queryPairedBluetoothNames(context: Context): List<String> {
    return runCatching {
        val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        bm?.adapter?.bondedDevices?.mapNotNull { it.name }?.distinct()?.sorted().orEmpty()
    }.getOrDefault(emptyList())
}

@Suppress("DEPRECATION")
fun readCurrentWifiSsid(context: Context): String? {
    return runCatching {
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val ssid = wm?.connectionInfo?.ssid?.trim('"').orEmpty()
        if (ssid.isBlank() || ssid == "<unknown ssid>") null else ssid
    }.getOrNull()
}

@SuppressLint("MissingPermission")
fun readLastKnownLocation(context: Context): Pair<Double, Double>? {
    return runCatching {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
        val loc = providers.firstNotNullOfOrNull { p -> runCatching { lm.getLastKnownLocation(p) }.getOrNull() }
        loc?.let { it.latitude to it.longitude }
    }.getOrNull()
}

fun readLocalWifiIp(context: Context): String {
    return runCatching {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val props = cm?.getLinkProperties(cm.activeNetwork)
        props?.linkAddresses
            ?.map { it.address }
            ?.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }
            ?.hostAddress ?: "127.0.0.1"
    }.getOrDefault("127.0.0.1")
}

@Composable
fun AppPickerDialog(
    onDismiss: () -> Unit,
    onSelect: (InstalledAppInfo) -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val apps = remember { queryInstalledApps(context) }
    var query by remember { mutableStateOf("") }
    val filtered = remember(query, apps) {
        if (query.isBlank()) apps
        else apps.filter {
            it.label.contains(query, ignoreCase = true) ||
                it.packageName.contains(query, ignoreCase = true)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Pick Installed App") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Search apps...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                LazyColumn(
                    modifier = Modifier.heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(filtered, key = { it.packageName }, contentType = { "app_row" }) { app ->
                        FilledTonalButton(
                            onClick = { onSelect(app) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Text(app.label, style = MaterialTheme.typography.bodyMedium)
                                Text(app.packageName, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

@Composable
fun BluetoothPickerDialog(
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val devices = remember { queryPairedBluetoothNames(context) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Pick Paired Bluetooth Device") },
        text = {
            if (devices.isEmpty()) {
                Text("No paired Bluetooth devices found (check Bluetooth & Connect permission).")
            } else {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 300.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(devices, key = { it }, contentType = { "bt_row" }) { name ->
                        FilledTonalButton(
                            onClick = { onSelect(name) },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(name) }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

@Composable
fun TaskerPluginPickerDialog(
    onDismiss: () -> Unit,
    onSelect: (DiscoveredTaskerPlugin) -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val plugins = remember { TaskerPluginHost.discoverPlugins(context) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Pick Tasker / Locale Plugin") },
        text = {
            if (plugins.isEmpty()) {
                Text("No Tasker/Locale plugins discovered on this device.")
            } else {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 300.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(plugins, key = { "${it.packageName}/${it.activityClass}" }, contentType = { "plugin_row" }) { p ->
                        FilledTonalButton(
                            onClick = { onSelect(p) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Text(p.label, style = MaterialTheme.typography.bodyMedium)
                                Text(p.packageName, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}
