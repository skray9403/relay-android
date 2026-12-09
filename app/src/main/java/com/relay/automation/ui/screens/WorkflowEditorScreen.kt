package com.relay.automation.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.relay.automation.RelayApplication
import com.relay.automation.engine.DebugStepSnapshot
import com.relay.automation.model.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkflowEditorScreen(
    initial: Workflow,
    onSave: (Workflow) -> Unit,
    onDelete: (String) -> Unit,
    onTestRun: (Workflow) -> Unit,
    onShare: (Workflow) -> Unit = {},
    onBack: () -> Unit
) {
    var wf by remember(initial.id) { mutableStateOf(initial) }
    var showTriggerPicker by remember { mutableStateOf(false) }
    var showConstraintPicker by remember { mutableStateOf(false) }
    var showActionPickerForExit by remember { mutableStateOf<Boolean?>(null) }

    var editingTriggerIdx by remember { mutableStateOf<Int?>(null) }
    var editingConstraintIdx by remember { mutableStateOf<Int?>(null) }
    var editingActionTarget by remember { mutableStateOf<Pair<Boolean, Int>?>(null) }

    val debugScope = rememberCoroutineScope()
    var debugSnapshot by remember { mutableStateOf<DebugStepSnapshot?>(null) }
    var debugGate by remember { mutableStateOf<CompletableDeferred<Boolean>?>(null) }
    var debugJob by remember { mutableStateOf<Job?>(null) }

    fun startStepDebug() {
        debugJob?.cancel()
        debugGate?.complete(false)
        debugJob = debugScope.launch {
            RelayApplication.instance.runner.runDebug(wf) { snap ->
                debugSnapshot = snap
                if (snap.status == "READY") {
                    val gate = CompletableDeferred<Boolean>()
                    debugGate = gate
                    gate.await()
                } else {
                    debugGate = null
                    false
                }
            }
        }
    }

    fun closeStepDebug() {
        debugGate?.complete(false)
        debugGate = null
        debugJob?.cancel()
        debugJob = null
        debugSnapshot = null
    }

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
                    IconButton(onClick = { startStepDebug() }) {
                        Icon(Icons.Rounded.BugReport, contentDescription = "Step debugger")
                    }
                    IconButton(onClick = { onShare(wf) }) {
                        Icon(Icons.Rounded.Share, contentDescription = "Share .relay JSON")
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

            item { SectionHeader("Triggers (Tap to Edit)", onAdd = { showTriggerPicker = true }) }
            itemsIndexed(wf.triggers) { idx, trig ->
                BlockCard(
                    title = trig.summary,
                    subtitle = "Trigger #${idx + 1} • Tap to configure",
                    onClick = { editingTriggerIdx = idx },
                    onRemove = { wf = wf.copy(triggers = wf.triggers.toMutableList().apply { removeAt(idx) }) }
                )
            }

            item { SectionHeader("Constraints (Only If)", onAdd = { showConstraintPicker = true }) }
            itemsIndexed(wf.constraints) { idx, c ->
                BlockCard(
                    title = c.summary,
                    subtitle = "Constraint Guard • Tap to configure",
                    onClick = { editingConstraintIdx = idx },
                    onRemove = { wf = wf.copy(constraints = wf.constraints.toMutableList().apply { removeAt(idx) }) }
                )
            }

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

    debugSnapshot?.let { snap ->
        StepDebuggerDialog(
            snapshot = snap,
            onStepNext = {
                val gate = debugGate
                debugGate = null
                gate?.complete(true)
            },
            onClose = { closeStepDebug() }
        )
    }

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
                upstreamBlocks = source.take(idx),
                onDismiss = { editingActionTarget = null },
                onSave = { updated ->
                    val list = source.toMutableList().apply { set(idx, updated) }
                    wf = if (isExit) wf.copy(exitActions = list) else wf.copy(actions = list)
                    editingActionTarget = null
                }
            )
        }
    }

    if (showTriggerPicker) {
        val options: List<Pair<String, TriggerSpec>> = listOf(
            "Manual / Widget" to TriggerSpec.Manual(),
            "Share Sheet (Text/URL/File)" to TriggerSpec.ShareSheet(),
            "Quick Settings Tile (#1–#3)" to TriggerSpec.QuickTile(),
            "HTTP Webhook (:8765/run/...)" to TriggerSpec.Webhook(),
            "NFC Tag Scan" to TriggerSpec.NfcTag(),
            "Daily Time Schedule (AlarmManager)" to TriggerSpec.TimeSchedule(hour = 22, minute = 0),
            "Geofence Location (Enter/Exit)" to TriggerSpec.Geofence(label = "Home"),
            "Wi-Fi Connected (Any/SSID)" to TriggerSpec.WifiState(onConnect = true),
            "Bluetooth Device Connected" to TriggerSpec.BluetoothDevice(onConnect = true),
            "Charger Connected" to TriggerSpec.ChargingState(pluggedIn = true),
            "Battery ≤ 20%" to TriggerSpec.BatteryLevel(thresholdPercent = 20, below = true),
            "Screen Event (On / Off / Unlock)" to TriggerSpec.ScreenEvent(event = "SCREEN_ON"),
            "Boot Completed" to TriggerSpec.BootCompleted(),
            "Phase 2: App Opened" to TriggerSpec.AppLaunched(packageName = ""),
            "Phase 2: Notification Received" to TriggerSpec.NotificationReceived(),
            "Phase 3: Broadcast Intent Received" to TriggerSpec.IntentReceived()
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
        val options = actionCatalog()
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
private fun StepDebuggerDialog(
    snapshot: DebugStepSnapshot,
    onStepNext: () -> Unit,
    onClose: () -> Unit
) {
    val isReady = snapshot.status == "READY"
    AlertDialog(
        onDismissRequest = onClose,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Step Debugger", style = MaterialTheme.typography.titleLarge)
                AssistChip(
                    onClick = {},
                    label = { Text(snapshot.status, style = MaterialTheme.typography.labelSmall) }
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            if (isReady) "Next Step #${snapshot.stepNumber} (Phase ${snapshot.blockPhase})" else "Session Summary",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            snapshot.blockLabel,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        if (!snapshot.error.isNullOrBlank()) {
                            Text(
                                "Error: ${snapshot.error}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }

                Text("Live Variable Inspector", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            "@prev = ${snapshot.prevValue.ifBlank { "(empty)" }.take(140)}",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace
                        )
                        if (snapshot.localVars.isNotEmpty()) {
                            snapshot.localVars.forEach { (k, v) ->
                                Text(
                                    "%$k (local) = ${v.take(100)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        if (snapshot.globalVars.isNotEmpty()) {
                            snapshot.globalVars.entries.take(8).forEach { (k, v) ->
                                val masked = if (k.contains("key", true) || k.contains("token", true) || k.contains("secret", true)) "••••" else v.take(80)
                                Text(
                                    "%$k (global) = $masked",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                if (snapshot.traces.isNotEmpty()) {
                    Text("Trace History (${snapshot.traces.size})", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    snapshot.traces.forEachIndexed { idx, tr ->
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    "${idx + 1}. ${if (tr.success) "✓" else "✕"} ${tr.blockLabel}",
                                    style = MaterialTheme.typography.labelMedium,
                                    modifier = Modifier.weight(1f)
                                )
                                Text("${tr.durationMs}ms", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (tr.outputPreview.isNotBlank()) {
                                Text(tr.outputPreview, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            }
                            if (!tr.error.isNullOrBlank()) {
                                Text(tr.error, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (isReady) {
                Button(onClick = onStepNext) { Text("Step Next") }
            } else {
                Button(onClick = onClose) { Text("Done") }
            }
        },
        dismissButton = {
            if (isReady) {
                TextButton(onClick = onClose) { Text("Stop") }
            }
        }
    )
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
