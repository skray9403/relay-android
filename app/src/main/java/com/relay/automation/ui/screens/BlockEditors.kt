package com.relay.automation.ui.screens

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.relay.automation.RelayApplication
import com.relay.automation.backend.TaskerPluginHost
import com.relay.automation.model.ActionBlock
import com.relay.automation.model.ConstraintSpec
import com.relay.automation.model.TriggerSpec

private val magicTokens = listOf("@prev", "%repeat_item", "%repeat_index", "%termux_stdout", "%termux_exit_code", "%battery", "%time", "%wifi_ssid", "%share_input", "%clipboard", "%lat", "%lon", "%address")

data class ActionCatalogEntry(
    val label: String,
    val category: String,
    val block: ActionBlock
)

fun actionCatalogEntries(): List<ActionCatalogEntry> = listOf(
    ActionCatalogEntry("If / else branch", "Flow", ActionBlock.IfBranch()),
    ActionCatalogEntry("Repeat loop", "Flow", ActionBlock.RepeatCount()),
    ActionCatalogEntry("Repeat with each item", "Flow", ActionBlock.RepeatEach()),
    ActionCatalogEntry("Run another rule", "Flow", ActionBlock.RunWorkflow()),
    ActionCatalogEntry("Set variable", "Flow", ActionBlock.SetVariable()),
    ActionCatalogEntry("Wait / delay", "Flow", ActionBlock.WaitDelay()),
    ActionCatalogEntry("Stop rule", "Flow", ActionBlock.StopWorkflow()),
    ActionCatalogEntry("Ask for input", "Flow", ActionBlock.AskInput()),
    ActionCatalogEntry("Choose from menu", "Flow", ActionBlock.ChooseMenu()),
    ActionCatalogEntry("Set ringer mode", "Device", ActionBlock.SetRingerMode(mode = "VIBRATE")),
    ActionCatalogEntry("Set Do Not Disturb", "Device", ActionBlock.SetDnd(mode = "PRIORITY")),
    ActionCatalogEntry("Set volume", "Device", ActionBlock.SetVolume(stream = "MEDIA", percent = 50)),
    ActionCatalogEntry("Turn on Battery Saver", "Device", ActionBlock.SetPowerSaving(enabled = true)),
    ActionCatalogEntry("Charging optimization mode", "Device", ActionBlock.SetChargingMode(mode = "ADAPTIVE")),
    ActionCatalogEntry("Toggle flashlight", "Device", ActionBlock.ToggleFlashlight(state = "TOGGLE")),
    ActionCatalogEntry("Media playback control", "Device", ActionBlock.MediaControl(command = "PLAY_PAUSE")),
    ActionCatalogEntry("Vibrate", "Device", ActionBlock.Vibrate(durationMs = 200L)),
    ActionCatalogEntry("Speak text aloud", "Device", ActionBlock.SpeakText()),
    ActionCatalogEntry("Get device details", "Device", ActionBlock.GetDeviceDetails()),
    ActionCatalogEntry("Set brightness", "Display", ActionBlock.SetBrightness(percent = 50)),
    ActionCatalogEntry("Adaptive brightness", "Display", ActionBlock.SetAutoBrightness(mode = "TOGGLE")),
    ActionCatalogEntry("Toggle dark theme", "Display", ActionBlock.SetDarkTheme(mode = "TOGGLE")),
    ActionCatalogEntry("Keep screen awake (Caffeinate)", "Display", ActionBlock.SetCaffeinate(enabled = true, durationMinutes = 30)),
    ActionCatalogEntry("Display effects (grayscale / dim)", "Display", ActionBlock.SetDeviceEffects(enabled = true, grayscale = true)),
    ActionCatalogEntry("System quick action (lock / screenshot / QR)", "System", ActionBlock.SystemQuickAction(action = "SCREEN_OFF")),
    ActionCatalogEntry("Toggle radio or system switch (Shizuku)", "System", ActionBlock.ShizukuToggleRadio(target = "MOBILE_DATA", enable = true)),
    ActionCatalogEntry("Write system setting (System / Secure / Global)", "System", ActionBlock.SetCustomSetting()),
    ActionCatalogEntry("Freeze or unfreeze apps", "System", ActionBlock.FreezeApps(mode = "FREEZE")),
    ActionCatalogEntry("Switch keyboard (IME)", "System", ActionBlock.SetKeyboard()),
    ActionCatalogEntry("Send broadcast intent", "System", ActionBlock.SendIntent()),
    ActionCatalogEntry("Shizuku shell command", "System", ActionBlock.ShizukuShell()),
    ActionCatalogEntry("Root shell command", "System", ActionBlock.RootShell()),
    ActionCatalogEntry("Run Termux command", "System", ActionBlock.TermuxCommand()),
    ActionCatalogEntry("Fire Tasker or Locale plugin", "System", ActionBlock.TaskerPlugin()),
    ActionCatalogEntry("Run Tasker task", "System", ActionBlock.RunTaskerTask()),
    ActionCatalogEntry("Trigger MacroDroid", "System", ActionBlock.MacroDroidTrigger()),
    ActionCatalogEntry("Open app", "Apps & UI", ActionBlock.LaunchApp()),
    ActionCatalogEntry("Launch app activity", "Apps & UI", ActionBlock.LaunchActivity()),
    ActionCatalogEntry("Open URL", "Apps & UI", ActionBlock.OpenUrl()),
    ActionCatalogEntry("Show notification", "Apps & UI", ActionBlock.ShowNotification()),
    ActionCatalogEntry("Show toast", "Apps & UI", ActionBlock.ShowToast()),
    ActionCatalogEntry("Quick Look preview", "Apps & UI", ActionBlock.QuickLook()),
    ActionCatalogEntry("Share output", "Apps & UI", ActionBlock.ShareOutput()),
    ActionCatalogEntry("Show floating overlay", "Apps & UI", ActionBlock.ShowOverlayScene()),
    ActionCatalogEntry("UI tap or click text", "Apps & UI", ActionBlock.UiTap()),
    ActionCatalogEntry("UI read screen text", "Apps & UI", ActionBlock.UiReadText()),
    ActionCatalogEntry("UI global action", "Apps & UI", ActionBlock.UiGlobalAction(action = "SCREENSHOT")),
    ActionCatalogEntry("Dismiss or reply to notification", "Apps & UI", ActionBlock.NotificationAction(dismiss = true)),
    ActionCatalogEntry("HTTP request", "Data & AI", ActionBlock.HttpRequest()),
    ActionCatalogEntry("Extract JSON value", "Data & AI", ActionBlock.JsonExtract()),
    ActionCatalogEntry("Transform text", "Data & AI", ActionBlock.TextTransform(operation = "UPPER")),
    ActionCatalogEntry("Calculate math", "Data & AI", ActionBlock.MathEval()),
    ActionCatalogEntry("Evaluate expression", "Data & AI", ActionBlock.EvalExpression()),
    ActionCatalogEntry("List operation (split / filter / sort)", "Data & AI", ActionBlock.ListOperation()),
    ActionCatalogEntry("Dictionary (create / get / set)", "Data & AI", ActionBlock.DictionaryOperation()),
    ActionCatalogEntry("Clipboard copy or read", "Data & AI", ActionBlock.ClipboardAction(write = true)),
    ActionCatalogEntry("AI prompt (Gemini / OpenAI / Ollama)", "Data & AI", ActionBlock.AiPrompt()),
    ActionCatalogEntry("Desktop bridge (Tailscale / LAN)", "Data & AI", ActionBlock.DesktopBridge()),
    ActionCatalogEntry("File read, write, or zip", "Files & PIM", ActionBlock.FileOperation()),
    ActionCatalogEntry("Image resize, crop, or convert", "Files & PIM", ActionBlock.ImageTransform()),
    ActionCatalogEntry("Make PDF", "Files & PIM", ActionBlock.MakePdf()),
    ActionCatalogEntry("Extract text from image (OCR)", "Files & PIM", ActionBlock.OcrExtractText()),
    ActionCatalogEntry("Date and time math", "Files & PIM", ActionBlock.DateMath()),
    ActionCatalogEntry("Calendar find or create event", "Files & PIM", ActionBlock.CalendarAction()),
    ActionCatalogEntry("Find contacts", "Files & PIM", ActionBlock.ContactsAction()),
    ActionCatalogEntry("Set alarm or timer", "Files & PIM", ActionBlock.AlarmTimerAction()),
    ActionCatalogEntry("Get current location", "Files & PIM", ActionBlock.GetLocation())
)

fun actionCatalog(): List<Pair<String, ActionBlock>> =
    actionCatalogEntries().map { it.label to it.block }

