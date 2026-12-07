package com.relay.automation.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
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
    var showActionPickerForExit by remember { mutableStateOf<Boolean?>(null) }

    var editingTriggerIdx by remember { mutableStateOf<Int?>(null) }
    var editingConstraintIdx by remember { mutableStateOf<Int?>(null) }
    var editingActionTarget by remember { mutableStateOf<Pair<Boolean, Int>?>(null) } // (isExit, index)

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
            item { SectionHeader("Triggers (Tap to Edit)", onAdd = { showTriggerPicker = true }) }
            itemsIndexed(wf.triggers) { idx, trig ->
                BlockCard(
                    title = trig.summary,
                    subtitle = "Trigger #${idx + 1} • Tap to configure",
                    onClick = { editingTriggerIdx = idx },
                    onRemove = { wf = wf.copy(triggers = wf.triggers.toMutableList().apply { removeAt(idx) }) }
                )
            }

            // Constraints Section
            item { SectionHeader("Constraints (Only If)", onAdd = { showConstraintPicker = true }) }
            itemsIndexed(wf.constraints) { idx, c ->
                BlockCard(
                    title = c.summary,
                    subtitle = "Constraint Guard • Tap to configure",
                    onClick = { editingConstraintIdx = idx },
                    onRemove = { wf = wf.copy(constraints = wf.constraints.toMutableList().apply { removeAt(idx) }) }
                )
            }

            // Enter Actions Section
            item { SectionHeader("Action Stack (@prev Magic Variables)", onAdd = { showActionPickerForExit = false }) }
            itemsIndexed(wf.actions) { idx, act ->
                BlockCard(
                    title = "${idx + 1}. ${act.label}",
                    subtitle = "Phase ${act.phase} • Tap to edit • Outputs to @prev",
                    onClick = { editingActionTarget = false to idx },
                    onMoveUp = if (idx > 0) {
                        {
                            val list = wf.actions.toMutableList()
                            val item = list.removeAt(idx)
                            list.add(idx - 1, item)
                            wf = wf.copy(actions = list)
                        }
                    } else null,
                    onMoveDown = if (idx < wf.actions.lastIndex) {
                        {
                            val list = wf.actions.toMutableList()
                            val item = list.removeAt(idx)
                            list.add(idx + 1, item)
                            wf = wf.copy(actions = list)
                        }
                    } else null,
                    onRemove = { wf = wf.copy(actions = wf.actions.toMutableList().apply { removeAt(idx) }) }
                )
            }

            // Exit Actions Section (Tasker / Pixel Rules style)
            item { SectionHeader("Exit Actions (When State Ends)", onAdd = { showActionPickerForExit = true }) }
            itemsIndexed(wf.exitActions) { idx, act ->
                BlockCard(
                    title = "${idx + 1}. ${act.label}",
                    subtitle = "Exit Phase ${act.phase} • Tap to edit",
                    onClick = { editingActionTarget = true to idx },
                    onRemove = { wf = wf.copy(exitActions = wf.exitActions.toMutableList().apply { removeAt(idx) }) }
                )
            }
        }
    }

    // Inline Editors
    editingTriggerIdx?.let { idx ->
        wf.triggers.getOrNull(idx)?.let { trig ->
            TriggerEditorDialog(
                initial = trig,
                onDismiss = { editingTriggerIdx = null },
                onSave = { updated ->
                    val list = wf.triggers.toMutableList().apply { set(idx, updated) }
                    wf = wf.copy(triggers = list)
                    editingTriggerIdx = null
                }
            )
        }
    }

    editingConstraintIdx?.let { idx ->
        wf.constraints.getOrNull(idx)?.let { c ->
            ConstraintEditorDialog(
                initial = c,
                onDismiss = { editingConstraintIdx = null },
                onSave = { updated ->
                    val list = wf.constraints.toMutableList().apply { set(idx, updated) }
                    wf = wf.copy(constraints = list)
                    editingConstraintIdx = null
                }
            )
        }
    }

    editingActionTarget?.let { (isExit, idx) ->
        val source = if (isExit) wf.exitActions else wf.actions
        source.getOrNull(idx)?.let { act ->
            ActionEditorDialog(
                initial = act,
                onDismiss = { editingActionTarget = null },
                onSave = { updated ->
                    val list = source.toMutableList().apply { set(idx, updated) }
                    wf = if (isExit) wf.copy(exitActions = list) else wf.copy(actions = list)
                    editingActionTarget = null
                }
            )
        }
    }

    // Pickers
    if (showTriggerPicker) {
        val options: List<Pair<String, TriggerSpec>> = listOf(
            "Manual / Widget" to TriggerSpec.Manual(),
            "Share Sheet (Text/URL/File)" to TriggerSpec.ShareSheet(),
            "Quick Settings Tile" to TriggerSpec.QuickTile(),
            "Daily Time Schedule (AlarmManager)" to TriggerSpec.TimeSchedule(hour = 22, minute = 0),
            "Geofence Location (Enter/Exit)" to TriggerSpec.Geofence(label = "Home"),
            "Wi-Fi Connected (Any/SSID)" to TriggerSpec.WifiState(onConnect = true),
            "Bluetooth Device Connected" to TriggerSpec.BluetoothDevice(onConnect = true),
            "Charger Connected" to TriggerSpec.ChargingState(pluggedIn = true),
            "Battery ≤ 20%" to TriggerSpec.BatteryLevel(thresholdPercent = 20, below = true),
            "Boot Completed" to TriggerSpec.BootCompleted(),
            "Phase 2: App Opened" to TriggerSpec.AppLaunched(packageName = ""),
            "Phase 2: Notification Received" to TriggerSpec.NotificationReceived()
        )
        PickerDialog("Add Trigger", options.map { it.first }, onDismiss = { showTriggerPicker = false }) { idx ->
            val newIdx = wf.triggers.size
            wf = wf.copy(triggers = wf.triggers + options[idx].second)
            showTriggerPicker = false
            editingTriggerIdx = newIdx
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
            val newIdx = wf.constraints.size
            wf = wf.copy(constraints = wf.constraints + options[idx].second)
            showConstraintPicker = false
            editingConstraintIdx = newIdx
        }
    }

    showActionPickerForExit?.let { isExit ->
        val options: List<Pair<String, ActionBlock>> = listOf(
            "P1: Set Variable (%var)" to ActionBlock.SetVariable(),
            "P1: Set Ringer -> Vibrate" to ActionBlock.SetRingerMode(mode = "VIBRATE"),
            "P1: Set DND -> Priority" to ActionBlock.SetDnd(mode = "PRIORITY"),
            "P1: Set Volume" to ActionBlock.SetVolume(stream = "MEDIA", percent = 50),
            "P1: Set Brightness" to ActionBlock.SetBrightness(percent = 50),
            "P1: Toggle Flashlight" to ActionBlock.ToggleFlashlight(state = "TOGGLE"),
            "P1: Media Play/Pause" to ActionBlock.MediaControl(command = "PLAY_PAUSE"),
            "P1: Vibrate" to ActionBlock.Vibrate(durationMs = 200L),
            "P1: Speak Text (TTS)" to ActionBlock.SpeakText(),
            "P1: HTTP Request" to ActionBlock.HttpRequest(),
            "P1: JSON Extract" to ActionBlock.JsonExtract(),
            "P1: Text Transform" to ActionBlock.TextTransform(operation = "UPPER"),
            "P1: Math Calculate" to ActionBlock.MathEval(),
            "P1: Clipboard Copy/Read" to ActionBlock.ClipboardAction(write = true),
            "P1: Ask for Input" to ActionBlock.AskInput(),
            "P1: Choose from Menu" to ActionBlock.ChooseMenu(),
            "P1: Launch App" to ActionBlock.LaunchApp(),
            "P1: Open URL" to ActionBlock.OpenUrl(),
            "P1: Show Notification" to ActionBlock.ShowNotification(),
            "P1: Show Toast" to ActionBlock.ShowToast(),
            "P1: Send Broadcast Intent" to ActionBlock.SendIntent(),
            "P1: Wait / Delay" to ActionBlock.WaitDelay(),
            "P2: UI Tap / Click Text" to ActionBlock.UiTap(),
            "P2: UI Read Screen Text" to ActionBlock.UiReadText(),
            "P2: UI Global Action" to ActionBlock.UiGlobalAction(action = "SCREENSHOT"),
            "P2: Notification Dismiss / Reply" to ActionBlock.NotificationAction(dismiss = true),
            "P2: Shizuku Toggle Radio" to ActionBlock.ShizukuToggleRadio(target = "MOBILE_DATA", enable = true),
            "P2: Shizuku Shell Command" to ActionBlock.ShizukuShell(),
            "P3: Run JavaScript (Rhino)" to ActionBlock.RunJavaScript(),
            "P3: Show Floating Overlay Scene" to ActionBlock.ShowOverlayScene(),
            "P3: Fire Tasker/Locale Plugin" to ActionBlock.TaskerPlugin(),
            "P3: Root Shell (su -c)" to ActionBlock.RootShell()
        )
        PickerDialog(
            title = if (isExit) "Add Exit Action" else "Add Action Block",
            items = options.map { it.first },
            onDismiss = { showActionPickerForExit = null }
        ) { idx ->
            val newBlock = options[idx].second
            val newIdx = if (isExit) wf.exitActions.size else wf.actions.size
            wf = if (isExit) wf.copy(exitActions = wf.exitActions + newBlock) else wf.copy(actions = wf.actions + newBlock)
            showActionPickerForExit = null
            editingActionTarget = isExit to newIdx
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
private fun BlockCard(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    onMoveUp: (() -> Unit)? = null,
    onMoveDown: (() -> Unit)? = null,
    onRemove: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (onMoveUp != null) {
                IconButton(onClick = onMoveUp, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = "Move up")
                }
            }
            if (onMoveDown != null) {
                IconButton(onClick = onMoveDown, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Move down")
                }
            }
            IconButton(onClick = onRemove, modifier = Modifier.size(36.dp)) {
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
