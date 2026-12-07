package com.relay.automation.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.relay.automation.model.ActionBlock
import com.relay.automation.model.ConstraintSpec
import com.relay.automation.model.TriggerSpec

private val magicTokens = listOf("@prev", "%battery", "%time", "%wifi_ssid", "%share_input", "%clipboard")

@Composable
private fun MagicTokenRow(onInsert: (String) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        magicTokens.forEach { tok ->
            AssistChip(
                onClick = { onInsert(tok) },
                label = { Text(tok, style = MaterialTheme.typography.labelSmall) }
            )
        }
    }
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
                label = { Text(opt) }
            )
        }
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
    var current by remember(initial) { mutableStateOf(initial) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit Trigger") },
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
                        ToggleRow("Trigger on Connect (off = Disconnect)", t.onConnect) {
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
                        ToggleRow("Trigger on Connect (off = Disconnect)", t.onConnect) {
                            current = t.copy(onConnect = it)
                        }
                    }
                    is TriggerSpec.ChargingState -> {
                        ToggleRow("Plugged In (off = Unplugged)", t.pluggedIn) {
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
                        ToggleRow("Trigger when Below or Equal", t.below) {
                            current = t.copy(below = it)
                        }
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
                        ToggleRow("Trigger on Enter (off = Exit)", t.onEnter) {
                            current = t.copy(onEnter = it)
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
                    is TriggerSpec.AppLaunched -> {
                        OutlinedTextField(
                            value = t.packageName,
                            onValueChange = { current = t.copy(packageName = it) },
                            label = { Text("Package Name (blank = any app)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    is TriggerSpec.NotificationReceived -> {
                        OutlinedTextField(
                            value = t.packageFilter,
                            onValueChange = { current = t.copy(packageFilter = it) },
                            label = { Text("App Package Filter (blank = any)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = t.textContains,
                            onValueChange = { current = t.copy(textContains = it) },
                            label = { Text("Notification Text Contains") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    is TriggerSpec.IntentReceived -> {
                        OutlinedTextField(
                            value = t.actionName,
                            onValueChange = { current = t.copy(actionName = it) },
                            label = { Text("Broadcast Intent Action") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    else -> Text(t.summary)
                }
            }
        },
        confirmButton = { Button(onClick = { onSave(current) }) { Text("Apply") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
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
        title = { Text("Edit Constraint") },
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
                            label = { Text("Right Expression") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        },
        confirmButton = { Button(onClick = { onSave(current) }) { Text("Apply") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun ActionEditorDialog(
    initial: ActionBlock,
    onDismiss: () -> Unit,
    onSave: (ActionBlock) -> Unit
) {
    var current by remember(initial) { mutableStateOf(initial) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit Action Block") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when (val a = current) {
                    is ActionBlock.SetVariable -> {
                        OutlinedTextField(value = a.name, onValueChange = { current = a.copy(name = it) }, label = { Text("Variable Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = a.valueExpr, onValueChange = { current = a.copy(valueExpr = it) }, label = { Text("Value Expression") }, modifier = Modifier.fillMaxWidth())
                        MagicTokenRow { tok -> current = a.copy(valueExpr = a.valueExpr + tok) }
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
                        MagicTokenRow { tok -> current = a.copy(textExpr = a.textExpr + tok) }
                    }
                    is ActionBlock.HttpRequest -> {
                        OptionChipsRow(listOf("GET", "POST", "PUT", "DELETE"), a.method) { current = a.copy(method = it) }
                        OutlinedTextField(value = a.urlExpr, onValueChange = { current = a.copy(urlExpr = it) }, label = { Text("URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = a.bodyExpr, onValueChange = { current = a.copy(bodyExpr = it) }, label = { Text("JSON Body (optional)") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                        MagicTokenRow { tok -> current = a.copy(urlExpr = a.urlExpr + tok) }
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
                        MagicTokenRow { tok -> current = a.copy(expression = a.expression + tok) }
                    }
                    is ActionBlock.ClipboardAction -> {
                        ToggleRow("Write to Clipboard (off = Read)", a.write) { current = a.copy(write = it) }
                        if (a.write) {
                            OutlinedTextField(value = a.textExpr, onValueChange = { current = a.copy(textExpr = it) }, label = { Text("Text to Copy") }, modifier = Modifier.fillMaxWidth())
                            MagicTokenRow { tok -> current = a.copy(textExpr = a.textExpr + tok) }
                        }
                    }
                    is ActionBlock.LaunchApp -> {
                        OutlinedTextField(value = a.packageName, onValueChange = { current = a.copy(packageName = it) }, label = { Text("App Package Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    is ActionBlock.OpenUrl -> {
                        OutlinedTextField(value = a.urlExpr, onValueChange = { current = a.copy(urlExpr = it) }, label = { Text("URL / Deep Link") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        MagicTokenRow { tok -> current = a.copy(urlExpr = a.urlExpr + tok) }
                    }
                    is ActionBlock.SendIntent -> {
                        OutlinedTextField(value = a.action, onValueChange = { current = a.copy(action = it) }, label = { Text("Intent Action") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = a.packageName, onValueChange = { current = a.copy(packageName = it) }, label = { Text("Target Package (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = a.dataUriExpr, onValueChange = { current = a.copy(dataUriExpr = it) }, label = { Text("Data URI (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        ToggleRow("Send Broadcast (off = Start Activity)", a.broadcast) { current = a.copy(broadcast = it) }
                    }
                    is ActionBlock.ShowNotification -> {
                        OutlinedTextField(value = a.titleExpr, onValueChange = { current = a.copy(titleExpr = it) }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = a.bodyExpr, onValueChange = { current = a.copy(bodyExpr = it) }, label = { Text("Body") }, modifier = Modifier.fillMaxWidth())
                        MagicTokenRow { tok -> current = a.copy(bodyExpr = a.bodyExpr + tok) }
                    }
                    is ActionBlock.ShowToast -> {
                        OutlinedTextField(value = a.messageExpr, onValueChange = { current = a.copy(messageExpr = it) }, label = { Text("Toast Message") }, modifier = Modifier.fillMaxWidth())
                        MagicTokenRow { tok -> current = a.copy(messageExpr = a.messageExpr + tok) }
                    }
                    is ActionBlock.ShareOutput -> {
                        OutlinedTextField(value = a.textExpr, onValueChange = { current = a.copy(textExpr = it) }, label = { Text("Text to Share") }, modifier = Modifier.fillMaxWidth())
                        MagicTokenRow { tok -> current = a.copy(textExpr = a.textExpr + tok) }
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
                        OptionChipsRow(listOf("MOBILE_DATA", "AIRPLANE", "NFC", "LOCATION"), a.target) { current = a.copy(target = it) }
                        ToggleRow("Enable", a.enable) { current = a.copy(enable = it) }
                    }
                    is ActionBlock.TaskerPlugin -> {
                        OutlinedTextField(value = a.pluginPackage, onValueChange = { current = a.copy(pluginPackage = it) }, label = { Text("Plugin Package") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = a.pluginClass, onValueChange = { current = a.copy(pluginClass = it) }, label = { Text("Plugin Receiver Class (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = a.blurb, onValueChange = { current = a.copy(blurb = it) }, label = { Text("Label / Blurb") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    is ActionBlock.RunJavaScript -> {
                        OutlinedTextField(value = a.script, onValueChange = { current = a.copy(script = it) }, label = { Text("JavaScript (uses input & vars)") }, minLines = 4, maxLines = 8, modifier = Modifier.fillMaxWidth())
                    }
                    is ActionBlock.ShowOverlayScene -> {
                        OutlinedTextField(value = a.titleExpr, onValueChange = { current = a.copy(titleExpr = it) }, label = { Text("Overlay Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = a.bodyExpr, onValueChange = { current = a.copy(bodyExpr = it) }, label = { Text("Overlay Body") }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = a.buttonLabel, onValueChange = { current = a.copy(buttonLabel = it) }, label = { Text("Button Label") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        MagicTokenRow { tok -> current = a.copy(bodyExpr = a.bodyExpr + tok) }
                    }
                    is ActionBlock.RootShell -> {
                        OutlinedTextField(value = a.commandExpr, onValueChange = { current = a.copy(commandExpr = it) }, label = { Text("Root Command (su -c)") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                    }
                    else -> Text(a.label)
                }
            }
        },
        confirmButton = { Button(onClick = { onSave(current) }) { Text("Apply") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