@Composable
private fun MagicTokenRow(
    upstreamBlocks: List<ActionBlock> = emptyList(),
    onInsert: (String) -> Unit
) {
    var showMagicPicker by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (upstreamBlocks.isNotEmpty()) {
            FilledTonalButton(
                onClick = { showMagicPicker = true },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
            ) {
                Text("Magic Var...", style = MaterialTheme.typography.labelSmall)
            }
        }
        magicTokens.forEach { tok ->
            AssistChip(
                onClick = { onInsert(tok) },
                label = { Text(tok, style = MaterialTheme.typography.labelSmall) }
            )
        }
    }
    if (showMagicPicker) {
        AlertDialog(
            onDismissRequest = { showMagicPicker = false },
            title = { Text("Select Magic Variable") },
            text = {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    itemsIndexed(upstreamBlocks, key = { _, blk -> blk.id }, contentType = { _, _ -> "upstream_block" }) { idx, blk ->
                        FilledTonalButton(
                            onClick = {
                                onInsert("@${blk.id}")
                                showMagicPicker = false
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("#${idx + 1}: ${blk.label}", maxLines = 1)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { showMagicPicker = false }) { Text("Cancel") } }
        )
    }
}

private fun humanizeOption(raw: String): String = when (raw.uppercase()) {
    "SCREEN_ON" -> "Screen on"
    "SCREEN_OFF" -> "Screen off"
    "USER_PRESENT" -> "Device unlocked"
    "PLAY_PAUSE" -> "Play / pause"
    "NOT_EQUALS" -> "Doesn't equal"
    "GT" -> "Greater than"
    "LT" -> "Less than"
    "REGEX" -> "Matches regex"
    "REGEX_EXTRACT" -> "Regex extract"
    "URL_ENCODE" -> "URL encode"
    "BASE64_ENCODE" -> "Base64 encode"
    "BASE64_DECODE" -> "Base64 decode"
    "FILTER_CONTAINS" -> "Filter containing"
    "SORT_ASC" -> "Sort A–Z"
    "SORT_DESC" -> "Sort Z–A"
    "MOBILE_DATA" -> "Mobile data"
    "REFRESH_DATA" -> "Refresh mobile data"
    "NETWORK_4G" -> "Force 4G mode"
    "NETWORK_5G" -> "Restore 5G mode"
    "SMART_BOOST" -> "Smart Boost (4G↔5G)"
    "WATCHDOG_5G_FIRST" -> "5G Watchdog (5G-first)"
    "BACK_GESTURE" -> "Back gesture"
    "TAKE_SCREENSHOT" -> "Take screenshot"
    "SPLIT_SCREEN" -> "Split screen"
    "OPEN_CAMERA" -> "Open camera"
    "OPEN_VIDEO_CAMERA" -> "Open video"
    "OPEN_QR_SCANNER" -> "QR scanner"
    "OPEN_NOW_PLAYING" -> "Now Playing"
    "LIKE_CURRENT_SONG" -> "Like song"
    "PIN_APP" -> "Pin app"
    "CIRCLE_TO_SEARCH" -> "Circle to Search"
    "LOCK_SCREEN" -> "Lock screen"
    "OPENAI_COMPAT" -> "OpenAI / Ollama"
    "CONVERT_JPEG" -> "Convert JPEG"
    "CONVERT_PNG" -> "Convert PNG"
    "CONVERT_WEBP" -> "Convert WebP"
    "CROP_SQUARE" -> "Crop square"
    "ADD_MINUTES" -> "Add minutes"
    "ADD_HOURS" -> "Add hours"
    "ADD_DAYS" -> "Add days"
    "ISO_8601" -> "ISO 8601"
    "EPOCH_MS" -> "Epoch ms"
    "FIND_TODAY" -> "Today's events"
    "FIND_UPCOMING" -> "Upcoming events"
    "CREATE_EVENT" -> "Create event"
    "WIFI_SSID" -> "Wi-Fi SSID"
    "ANDROID_VERSION" -> "Android version"
    "STORAGE_FREE_MB" -> "Free storage"
    "IP_ADDRESS" -> "IP address"
    "SCREEN_BRIGHTNESS" -> "Brightness"
    "NFC" -> "NFC"
    "GET", "POST", "PUT", "DELETE", "1", "2", "3" -> raw
    else -> raw.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }
}

@Composable
private fun OptionChipsRow(options: List<String>, selected: String, onSelect: (String) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        options.forEach { opt ->
            FilterChip(
                selected = selected.equals(opt, ignoreCase = true),
                onClick = { onSelect(opt) },
                label = { Text(humanizeOption(opt)) }
            )
        }
    }
}

