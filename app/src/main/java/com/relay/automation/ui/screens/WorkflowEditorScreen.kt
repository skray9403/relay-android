package com.relay.automation.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.relay.automation.model.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkflowEditorScreen(
    initial: Workflow,
    onSave: (Workflow) -> Unit,
    onDelete: (String) -> Unit,
    onTestRun: (Workflow) -> Unit,
    onBack: () -> Unit
) {
    var wf by remember(initial.id) { mutableStateOf(initial) }
    var showTriggerPicker by remember { mutableStateOf(false) }
    var showConstraintPicker by remember { mutableStateOf(false) }
    var showActionPicker by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Edit Automation") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { onTestRun(wf) }) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = "Test run")
                    }
                    IconButton(onClick = { onDelete(wf.id) }) {
                        Icon(Icons.Rounded.Delete, contentDescription = "Delete")
                    }
                    TextButton(onClick = { onSave(wf) }) { Text("Save") }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                OutlinedTextField(
                    value = wf.name,
                    onValueChange = { wf = wf.copy(name = it) },
                    label = { Text("Workflow Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WorkflowKind.entries.forEach { kind ->
                        FilterChip(
                            selected = wf.kind == kind,
                            onClick = { wf = wf.copy(kind = kind) },
                            label = { Text(kind.name) }
                        )
                    }
                }
            }

            // Triggers Section
            item {
                SectionHeader("Triggers (When)", onAdd = { showTriggerPicker = true })
            }
            itemsIndexed(wf.triggers) { idx, trig ->
                BlockCard(
                    title = trig.summary,
                    subtitle = "Trigger #${idx + 1}",
                    onRemove = { wf = wf.copy(triggers = wf.triggers.toMutableList().apply { removeAt(idx) }) }
                )
            }

            // Constraints Section
            item {
                SectionHeader("Constraints (Only If)", onAdd = { showConstraintPicker = true })
            }
            itemsIndexed(wf.constraints) { idx, c ->
                BlockCard(
                    title = c.summary,
                    subtitle = "Constraint Guard",
                    onRemove = { wf = wf.copy(constraints = wf.constraints.toMutableList().apply { removeAt(idx) }) }
                )
            }

            // Action Stack Section (Magic Variables Flow)
            item {
                SectionHeader("Action Stack (@prev Magic Variables)", onAdd = { showActionPicker = true })
            }
            itemsIndexed(wf.actions) { idx, act ->
                BlockCard(
                    title = "${idx + 1}. ${act.label}",
                    subtitle = "Phase ${act.phase} • Outputs to @prev",
                    onRemove = { wf = wf.copy(actions = wf.actions.toMutableList().apply { removeAt(idx) }) }
                )
            }
        }
    }

    if (showTriggerPicker) {
        val options: List<Pair<String, TriggerSpec>> = listOf(
            "Manual / Widget" to TriggerSpec.Manual(),
            "Share Sheet (Text/URL/File)" to TriggerSpec.ShareSheet(),
            "Quick Settings Tile" to TriggerSpec.QuickTile(),
            "Wi-Fi Connected (Any)" to TriggerSpec.WifiState(onConnect = true),
            "Bluetooth Connected" to TriggerSpec.BluetoothDevice(onConnect = true),
            "Charger Connected" to TriggerSpec.ChargingState(pluggedIn = true),
            "Battery ≤ 20%" to TriggerSpec.BatteryLevel(thresholdPercent = 20, below = true),
            "Daily Schedule (22:00)" to TriggerSpec.TimeSchedule(hour = 22, minute = 0),
            "Boot Completed" to TriggerSpec.BootCompleted(),
            "Phase 2: App Opened" to TriggerSpec.AppLaunched(packageName = ""),
            "Phase 2: Notification Received" to TriggerSpec.NotificationReceived()
        )
        PickerDialog("Add Trigger", options.map { it.first }, onDismiss = { showTriggerPicker = false }) { idx ->
            wf = wf.copy(triggers = wf.triggers + options[idx].second)
            showTriggerPicker = false
        }
    }

    if (showConstraintPicker) {
        val options: List<Pair<String, ConstraintSpec>> = listOf(
            "Night Window (22:00–07:00)" to ConstraintSpec.TimeWindow(startHour = 22, endHour = 7),
            "Battery 0%–30%" to ConstraintSpec.BatteryRange(minPercent = 0, maxPercent = 30),
            "Device is Charging" to ConstraintSpec.ChargingRequired(mustBeCharging = true),
            "Wi-Fi Connected" to ConstraintSpec.WifiConnected(mustBeConnected = true),
            "Screen is Off" to ConstraintSpec.ScreenState(screenOn = false),
            "Variable Check (%mode == work)" to ConstraintSpec.VariableCheck()
        )
        PickerDialog("Add Constraint", options.map { it.first }, onDismiss = { showConstraintPicker = false }) { idx ->
            wf = wf.copy(constraints = wf.constraints + options[idx].second)
            showConstraintPicker = false
        }
    }

    if (showActionPicker) {
        val options: List<Pair<String, ActionBlock>> = listOf(
            "P1: Set Ringer -> Vibrate" to ActionBlock.SetRingerMode(mode = "VIBRATE"),
            "P1: Set DND -> Priority" to ActionBlock.SetDnd(mode = "PRIORITY"),
            "P1: Set Media Volume 50%" to ActionBlock.SetVolume(stream = "MEDIA", percent = 50),
            "P1: Toggle Flashlight" to ActionBlock.ToggleFlashlight(state = "TOGGLE"),
            "P1: Media Play/Pause" to ActionBlock.MediaControl(command = "PLAY_PAUSE"),
            "P1: HTTP GET (httpbin.org/get)" to ActionBlock.HttpRequest(),
            "P1: JSON Extract ('url')" to ActionBlock.JsonExtract(),
            "P1: Text Uppercase (@prev)" to ActionBlock.TextTransform(operation = "UPPER"),
            "P1: Math Calculate (@prev * 2)" to ActionBlock.MathEval(),
            "P1: Copy @prev to Clipboard" to ActionBlock.ClipboardAction(write = true),
            "P1: Ask for Input" to ActionBlock.AskInput(),
            "P1: Choose from Menu" to ActionBlock.ChooseMenu(),
            "P1: Show Notification (@prev)" to ActionBlock.ShowNotification(),
            "P1: Show Toast (@prev)" to ActionBlock.ShowToast(),
            "P1: Send Broadcast Intent" to ActionBlock.SendIntent(),
            "P2: UI Read Screen Text" to ActionBlock.UiReadText(),
            "P2: UI Global Action (Screenshot)" to ActionBlock.UiGlobalAction(action = "SCREENSHOT"),
            "P2: Dismiss Notifications" to ActionBlock.NotificationAction(dismiss = true),
            "P2: Shizuku Toggle Mobile Data" to ActionBlock.ShizukuToggleRadio(target = "MOBILE_DATA", enable = true),
            "P2: Shizuku Shell Command" to ActionBlock.ShizukuShell(),
            "P3: Run JavaScript (Rhino)" to ActionBlock.RunJavaScript(),
            "P3: Show Floating Overlay Scene" to ActionBlock.ShowOverlayScene(),
            "P3: Fire Tasker/Locale Plugin" to ActionBlock.TaskerPlugin(),
            "P3: Root Shell (su -c)" to ActionBlock.RootShell()
        )
        PickerDialog("Add Action Block", options.map { it.first }, onDismiss = { showActionPicker = false }) { idx ->
            wf = wf.copy(actions = wf.actions + options[idx].second)
            showActionPicker = false
        }
    }
}

@Composable
private fun SectionHeader(title: String, onAdd: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        FilledTonalButton(onClick = onAdd, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Add")
        }
    }
}

@Composable
private fun BlockCard(title: String, subtitle: String, onRemove: () -> Unit) {
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = onRemove) {
                Icon(Icons.Rounded.Delete, contentDescription = "Remove block")
            }
        }
    }
}

@Composable
private fun PickerDialog(
    title: String,
    items: List<String>,
    onDismiss: () -> Unit,
    onSelect: (Int) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            LazyColumn(
                modifier = Modifier.heightIn(max = 360.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                itemsIndexed(items) { idx, label ->
                    FilledTonalButton(
                        onClick = { onSelect(idx) },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(label) }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}