@Composable
private fun BinaryChoiceRow(
    leftLabel: String,
    rightLabel: String,
    isLeftSelected: Boolean,
    onSelect: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilterChip(
            selected = isLeftSelected,
            onClick = { onSelect(true) },
            label = { Text(leftLabel) },
            modifier = Modifier.weight(1f)
        )
        FilterChip(
            selected = !isLeftSelected,
            onClick = { onSelect(false) },
            label = { Text(rightLabel) },
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
fun TriggerEditorDialog(
    initial: TriggerSpec,
    onDismiss: () -> Unit,
    onSave: (TriggerSpec) -> Unit
) {
    val context = LocalContext.current
    var current by remember(initial) { mutableStateOf(initial) }
    var showAppPicker by remember { mutableStateOf(false) }
    var showBtPicker by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit trigger") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when (val t = current) {
                    is TriggerSpec.WifiState -> {
                        OutlinedTextField(
                            value = t.ssidFilter,
                            onValueChange = { current = t.copy(ssidFilter = it) },
                            label = { Text("Wi-Fi SSID (blank = any)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedButton(
                            onClick = {
                                val ssid = readCurrentWifiSsid(context)
                                if (ssid != null) {
                                    current = t.copy(ssidFilter = ssid)
                                } else {
                                    Toast.makeText(context, "Connect to Wi-Fi & grant Location to read SSID", Toast.LENGTH_SHORT).show()
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Use Current Wi-Fi SSID") }
                        BinaryChoiceRow("Connect", "Disconnect", t.onConnect) {
                            current = t.copy(onConnect = it)
                        }
                    }
                    is TriggerSpec.BluetoothDevice -> {
                        OutlinedTextField(
                            value = t.deviceNameFilter,
                            onValueChange = { current = t.copy(deviceNameFilter = it) },
                            label = { Text("Device Name Filter (blank = any)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedButton(
                            onClick = { showBtPicker = true },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Pick Paired Bluetooth Device") }
                        BinaryChoiceRow("Connect", "Disconnect", t.onConnect) {
                            current = t.copy(onConnect = it)
                        }
                    }
                    is TriggerSpec.ChargingState -> {
                        BinaryChoiceRow("Plugged in", "Unplugged", t.pluggedIn) {
                            current = t.copy(pluggedIn = it)
                        }
                    }
                    is TriggerSpec.BatteryLevel -> {
                        Text("Threshold: ${t.thresholdPercent}%")
                        Slider(
                            value = t.thresholdPercent.toFloat(),
                            onValueChange = { current = t.copy(thresholdPercent = it.toInt()) },
                            valueRange = 5f..95f
                        )
                        ToggleRow("Trigger at or below threshold", t.below) {
                            current = t.copy(below = it)
                        }
                        Text("Re-arm hysteresis: ±${t.hysteresisPercent}%")
                        Slider(
                            value = t.hysteresisPercent.toFloat(),
                            onValueChange = { current = t.copy(hysteresisPercent = it.toInt()) },
                            valueRange = 0f..15f
                        )
                        var cdStr by remember(t.id) { mutableStateOf(t.cooldownSeconds.toString()) }
                        OutlinedTextField(
                            value = cdStr,
                            onValueChange = {
                                cdStr = it
                                it.toIntOrNull()?.let { v -> current = t.copy(cooldownSeconds = v.coerceIn(5, 86_400)) }
                            },
                            label = { Text("Cooldown (seconds)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    is TriggerSpec.TimeSchedule -> {
                        var hStr by remember(t.id) { mutableStateOf(t.hour.toString()) }
                        var mStr by remember(t.id) { mutableStateOf(t.minute.toString()) }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = hStr,
                                onValueChange = {
                                    hStr = it
                                    it.toIntOrNull()?.let { h -> current = t.copy(hour = h.coerceIn(0, 23)) }
                                },
                                label = { Text("Hour (0-23)") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = mStr,
                                onValueChange = {
                                    mStr = it
                                    it.toIntOrNull()?.let { m -> current = t.copy(minute = m.coerceIn(0, 59)) }
                                },
                                label = { Text("Minute (0-59)") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Text("Armed automatically via AlarmManager when saved.", style = MaterialTheme.typography.labelSmall)
                    }
                    is TriggerSpec.Geofence -> {
                        var latStr by remember(t.id) { mutableStateOf(t.latitude.toString()) }
                        var lonStr by remember(t.id) { mutableStateOf(t.longitude.toString()) }
                        var radStr by remember(t.id) { mutableStateOf(t.radiusMeters.toInt().toString()) }
                        OutlinedTextField(
                            value = t.label,
                            onValueChange = { current = t.copy(label = it) },
                            label = { Text("Location Label") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedButton(
                            onClick = {
                                val loc = readLastKnownLocation(context)
                                if (loc != null) {
                                    latStr = "%.5f".format(loc.first)
                                    lonStr = "%.5f".format(loc.second)
                                    current = t.copy(latitude = loc.first, longitude = loc.second)
                                } else {
                                    Toast.makeText(context, "Location unavailable — grant Location permission", Toast.LENGTH_SHORT).show()
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Use Current Location") }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = latStr,
                                onValueChange = {
                                    latStr = it
                                    it.toDoubleOrNull()?.let { v -> current = t.copy(latitude = v) }
                                },
                                label = { Text("Latitude") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = lonStr,
                                onValueChange = {
                                    lonStr = it
                                    it.toDoubleOrNull()?.let { v -> current = t.copy(longitude = v) }
                                },
                                label = { Text("Longitude") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        OutlinedTextField(
                            value = radStr,
                            onValueChange = {
                                radStr = it
                                it.toFloatOrNull()?.let { v -> current = t.copy(radiusMeters = v.coerceIn(50f, 5000f)) }
                            },
                            label = { Text("Radius (meters, 50–5000)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        BinaryChoiceRow("Enter area", "Leave area", t.onEnter) {
                            current = t.copy(onEnter = it)
                        }
                    }
                    is TriggerSpec.QuickTile -> {
                        Text("Quick Settings Tile Slot", style = MaterialTheme.typography.labelMedium)
                        OptionChipsRow(listOf("1", "2", "3"), t.tileSlot.toString()) { slotStr ->
                            current = t.copy(tileSlot = slotStr.toIntOrNull() ?: 1)
                        }
                    }
                    is TriggerSpec.ShareSheet -> {
                        OutlinedTextField(
                            value = t.mimeFilter,
                            onValueChange = { current = t.copy(mimeFilter = it) },
                            label = { Text("MIME Type (e.g. text/*, image/*, */*)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    is TriggerSpec.DeepLink -> {
                        OutlinedTextField(
                            value = t.slug,
                            onValueChange = { current = t.copy(slug = it) },
                            label = { Text("Deep Link ID (relay://run?id=...)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    is TriggerSpec.Webhook -> {
                        val ip = remember { readLocalWifiIp(context) }
                        OutlinedTextField(
                            value = t.slug,
                            onValueChange = { current = t.copy(slug = it) },
                            label = { Text("Webhook Slug") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text("Endpoint: http://$ip:8765/run/${t.slug}", style = MaterialTheme.typography.labelSmall)
                    }
                    is TriggerSpec.NfcTag -> {
                        OutlinedTextField(
                            value = t.tagId,
                            onValueChange = { current = t.copy(tagId = it.uppercase()) },
                            label = { Text("Tag Hex UID (blank = any NFC tag)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    is TriggerSpec.AppLaunched -> {
                        OutlinedTextField(
                            value = t.packageName,
                            onValueChange = { current = t.copy(packageName = it) },
                            label = { Text("Package Name (blank = any app)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedButton(
                            onClick = { showAppPicker = true },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Pick Installed App") }
                    }
                    is TriggerSpec.NotificationReceived -> {
                        OutlinedTextField(
                            value = t.packageFilter,
                            onValueChange = { current = t.copy(packageFilter = it) },
                            label = { Text("App Package Filter (blank = any)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedButton(
                            onClick = { showAppPicker = true },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Pick App to Filter") }
                        OutlinedTextField(
                            value = t.textContains,
                            onValueChange = { current = t.copy(textContains = it) },
                            label = { Text("Notification Text Contains") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    is TriggerSpec.ScreenEvent -> {
                        Text("Screen Event", style = MaterialTheme.typography.labelMedium)
                        OptionChipsRow(listOf("SCREEN_ON", "SCREEN_OFF", "USER_PRESENT"), t.event) {
                            current = t.copy(event = it)
                        }
                    }
                    is TriggerSpec.IntentReceived -> {
                        OutlinedTextField(
                            value = t.actionName,
                            onValueChange = { current = t.copy(actionName = it) },
                            label = { Text("Broadcast intent action") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text("Extras arrive as JSON in @prev.", style = MaterialTheme.typography.labelSmall)
                    }
                    is TriggerSpec.PowerSavingState -> {
                        ToggleRow("Trigger when Battery Saver turns on", t.enabled) {
                            current = t.copy(enabled = it)
                        }
                    }
                    is TriggerSpec.DndState -> {
                        ToggleRow("Trigger when Do Not Disturb turns on", t.enabled) {
                            current = t.copy(enabled = it)
                        }
                    }
                    is TriggerSpec.AndroidAutoState -> {
                        BinaryChoiceRow("Connected", "Disconnected", t.connected) {
                            current = t.copy(connected = it)
                        }
                    }
                    is TriggerSpec.AppClosed -> {
                        OutlinedTextField(
                            value = t.packageName,
                            onValueChange = { current = t.copy(packageName = it) },
                            label = { Text("Package name (blank = any app)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedButton(
                            onClick = { showAppPicker = true },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Pick installed app") }
                    }
                    is TriggerSpec.Smart5gBoost -> {
                        var boostMbps by remember(t.id) { mutableStateOf(t.boostThresholdMbps.toString()) }
                        var boostSec by remember(t.id) { mutableStateOf(t.boostWindowSeconds.toString()) }
                        var idleMbps by remember(t.id) { mutableStateOf(t.idleThresholdMbps.toString()) }
                        var idleSec by remember(t.id) { mutableStateOf(t.idleWindowSeconds.toString()) }
                        var debounceMs by remember(t.id) { mutableStateOf(t.stallDebounceMs.toString()) }
                        var recheckSec by remember(t.id) { mutableStateOf((t.healRecheckDelayMs / 1000L).toString()) }
                        var lockMin by remember(t.id) { mutableStateOf((t.healLockDurationMs / 60_000L).toString()) }
                        var mask4g by remember(t.id) { mutableStateOf(t.mask4g) }
                        var mask5g by remember(t.id) { mutableStateOf(t.mask5g) }

                        OptionChipsRow(listOf("SMART_BOOST", "WATCHDOG_5G_FIRST"), t.mode) {
                            current = t.copy(mode = it)
                        }

                        if (t.mode != "WATCHDOG_5G_FIRST") {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = boostMbps,
                                    onValueChange = {
                                        boostMbps = it
                                        it.toDoubleOrNull()?.let { v -> current = t.copy(boostThresholdMbps = v) }
                                    },
                                    label = { Text("Boost Mbps") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedTextField(
                                    value = boostSec,
                                    onValueChange = {
                                        boostSec = it
                                        it.toIntOrNull()?.let { v -> current = t.copy(boostWindowSeconds = v.coerceIn(1, 300)) }
                                    },
                                    label = { Text("Boost window (s)") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = idleMbps,
                                    onValueChange = {
                                        idleMbps = it
                                        it.toDoubleOrNull()?.let { v -> current = t.copy(idleThresholdMbps = v) }
                                    },
                                    label = { Text("Idle Mbps") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedTextField(
                                    value = idleSec,
                                    onValueChange = {
                                        idleSec = it
                                        it.toIntOrNull()?.let { v -> current = t.copy(idleWindowSeconds = v.coerceIn(1, 600)) }
                                    },
                                    label = { Text("Idle window (s)") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = debounceMs,
                                onValueChange = {
                                    debounceMs = it
                                    it.toLongOrNull()?.let { ms -> current = t.copy(stallDebounceMs = ms.coerceIn(500L, 30_000L)) }
                                },
                                label = { Text("Stall debounce (ms)") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = recheckSec,
                                onValueChange = {
                                    recheckSec = it
                                    it.toLongOrNull()?.let { s -> current = t.copy(healRecheckDelayMs = s.coerceIn(1L, 30L) * 1000L) }
                                },
                                label = { Text("Heal recheck (s)") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        OutlinedTextField(
                            value = lockMin,
                            onValueChange = {
                                lockMin = it
                                it.toLongOrNull()?.let { m ->
                                    current = t.copy(healLockDurationMs = m.coerceIn(1L, 60L) * 60_000L)
                                }
                            },
                            label = { Text("4G fallback duration (min)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        ToggleRow("Refresh mobile data on drop", t.refreshDataOnStall) {
                            current = t.copy(refreshDataOnStall = it)
                        }
                        ToggleRow("Switch to 4G if still dropped", t.fallbackTo4gOnStall) {
                            current = t.copy(fallbackTo4gOnStall = it)
                        }
                        if (t.mode == "WATCHDOG_5G_FIRST") {
                            ToggleRow("Auto-restore 5G after 4G timer", t.autoRestore5gAfterLock) {
                                current = t.copy(autoRestore5gAfterLock = it)
                            }
                        }
                        ToggleRow("Pause during phone calls", t.pauseDuringCall) {
                            current = t.copy(pauseDuringCall = it)
                        }
                        ToggleRow("Drop to 4G on Screen Off", t.dropTo4gOnScreenOff) {
                            current = t.copy(dropTo4gOnScreenOff = it)
                        }
                        ToggleRow("Drop to 4G on Wi-Fi", t.dropTo4gOnWifi) {
                            current = t.copy(dropTo4gOnWifi = it)
                        }

                        OutlinedTextField(
                            value = mask4g,
                            onValueChange = {
                                mask4g = it
                                current = t.copy(mask4g = it)
                            },
                            label = { Text("4G network mask") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = mask5g,
                            onValueChange = {
                                mask5g = it
                                current = t.copy(mask5g = it)
                            },
                            label = { Text("5G network mask") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            if (t.mode == "WATCHDOG_5G_FIRST") {
                                "5G-first Watchdog via Shizuku cmd phone: stays on 5G, refreshes data on stall, falls back to 4G for the configured timer, and auto-restores 5G."
                            } else {
                                "Smart Boost via Shizuku cmd phone: stays on 4G when idle, boosts to 5G above threshold, and heals 5G stalls."
                            },
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                    else -> Text(t.summary)
                }
            }
        },
        confirmButton = { Button(onClick = { onSave(current) }) { Text("Apply") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )

    if (showAppPicker) {
        AppPickerDialog(onDismiss = { showAppPicker = false }) { app ->
            current = when (val t = current) {
                is TriggerSpec.AppLaunched -> t.copy(packageName = app.packageName)
                is TriggerSpec.AppClosed -> t.copy(packageName = app.packageName)
                is TriggerSpec.NotificationReceived -> t.copy(packageFilter = app.packageName)
                else -> t
            }
            showAppPicker = false
        }
    }

    if (showBtPicker) {
        BluetoothPickerDialog(onDismiss = { showBtPicker = false }) { devName ->
            val t = current
            if (t is TriggerSpec.BluetoothDevice) {
                current = t.copy(deviceNameFilter = devName)
            }
            showBtPicker = false
        }
    }
}

@Composable
fun ConstraintEditorDialog(
    initial: ConstraintSpec,
    onDismiss: () -> Unit,
    onSave: (ConstraintSpec) -> Unit
) {
    var current by remember(initial) { mutableStateOf(initial) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit condition") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when (val c = current) {
                    is ConstraintSpec.TimeWindow -> {
                        var sStr by remember(c.id) { mutableStateOf(c.startHour.toString()) }
                        var eStr by remember(c.id) { mutableStateOf(c.endHour.toString()) }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = sStr,
                                onValueChange = {
                                    sStr = it
                                    it.toIntOrNull()?.let { v -> current = c.copy(startHour = v.coerceIn(0, 23)) }
                                },
                                label = { Text("Start Hour") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = eStr,
                                onValueChange = {
                                    eStr = it
                                    it.toIntOrNull()?.let { v -> current = c.copy(endHour = v.coerceIn(0, 23)) }
                                },
                                label = { Text("End Hour") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    is ConstraintSpec.BatteryRange -> {
                        Text("Min: ${c.minPercent}%  •  Max: ${c.maxPercent}%")
                        Slider(
                            value = c.minPercent.toFloat(),
                            onValueChange = { current = c.copy(minPercent = it.toInt().coerceAtMost(c.maxPercent)) },
                            valueRange = 0f..100f
                        )
                        Slider(
                            value = c.maxPercent.toFloat(),
                            onValueChange = { current = c.copy(maxPercent = it.toInt().coerceAtLeast(c.minPercent)) },
                            valueRange = 0f..100f
                        )
                    }
                    is ConstraintSpec.ChargingRequired -> {
                        ToggleRow("Must Be Charging", c.mustBeCharging) { current = c.copy(mustBeCharging = it) }
                    }
                    is ConstraintSpec.WifiConnected -> {
                        ToggleRow("Must Be Connected to Wi-Fi", c.mustBeConnected) { current = c.copy(mustBeConnected = it) }
                    }
                    is ConstraintSpec.ScreenState -> {
                        ToggleRow("Screen Must Be On", c.screenOn) { current = c.copy(screenOn = it) }
                    }
                    is ConstraintSpec.VariableCheck -> {
                        OutlinedTextField(
                            value = c.leftExpr,
                            onValueChange = { current = c.copy(leftExpr = it) },
                            label = { Text("Left Expression") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OptionChipsRow(
                            options = listOf("equals", "not_equals", "contains", "regex", "gt", "lt"),
                            selected = c.operator
                        ) { current = c.copy(operator = it) }
                        OutlinedTextField(
                            value = c.rightExpr,
                            onValueChange = { current = c.copy(rightExpr = it) },
                            label = { Text("Right expression") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    is ConstraintSpec.PowerSavingRequired -> {
                        ToggleRow("Battery Saver must be on", c.mustBeActive) {
                            current = c.copy(mustBeActive = it)
                        }
                    }
                    is ConstraintSpec.CalendarEventActive -> {
                        OutlinedTextField(
                            value = c.titleContains,
                            onValueChange = { current = c.copy(titleContains = it) },
                            label = { Text("Event title contains (blank = any)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        ToggleRow("Include all-day events", c.includeAllDay) {
                            current = c.copy(includeAllDay = it)
                        }
                        ToggleRow("Include declined events", c.includeDeclined) {
                            current = c.copy(includeDeclined = it)
                        }
                    }
                }
            }
        },
        confirmButton = { Button(onClick = { onSave(current) }) { Text("Apply") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun NestedActionListSection(
    title: String,
    blocks: List<ActionBlock>,
    onUpdate: (List<ActionBlock>) -> Unit
) {
    var showAddPicker by remember { mutableStateOf(false) }
    var editingIdx by remember { mutableStateOf<Int?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            FilledTonalButton(
                onClick = { showAddPicker = true },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text("Add", style = MaterialTheme.typography.labelSmall)
            }
        }
        if (blocks.isEmpty()) {
            Text("No blocks yet", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            blocks.forEachIndexed { idx, blk ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth().clickable { editingIdx = idx }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "${idx + 1}. ${blk.label}",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        if (idx > 0) {
                            IconButton(
                                onClick = {
                                    val list = blocks.toMutableList()
                                    val item = list.removeAt(idx)
                                    list.add(idx - 1, item)
                                    onUpdate(list)
                                },
                                modifier = Modifier.size(44.dp)
                            ) { Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = "Up", modifier = Modifier.size(16.dp)) }
                        }
                        if (idx < blocks.lastIndex) {
                            IconButton(
                                onClick = {
                                    val list = blocks.toMutableList()
                                    val item = list.removeAt(idx)
                                    list.add(idx + 1, item)
                                    onUpdate(list)
                                },
                                modifier = Modifier.size(44.dp)
                            ) { Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Down", modifier = Modifier.size(16.dp)) }
                        }
                        IconButton(
                            onClick = { onUpdate(blocks.toMutableList().apply { removeAt(idx) }) },
                            modifier = Modifier.size(44.dp)
                        ) { Icon(Icons.Rounded.Delete, contentDescription = "Remove", modifier = Modifier.size(16.dp)) }
                    }
                }
            }
        }
    }

    if (showAddPicker) {
        val options = actionCatalog()
        AlertDialog(
            onDismissRequest = { showAddPicker = false },
            title = { Text("Add Nested Action") },
            text = {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    itemsIndexed(options, key = { _, pair -> pair.first }, contentType = { _, _ -> "option_row" }) { _, pair ->
                        FilledTonalButton(
                            onClick = {
                                val newIdx = blocks.size
                                onUpdate(blocks + pair.second)
                                showAddPicker = false
                                editingIdx = newIdx
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(pair.first) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { showAddPicker = false }) { Text("Cancel") } }
        )
    }

    editingIdx?.let { idx ->
        blocks.getOrNull(idx)?.let { blk ->
            ActionEditorDialog(
                initial = blk,
                onDismiss = { editingIdx = null },
                onSave = { updated ->
                    onUpdate(blocks.toMutableList().apply { set(idx, updated) })
                    editingIdx = null
                }
            )
        }
    }
}

@Composable
fun ActionEditorDialog(
    initial: ActionBlock,
    upstreamBlocks: List<ActionBlock> = emptyList(),
    onDismiss: () -> Unit,
    onSave: (ActionBlock) -> Unit
) {
    val context = LocalContext.current
    var current by remember(initial) { mutableStateOf(initial) }
    var showAppPicker by remember { mutableStateOf(false) }
    var showPluginPicker by remember { mutableStateOf(false) }
    var showWorkflowPicker by remember { mutableStateOf(false) }

    val pluginConfigLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == Activity.RESULT_OK && res.data != null) {
            val data = res.data!!
            val blurb = data.getStringExtra(TaskerPluginHost.EXTRA_STRING_BLURB).orEmpty()
            @Suppress("DEPRECATION")
            val bundle: Bundle? = data.getBundleExtra(TaskerPluginHost.EXTRA_BUNDLE)
            val extrasMap = mutableMapOf<String, String>()
            bundle?.keySet()?.forEach { k ->
                @Suppress("DEPRECATION")
                bundle.get(k)?.let { v -> extrasMap[k] = v.toString() }
            }
            val cur = current
            if (cur is ActionBlock.TaskerPlugin) {
                current = cur.copy(
                    blurb = blurb.ifBlank { cur.blurb },
                    extras = extrasMap
                )
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit action") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when (val a = current) {
                    is ActionBlock.IfBranch -> {
                        OutlinedTextField(value = a.leftExpr, onValueChange = { current = a.copy(leftExpr = it) }, label = { Text("Left Expression") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        MagicTokenRow(upstreamBlocks) { tok -> current = a.copy(leftExpr = a.leftExpr + tok) }
                        OptionChipsRow(listOf("equals", "not_equals", "contains", "regex", "gt", "lt"), a.operator) { current = a.copy(operator = it) }
                        OutlinedTextField(value = a.rightExpr, onValueChange = { current = a.copy(rightExpr = it) }, label = { Text("Right Expression") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        HorizontalDivider()
                        NestedActionListSection("Then Branch (${a.thenBlocks.size})", a.thenBlocks) { updated ->
                            current = a.copy(thenBlocks = updated)
                        }
                        HorizontalDivider()
                        NestedActionListSection("Else Branch (${a.elseBlocks.size})", a.elseBlocks) { updated ->
                            current = a.copy(elseBlocks = updated)
                        }
                    }
                    is ActionBlock.RepeatCount -> {
                        OutlinedTextField(value = a.countExpr, onValueChange = { current = a.copy(countExpr = it) }, label = { Text("Repeat Count") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        MagicTokenRow(upstreamBlocks) { tok -> current = a.copy(countExpr = a.countExpr + tok) }
                        HorizontalDivider()
                        NestedActionListSection("Loop Body (${a.body.size})", a.body) { updated ->
                            current = a.copy(body = updated)
                        }
                    }
                    is ActionBlock.SetVariable -> {
                        OutlinedTextField(value = a.name, onValueChange = { current = a.copy(name = it) }, label = { Text("Variable Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = a.valueExpr, onValueChange = { current = a.copy(valueExpr = it) }, label = { Text("Value Expression") }, modifier = Modifier.fillMaxWidth())
                        MagicTokenRow(upstreamBlocks) { tok -> current = a.copy(valueExpr = a.valueExpr + tok) }
                        ToggleRow("Save as Global %var", a.isGlobal) { current = a.copy(isGlobal = it) }
                    }
                    is ActionBlock.WaitDelay -> {
                        var msStr by remember(a.id) { mutableStateOf(a.durationMs.toString()) }
                        OutlinedTextField(value = msStr, onValueChange = { msStr = it; it.toLongOrNull()?.let { v -> current = a.copy(durationMs = v) } }, label = { Text("Delay (ms)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    is ActionBlock.ChooseMenu -> {
                        var opts by remember(a.id) { mutableStateOf(a.options.joinToString(", ")) }
                        OutlinedTextField(value = a.prompt, onValueChange = { current = a.copy(prompt = it) }, label = { Text("Menu Prompt") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = opts, onValueChange = { opts = it; current = a.copy(options = it.split(",").map { s -> s.trim() }.filter { s -> s.isNotEmpty() }) }, label = { Text("Options (comma-separated)") }, modifier = Modifier.fillMaxWidth())
                    }
                    is ActionBlock.AskInput -> {
                        OutlinedTextField(value = a.prompt, onValueChange = { current = a.copy(prompt = it) }, label = { Text("Prompt") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = a.defaultValue, onValueChange = { current = a.copy(defaultValue = it) }, label = { Text("Default Value") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    is ActionBlock.SetRingerMode -> {
                        OptionChipsRow(listOf("NORMAL", "VIBRATE", "SILENT"), a.mode) { current = a.copy(mode = it) }
                    }
                    is ActionBlock.SetDnd -> {
                        OptionChipsRow(listOf("OFF", "PRIORITY", "ALARMS", "NONE"), a.mode) { current = a.copy(mode = it) }
                    }
                    is ActionBlock.SetVolume -> {
                        OptionChipsRow(listOf("MEDIA", "RING", "ALARM", "NOTIFICATION"), a.stream) { current = a.copy(stream = it) }
                        Text("Volume: ${a.percent}%")
                        Slider(value = a.percent.toFloat(), onValueChange = { current = a.copy(percent = it.toInt()) }, valueRange = 0f..100f)
                    }
                    is ActionBlock.SetBrightness -> {
                        ToggleRow("Auto Brightness", a.auto) { current = a.copy(auto = it) }
                        if (!a.auto) {
                            Text("Brightness: ${a.percent}%")
                            Slider(value = a.percent.toFloat(), onValueChange = { current = a.copy(percent = it.toInt()) }, valueRange = 1f..100f)
                        }
                    }
                    is ActionBlock.ToggleFlashlight -> {
                        OptionChipsRow(listOf("TOGGLE", "ON", "OFF"), a.state) { current = a.copy(state = it) }
                    }
                    is ActionBlock.MediaControl -> {
                        OptionChipsRow(listOf("PLAY_PAUSE", "NEXT", "PREVIOUS"), a.command) { current = a.copy(command = it) }
                    }
                    is ActionBlock.Vibrate -> {
                        var ms by remember(a.id) { mutableStateOf(a.durationMs.toString()) }
                        OutlinedTextField(value = ms, onValueChange = { ms = it; it.toLongOrNull()?.let { v -> current = a.copy(durationMs = v) } }, label = { Text("Duration (ms)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    is ActionBlock.SpeakText -> {
                        OutlinedTextField(value = a.textExpr, onValueChange = { current = a.copy(textExpr = it) }, label = { Text("Text to Speak") }, modifier = Modifier.fillMaxWidth())
                        MagicTokenRow(upstreamBlocks) { tok -> current = a.copy(textExpr = a.textExpr + tok) }
                    }
                    is ActionBlock.HttpRequest -> {
                        OptionChipsRow(listOf("GET", "POST", "PUT", "DELETE"), a.method) { current = a.copy(method = it) }
                        OutlinedTextField(value = a.urlExpr, onValueChange = { current = a.copy(urlExpr = it) }, label = { Text("URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = a.bodyExpr, onValueChange = { current = a.copy(bodyExpr = it) }, label = { Text("JSON Body (optional)") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                        MagicTokenRow(upstreamBlocks) { tok -> current = a.copy(urlExpr = a.urlExpr + tok) }
                    }
                    is ActionBlock.JsonExtract -> {
                        OutlinedTextField(value = a.inputExpr, onValueChange = { current = a.copy(inputExpr = it) }, label = { Text("JSON Input") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = a.path, onValueChange = { current = a.copy(path = it) }, label = { Text("Dot Path (e.g. data.0.name)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    is ActionBlock.TextTransform -> {
                        OptionChipsRow(listOf("UPPER", "LOWER", "TRIM", "REPLACE", "REGEX_EXTRACT", "URL_ENCODE", "BASE64_ENCODE", "BASE64_DECODE"), a.operation) { current = a.copy(operation = it) }
                        OutlinedTextField(value = a.inputExpr, onValueChange = { current = a.copy(inputExpr = it) }, label = { Text("Input Expression") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = a.arg1, onValueChange = { current = a.copy(arg1 = it) }, label = { Text("Arg 1 (search / regex)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = a.arg2, onValueChange = { current = a.copy(arg2 = it) }, label = { Text("Arg 2 (replacement)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    is ActionBlock.MathEval -> {
                        OutlinedTextField(value = a.expression, onValueChange = { current = a.copy(expression = it) }, label = { Text("Math Expression") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        MagicTokenRow(upstreamBlocks) { tok -> current = a.copy(expression = a.expression + tok) }
                    }
                    is ActionBlock.ClipboardAction -> {
                        BinaryChoiceRow("Write clipboard", "Read clipboard", a.write) { current = a.copy(write = it) }
                        if (a.write) {
                            OutlinedTextField(value = a.textExpr, onValueChange = { current = a.copy(textExpr = it) }, label = { Text("Text to Copy") }, modifier = Modifier.fillMaxWidth())
                            MagicTokenRow(upstreamBlocks) { tok -> current = a.copy(textExpr = a.textExpr + tok) }
                        }
                    }
                    is ActionBlock.LaunchApp -> {
                        OutlinedTextField(value = a.packageName, onValueChange = { current = a.copy(packageName = it) }, label = { Text("App Package Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedButton(onClick = { showAppPicker = true }, modifier = Modifier.fillMaxWidth()) {
                            Text("Pick Installed App")
                        }
                    }
                    is ActionBlock.OpenUrl -> {
                        OutlinedTextField(value = a.urlExpr, onValueChange = { current = a.copy(urlExpr = it) }, label = { Text("URL / Deep Link") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        MagicTokenRow(upstreamBlocks) { tok -> current = a.copy(urlExpr = a.urlExpr + tok) }
                    }
                    is ActionBlock.SendIntent -> {
                        OutlinedTextField(value = a.action, onValueChange = { current = a.copy(action = it) }, label = { Text("Intent Action") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = a.packageName, onValueChange = { current = a.copy(packageName = it) }, label = { Text("Target Package (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = a.dataUriExpr, onValueChange = { current = a.copy(dataUriExpr = it) }, label = { Text("Data URI (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        BinaryChoiceRow("Broadcast", "Start activity", a.broadcast) { current = a.copy(broadcast = it) }
                    }
                    is ActionBlock.ShowNotification -> {
                        OutlinedTextField(value = a.titleExpr, onValueChange = { current = a.copy(titleExpr = it) }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = a.bodyExpr, onValueChange = { current = a.copy(bodyExpr = it) }, label = { Text("Body") }, modifier = Modifier.fillMaxWidth())
                        MagicTokenRow(upstreamBlocks) { tok -> current = a.copy(bodyExpr = a.bodyExpr + tok) }
                    }
                    is ActionBlock.ShowToast -> {
                        OutlinedTextField(value = a.messageExpr, onValueChange = { current = a.copy(messageExpr = it) }, label = { Text("Toast Message") }, modifier = Modifier.fillMaxWidth())
                        MagicTokenRow(upstreamBlocks) { tok -> current = a.copy(messageExpr = a.messageExpr + tok) }
                    }
                    is ActionBlock.ShareOutput -> {
                        OutlinedTextField(value = a.textExpr, onValueChange = { current = a.copy(textExpr = it) }, label = { Text("Text to Share") }, modifier = Modifier.fillMaxWidth())
                        MagicTokenRow(upstreamBlocks) { tok -> current = a.copy(textExpr = a.textExpr + tok) }
                    }
                    is ActionBlock.UiTap -> {
                        var xStr by remember(a.id) { mutableStateOf(a.x.toInt().toString()) }
                        var yStr by remember(a.id) { mutableStateOf(a.y.toInt().toString()) }
                        OutlinedTextField(value = a.matchText, onValueChange = { current = a.copy(matchText = it) }, label = { Text("Click Text (blank = use X/Y)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(value = xStr, onValueChange = { xStr = it; it.toFloatOrNull()?.let { v -> current = a.copy(x = v) } }, label = { Text("X") }, singleLine = true, modifier = Modifier.weight(1f))
                            OutlinedTextField(value = yStr, onValueChange = { yStr = it; it.toFloatOrNull()?.let { v -> current = a.copy(y = v) } }, label = { Text("Y") }, singleLine = true, modifier = Modifier.weight(1f))
                        }
                    }
                    is ActionBlock.UiGlobalAction -> {
                        OptionChipsRow(listOf("BACK", "HOME", "RECENTS", "NOTIFICATIONS", "SCREENSHOT", "LOCK_SCREEN"), a.action) { current = a.copy(action = it) }
                    }
                    is ActionBlock.NotificationAction -> {
                        OutlinedTextField(value = a.packageFilter, onValueChange = { current = a.copy(packageFilter = it) }, label = { Text("Package Filter (blank = all)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = a.replyTextExpr, onValueChange = { current = a.copy(replyTextExpr = it) }, label = { Text("Auto-Reply Text (blank = dismiss)") }, modifier = Modifier.fillMaxWidth())
                    }
                    is ActionBlock.ShizukuShell -> {
                        OutlinedTextField(value = a.commandExpr, onValueChange = { current = a.copy(commandExpr = it) }, label = { Text("Shell Command") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                    }
                    is ActionBlock.ShizukuToggleRadio -> {
                        OptionChipsRow(listOf("MOBILE_DATA", "REFRESH_DATA", "NETWORK_4G", "NETWORK_5G", "AIRPLANE", "NFC", "LOCATION", "HOTSPOT", "BACK_GESTURE"), a.target) { current = a.copy(target = it) }
                        ToggleRow("Enable", a.enable) { current = a.copy(enable = it) }
                    }
                    is ActionBlock.TaskerPlugin -> {
                        OutlinedButton(onClick = { showPluginPicker = true }, modifier = Modifier.fillMaxWidth()) {
                            Text("Pick Installed Plugin")
                        }
                        if (a.pluginPackage.isNotBlank()) {
                            FilledTonalButton(
                                onClick = {
                                    val intent = Intent(TaskerPluginHost.ACTION_EDIT_SETTING).apply {
                                        if (a.pluginClass.isNotBlank()) {
                                            component = ComponentName(a.pluginPackage, a.pluginClass)
                                        } else {
                                            setPackage(a.pluginPackage)
                                        }
                                    }
                                    runCatching { pluginConfigLauncher.launch(intent) }
                                        .onFailure { Toast.makeText(context, "Could not launch plugin UI", Toast.LENGTH_SHORT).show() }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Configure in Plugin App") }
                        }
                        OutlinedTextField(value = a.pluginPackage, onValueChange = { current = a.copy(pluginPackage = it) }, label = { Text("Plugin Package") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = a.pluginClass, onValueChange = { current = a.copy(pluginClass = it) }, label = { Text("Plugin Activity / Class") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = a.blurb, onValueChange = { current = a.copy(blurb = it) }, label = { Text("Label / Blurb") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    is ActionBlock.EvalExpression -> {
                        OutlinedTextField(value = a.expression, onValueChange = { current = a.copy(expression = it) }, label = { Text("Pure-Kotlin Pipeline (e.g. {{@prev | trim | upper}})") }, minLines = 3, maxLines = 6, modifier = Modifier.fillMaxWidth())
                        MagicTokenRow(upstreamBlocks) { tok -> current = a.copy(expression = a.expression + tok) }
                    }
                    is ActionBlock.ShowOverlayScene -> {
                        OutlinedTextField(value = a.titleExpr, onValueChange = { current = a.copy(titleExpr = it) }, label = { Text("Overlay Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = a.bodyExpr, onValueChange = { current = a.copy(bodyExpr = it) }, label = { Text("Overlay Body") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = a.buttonLabel, onValueChange = { current = a.copy(buttonLabel = it) }, label = { Text("Button Label") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        MagicTokenRow(upstreamBlocks) { tok -> current = a.copy(bodyExpr = a.bodyExpr + tok) }
                    }
                    is ActionBlock.RootShell -> {
                        OutlinedTextField(value = a.commandExpr, onValueChange = { current = a.copy(commandExpr = it) }, label = { Text("Root Command (su -c)") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                    }
                    is ActionBlock.AiPrompt -> {
                        Text("AI Provider", style = MaterialTheme.typography.labelMedium)
                        OptionChipsRow(listOf("GEMINI", "OPENAI_COMPAT"), a.provider) { prov ->
                            val nextModel = if (prov == "GEMINI" && a.model == "gpt-4o-mini") "gemini-2.5-flash"
                            else if (prov == "OPENAI_COMPAT" && a.model.startsWith("gemini")) "gpt-4o-mini"
                            else a.model
                            current = a.copy(provider = prov, model = nextModel)
                        }
                        OutlinedTextField(value = a.model, onValueChange = { current = a.copy(model = it) }, label = { Text("Model Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = a.apiKeyVar, onValueChange = { current = a.copy(apiKeyVar = it) }, label = { Text("API Key Variable (e.g. gemini_api_key)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = a.endpointUrl, onValueChange = { current = a.copy(endpointUrl = it) }, label = { Text("Custom Endpoint URL (optional / Ollama)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = a.systemPrompt, onValueChange = { current = a.copy(systemPrompt = it) }, label = { Text("System Prompt") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = a.promptExpr, onValueChange = { current = a.copy(promptExpr = it) }, label = { Text("User Prompt") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                        MagicTokenRow(upstreamBlocks) { tok -> current = a.copy(promptExpr = a.promptExpr + tok) }
                    }
                    is ActionBlock.TermuxCommand -> {
                        OutlinedTextField(value = a.executablePath, onValueChange = { current = a.copy(executablePath = it) }, label = { Text("Executable Path") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = a.argumentsExpr, onValueChange = { current = a.copy(argumentsExpr = it) }, label = { Text("Arguments") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                        MagicTokenRow(upstreamBlocks) { tok -> current = a.copy(argumentsExpr = a.argumentsExpr + tok) }
                        OutlinedTextField(value = a.workingDir, onValueChange = { current = a.copy(workingDir = it) }, label = { Text("Working Directory") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        ToggleRow("Run in Background", a.background) { current = a.copy(background = it) }
                        ToggleRow("Wait & Capture stdout/stderr (@prev)", a.waitForResult) { current = a.copy(waitForResult = it) }
                    }
                    is ActionBlock.DesktopBridge -> {
                        OutlinedTextField(value = a.baseUrlExpr, onValueChange = { current = a.copy(baseUrlExpr = it) }, label = { Text("Companion URL (Tailscale / LAN)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = a.tokenVar, onValueChange = { current = a.copy(tokenVar = it) }, label = { Text("Bearer Token Var (e.g. desktop_token)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = a.actionName, onValueChange = { current = a.copy(actionName = it) }, label = { Text("Action Name (e.g. notify, clipboard, cmd)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = a.payloadExpr, onValueChange = { current = a.copy(payloadExpr = it) }, label = { Text("Payload") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                        MagicTokenRow(upstreamBlocks) { tok -> current = a.copy(payloadExpr = a.payloadExpr + tok) }
                    }
                    is ActionBlock.RepeatEach -> {
                        OutlinedTextField(value = a.inputExpr, onValueChange = { current = a.copy(inputExpr = it) }, label = { Text("Input List / JSON Array / Text") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        MagicTokenRow(upstreamBlocks) { tok -> current = a.copy(inputExpr = a.inputExpr + tok) }
                        OutlinedTextField(value = a.delimiter, onValueChange = { current = a.copy(delimiter = it) }, label = { Text("Split Delimiter (if text, e.g. \\n or ,)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        HorizontalDivider()
                        NestedActionListSection("Loop Body (${a.body.size}) — uses %repeat_item", a.body) { updated ->
                            current = a.copy(body = updated)
                        }
                    }
                    is ActionBlock.ListOperation -> {
                        OptionChipsRow(listOf("SPLIT", "JOIN", "FILTER_CONTAINS", "SORT_ASC", "SORT_DESC", "UNIQUE", "REVERSE", "FIRST", "LAST", "COUNT"), a.operation) { current = a.copy(operation = it) }
                        OutlinedTextField(value = a.inputExpr, onValueChange = { current = a.copy(inputExpr = it) }, label = { Text("Input List / Text") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        MagicTokenRow(upstreamBlocks) { tok -> current = a.copy(inputExpr = a.inputExpr + tok) }
                        OutlinedTextField(value = a.arg, onValueChange = { current = a.copy(arg = it) }, label = { Text("Delimiter or Filter Text") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    is ActionBlock.DictionaryOperation -> {
                        OptionChipsRow(listOf("CREATE", "SET", "GET", "DELETE", "KEYS", "VALUES"), a.operation) { current = a.copy(operation = it) }
                        OutlinedTextField(value = a.inputExpr, onValueChange = { current = a.copy(inputExpr = it) }, label = { Text("JSON Dictionary Input") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = a.keyExpr, onValueChange = { current = a.copy(keyExpr = it) }, label = { Text("Key") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = a.valueExpr, onValueChange = { current = a.copy(valueExpr = it) }, label = { Text("Value (for CREATE / SET)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        MagicTokenRow(upstreamBlocks) { tok -> current = a.copy(valueExpr = a.valueExpr + tok) }
                    }
                    is ActionBlock.RunWorkflow -> {
                        OutlinedButton(onClick = { showWorkflowPicker = true }, modifier = Modifier.fillMaxWidth()) {
                            Text("Pick Target Workflow")
                        }
                        Text("Selected: ${a.workflowName.ifBlank { a.workflowId }}", style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(value = a.inputExpr, onValueChange = { current = a.copy(inputExpr = it) }, label = { Text("Input to Pass (@prev)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        MagicTokenRow(upstreamBlocks) { tok -> current = a.copy(inputExpr = a.inputExpr + tok) }
                    }
                    is ActionBlock.QuickLook -> {
                        OutlinedTextField(value = a.titleExpr, onValueChange = { current = a.copy(titleExpr = it) }, label = { Text("Preview Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = a.contentExpr, onValueChange = { current = a.copy(contentExpr = it) }, label = { Text("Content to Preview") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                        MagicTokenRow(upstreamBlocks) { tok -> current = a.copy(contentExpr = a.contentExpr + tok) }
                    }
                    is ActionBlock.FileOperation -> {
                        OptionChipsRow(listOf("WRITE", "READ", "APPEND", "LIST", "DELETE", "ZIP", "UNZIP"), a.operation) { current = a.copy(operation = it) }
                        OutlinedTextField(value = a.pathExpr, onValueChange = { current = a.copy(pathExpr = it) }, label = { Text("Relative Path (in relay_files/) or Absolute") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        if (a.operation in listOf("WRITE", "APPEND")) {
                            OutlinedTextField(value = a.contentExpr, onValueChange = { current = a.copy(contentExpr = it) }, label = { Text("Content") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                            MagicTokenRow(upstreamBlocks) { tok -> current = a.copy(contentExpr = a.contentExpr + tok) }
                        }
                    }
                    is ActionBlock.ImageTransform -> {
                        OptionChipsRow(listOf("RESIZE", "CONVERT_JPEG", "CONVERT_PNG", "CONVERT_WEBP", "GRAYSCALE", "CROP_SQUARE"), a.operation) { current = a.copy(operation = it) }
                        OutlinedTextField(value = a.inputUriExpr, onValueChange = { current = a.copy(inputUriExpr = it) }, label = { Text("Image URI / File Path") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        MagicTokenRow(upstreamBlocks) { tok -> current = a.copy(inputUriExpr = a.inputUriExpr + tok) }
                        if (a.operation == "RESIZE") {
                            var wStr by remember(a.id) { mutableStateOf(a.width.toString()) }
                            OutlinedTextField(value = wStr, onValueChange = { wStr = it; it.toIntOrNull()?.let { v -> current = a.copy(width = v) } }, label = { Text("Target Width (px)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        }
                        Text("Quality: ${a.quality}%")
                        Slider(value = a.quality.toFloat(), onValueChange = { current = a.copy(quality = it.toInt()) }, valueRange = 10f..100f)
                    }
                    is ActionBlock.MakePdf -> {
                        OutlinedTextField(value = a.titleExpr, onValueChange = { current = a.copy(titleExpr = it) }, label = { Text("PDF Title / Filename") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = a.contentExpr, onValueChange = { current = a.copy(contentExpr = it) }, label = { Text("Text Content or Image URI") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                        MagicTokenRow(upstreamBlocks) { tok -> current = a.copy(contentExpr = a.contentExpr + tok) }
                        ToggleRow("Input is Image URI (off = Text)", a.isImageUri) { current = a.copy(isImageUri = it) }
                    }
                    is ActionBlock.OcrExtractText -> {
                        OutlinedTextField(value = a.imageUriExpr, onValueChange = { current = a.copy(imageUriExpr = it) }, label = { Text("Image URI / Path to OCR") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        MagicTokenRow(upstreamBlocks) { tok -> current = a.copy(imageUriExpr = a.imageUriExpr + tok) }
                    }
                    is ActionBlock.DateMath -> {
                        OptionChipsRow(listOf("NOW", "FORMAT", "ADD_MINUTES", "ADD_HOURS", "ADD_DAYS", "ISO_8601", "EPOCH_MS"), a.operation) { current = a.copy(operation = it) }
                        OutlinedTextField(value = a.inputExpr, onValueChange = { current = a.copy(inputExpr = it) }, label = { Text("Input Date/Epoch (blank = now)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = a.formatPattern, onValueChange = { current = a.copy(formatPattern = it) }, label = { Text("Format (e.g. yyyy-MM-dd HH:mm)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        if (a.operation.startsWith("ADD_")) {
                            var amtStr by remember(a.id) { mutableStateOf(a.amount.toString()) }
                            OutlinedTextField(value = amtStr, onValueChange = { amtStr = it; it.toIntOrNull()?.let { v -> current = a.copy(amount = v) } }, label = { Text("Amount (+/-)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        }
                    }
                    is ActionBlock.CalendarAction -> {
                        OptionChipsRow(listOf("FIND_TODAY", "FIND_UPCOMING", "CREATE_EVENT"), a.operation) { current = a.copy(operation = it) }
                        if (a.operation == "CREATE_EVENT") {
                            var offStr by remember(a.id) { mutableStateOf(a.offsetMinutes.toString()) }
                            var durStr by remember(a.id) { mutableStateOf(a.durationMinutes.toString()) }
                            OutlinedTextField(value = a.titleExpr, onValueChange = { current = a.copy(titleExpr = it) }, label = { Text("Event Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(value = a.notesExpr, onValueChange = { current = a.copy(notesExpr = it) }, label = { Text("Notes / Description") }, modifier = Modifier.fillMaxWidth())
                            MagicTokenRow(upstreamBlocks) { tok -> current = a.copy(notesExpr = a.notesExpr + tok) }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(value = offStr, onValueChange = { offStr = it; it.toIntOrNull()?.let { v -> current = a.copy(offsetMinutes = v) } }, label = { Text("Starts in (min)") }, singleLine = true, modifier = Modifier.weight(1f))
                                OutlinedTextField(value = durStr, onValueChange = { durStr = it; it.toIntOrNull()?.let { v -> current = a.copy(durationMinutes = v) } }, label = { Text("Duration (min)") }, singleLine = true, modifier = Modifier.weight(1f))
                            }
                        }
                    }
                    is ActionBlock.ContactsAction -> {
                        OutlinedTextField(value = a.queryExpr, onValueChange = { current = a.copy(queryExpr = it) }, label = { Text("Search Name or Phone (blank = first 20)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        MagicTokenRow(upstreamBlocks) { tok -> current = a.copy(queryExpr = a.queryExpr + tok) }
                    }
                    is ActionBlock.AlarmTimerAction -> {
                        OptionChipsRow(listOf("TIMER", "ALARM"), a.mode) { current = a.copy(mode = it) }
                        OutlinedTextField(value = a.labelExpr, onValueChange = { current = a.copy(labelExpr = it) }, label = { Text("Label") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        var p1 by remember(a.id) { mutableStateOf(a.hourOrSeconds.toString()) }
                        var p2 by remember(a.id) { mutableStateOf(a.minute.toString()) }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(value = p1, onValueChange = { p1 = it; it.toIntOrNull()?.let { v -> current = a.copy(hourOrSeconds = v) } }, label = { Text(if (a.mode == "ALARM") "Hour (0-23)" else "Seconds") }, singleLine = true, modifier = Modifier.weight(1f))
                            if (a.mode == "ALARM") {
                                OutlinedTextField(value = p2, onValueChange = { p2 = it; it.toIntOrNull()?.let { v -> current = a.copy(minute = v) } }, label = { Text("Minute (0-59)") }, singleLine = true, modifier = Modifier.weight(1f))
                            }
                        }
                    }
                    is ActionBlock.GetLocation -> {
                        ToggleRow("Include Reverse-Geocoded Address", a.includeAddress) { current = a.copy(includeAddress = it) }
                        Text("Outputs JSON and sets %lat, %lon, %address.", style = MaterialTheme.typography.labelSmall)
                    }
                    is ActionBlock.GetDeviceDetails -> {
                        OptionChipsRow(listOf("BATTERY", "WIFI_SSID", "MODEL", "ANDROID_VERSION", "STORAGE_FREE_MB", "IP_ADDRESS", "SCREEN_BRIGHTNESS"), a.metric) { current = a.copy(metric = it) }
                    }
                    is ActionBlock.RunTaskerTask -> {
                        OutlinedTextField(value = a.taskName, onValueChange = { current = a.copy(taskName = it) }, label = { Text("Tasker Task Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = a.par1Expr, onValueChange = { current = a.copy(par1Expr = it) }, label = { Text("%par1 Expression") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        MagicTokenRow(upstreamBlocks) { tok -> current = a.copy(par1Expr = a.par1Expr + tok) }
                        OutlinedTextField(value = a.par2Expr, onValueChange = { current = a.copy(par2Expr = it) }, label = { Text("%par2 Expression (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    is ActionBlock.MacroDroidTrigger -> {
                        OptionChipsRow(listOf("WEBHOOK", "INTENT"), a.mode) { current = a.copy(mode = it) }
                        OutlinedTextField(
                            value = a.targetExpr,
                            onValueChange = { current = a.copy(targetExpr = it) },
                            label = { Text(if (a.mode == "WEBHOOK") "MacroDroid Webhook URL" else "Intent Action Name") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(value = a.payloadExpr, onValueChange = { current = a.copy(payloadExpr = it) }, label = { Text("Payload / Input") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        MagicTokenRow(upstreamBlocks) { tok -> current = a.copy(payloadExpr = a.payloadExpr + tok) }
                    }
                    is ActionBlock.SetPowerSaving -> {
                        ToggleRow("Enable Battery Saver", a.enabled) { current = a.copy(enabled = it) }
                    }
                    is ActionBlock.SetDarkTheme -> {
                        OptionChipsRow(listOf("ON", "OFF", "TOGGLE"), a.mode) { current = a.copy(mode = it) }
                    }
                    is ActionBlock.SetAutoBrightness -> {
                        OptionChipsRow(listOf("ON", "OFF", "TOGGLE"), a.mode) { current = a.copy(mode = it) }
                    }
                    is ActionBlock.SetCaffeinate -> {
                        ToggleRow("Keep screen awake", a.enabled) { current = a.copy(enabled = it) }
                        if (a.enabled) {
                            Text("Duration: ${a.durationMinutes} min")
                            Slider(
                                value = a.durationMinutes.toFloat(),
                                onValueChange = { current = a.copy(durationMinutes = it.toInt()) },
                                valueRange = 5f..180f
                            )
                        }
                    }
                    is ActionBlock.SetDeviceEffects -> {
                        ToggleRow("Enable display effects", a.enabled) { current = a.copy(enabled = it) }
                        if (a.enabled) {
                            ToggleRow("Grayscale screen", a.grayscale) { current = a.copy(grayscale = it) }
                            ToggleRow("Dim wallpaper", a.dimWallpaper) { current = a.copy(dimWallpaper = it) }
                            ToggleRow("Suppress always-on display", a.suppressAmbient) { current = a.copy(suppressAmbient = it) }
                            ToggleRow("Dark theme", a.nightMode) { current = a.copy(nightMode = it) }
                        }
                    }
                    is ActionBlock.SetChargingMode -> {
                        OptionChipsRow(listOf("OFF", "ADAPTIVE", "LIMITED"), a.mode) { current = a.copy(mode = it) }
                    }
                    is ActionBlock.SetCustomSetting -> {
                        OptionChipsRow(listOf("SYSTEM", "SECURE", "GLOBAL"), a.table) { current = a.copy(table = it) }
                        OutlinedTextField(value = a.key, onValueChange = { current = a.copy(key = it) }, label = { Text("Setting key (e.g. show_touches)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = a.valueExpr, onValueChange = { current = a.copy(valueExpr = it) }, label = { Text("Value") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        MagicTokenRow(upstreamBlocks) { tok -> current = a.copy(valueExpr = a.valueExpr + tok) }
                    }
                    is ActionBlock.FreezeApps -> {
                        OptionChipsRow(listOf("FREEZE", "UNFREEZE"), a.mode) { current = a.copy(mode = it) }
                        OutlinedTextField(value = a.packagesExpr, onValueChange = { current = a.copy(packagesExpr = it) }, label = { Text("Package names (comma-separated)") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                        OutlinedButton(onClick = { showAppPicker = true }, modifier = Modifier.fillMaxWidth()) { Text("Append installed app") }
                    }
                    is ActionBlock.SetKeyboard -> {
                        OutlinedTextField(value = a.imeIdExpr, onValueChange = { current = a.copy(imeIdExpr = it) }, label = { Text("Keyboard IME ID (pkg/.Service)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    is ActionBlock.LaunchActivity -> {
                        OutlinedTextField(value = a.packageName, onValueChange = { current = a.copy(packageName = it) }, label = { Text("Package name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedButton(onClick = { showAppPicker = true }, modifier = Modifier.fillMaxWidth()) { Text("Pick installed app") }
                        OutlinedTextField(value = a.className, onValueChange = { current = a.copy(className = it) }, label = { Text("Activity class (e.g. .MainActivity)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        ToggleRow("Launch with root (for unexported activities)", a.useRoot) { current = a.copy(useRoot = it) }
                    }
                    is ActionBlock.SystemQuickAction -> {
                        OptionChipsRow(
                            listOf("SCREEN_OFF", "TAKE_SCREENSHOT", "SPLIT_SCREEN", "OPEN_CAMERA", "OPEN_VIDEO_CAMERA", "OPEN_QR_SCANNER", "OPEN_NOW_PLAYING", "LIKE_CURRENT_SONG", "PIN_APP", "CIRCLE_TO_SEARCH"),
                            a.action
                        ) { current = a.copy(action = it) }
                    }
                    else -> Text(a.label)
                }
            }
        },
        confirmButton = { Button(onClick = { onSave(current) }) { Text("Apply") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )

    if (showAppPicker) {
        AppPickerDialog(onDismiss = { showAppPicker = false }) { app ->
            when (val a = current) {
                is ActionBlock.LaunchApp -> current = a.copy(packageName = app.packageName)
                is ActionBlock.LaunchActivity -> current = a.copy(packageName = app.packageName)
                is ActionBlock.FreezeApps -> {
                    val next = if (a.packagesExpr.isBlank()) app.packageName else "${a.packagesExpr}, ${app.packageName}"
                    current = a.copy(packagesExpr = next)
                }
                else -> Unit
            }
            showAppPicker = false
        }
    }

    if (showPluginPicker) {
        TaskerPluginPickerDialog(onDismiss = { showPluginPicker = false }) { plugin ->
            val a = current
            if (a is ActionBlock.TaskerPlugin) {
                current = a.copy(
                    pluginPackage = plugin.packageName,
                    pluginClass = plugin.activityClass,
                    blurb = plugin.label
                )
            }
            showPluginPicker = false
        }
    }

    if (showWorkflowPicker) {
        val allWfs = RelayApplication.instance.repository.workflows.value
        AlertDialog(
            onDismissRequest = { showWorkflowPicker = false },
            title = { Text("Select Target Workflow") },
            text = {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    itemsIndexed(allWfs, key = { _, wfItem -> wfItem.id }, contentType = { _, _ -> "wf_pick" }) { _, wfItem ->
                        FilledTonalButton(
                            onClick = {
                                val a = current
                                if (a is ActionBlock.RunWorkflow) {
                                    current = a.copy(workflowId = wfItem.id, workflowName = wfItem.name)
                                }
                                showWorkflowPicker = false
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(wfItem.name) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { showWorkflowPicker = false }) { Text("Cancel") } }
        )
    }
}
