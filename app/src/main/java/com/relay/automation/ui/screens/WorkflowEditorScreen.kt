package com.relay.automation.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.relay.automation.RelayApplication
import com.relay.automation.engine.DebugStepSnapshot
import com.relay.automation.model.*
import com.relay.automation.ui.components.RelaySegmentedRow
import com.relay.automation.ui.components.SegmentPosition
import com.relay.automation.ui.components.segmentPosition
import com.relay.automation.ui.theme.RelayMonoStyle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Google Pixel Rules-inspired "When -> Then" Rule Editor.
 * Calm, airy, zero boilerplate subtitles or permanent bottom bars.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkflowEditorScreen(
    initial: Workflow,
    onSave: (Workflow) -> Unit,
    onDelete: (String) -> Unit,
    onTestRun: suspend (Workflow) -> ExecutionLog,
    onShare: (Workflow) -> Unit,
    onBack: () -> Unit,
    showBackButton: Boolean = true,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    var wf by remember(initial.id) { mutableStateOf(initial) }

    var showTriggerPicker by remember { mutableStateOf(false) }
    var showConstraintPicker by remember { mutableStateOf(false) }
    var showActionPicker by remember { mutableStateOf(false) }
    var showExitActionPicker by remember { mutableStateOf(false) }

    var editingTriggerIndex by remember { mutableStateOf<Int?>(null) }
    var editingConstraintIndex by remember { mutableStateOf<Int?>(null) }
    var editingActionIndex by remember { mutableStateOf<Int?>(null) }
    var editingExitActionIndex by remember { mutableStateOf<Int?>(null) }

    var showOverflowMenu by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    var isLiveRunning by remember { mutableStateOf(false) }
    var liveTraces by remember(initial.id) { mutableStateOf<Map<String, BlockTrace>>(emptyMap()) }
    var liveSummary by remember(initial.id) { mutableStateOf<String?>(null) }

    var debugSnapshot by remember { mutableStateOf<DebugStepSnapshot?>(null) }
    var debugGate by remember { mutableStateOf<CompletableDeferred<Boolean>?>(null) }
    var debugJob by remember { mutableStateOf<Job?>(null) }

    fun startStepDebug() {
        debugJob?.cancel()
        debugGate?.complete(false)
        debugJob = scope.launch {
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

    fun runLiveTest() {
        if (isLiveRunning) return
        isLiveRunning = true
        scope.launch {
            val log = onTestRun(wf)
            liveTraces = log.traces.associateBy { it.blockId }
            val totalMs = log.traces.sumOf { it.durationMs }
            liveSummary = "${if (log.success) "Passed" else "Failed"} · ${log.traces.size} steps · ${totalMs}ms"
            isLiveRunning = false
        }
    }

    Scaffold(
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                navigationIcon = {
                    if (showBackButton) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                        }
                    }
                },
                title = {
                    Text(
                        text = if (wf.kind == WorkflowKind.RULE) "Edit rule" else "Edit shortcut",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                actions = {
                    IconButton(onClick = { runLiveTest() }) {
                        if (isLiveRunning) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = "Test run", tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                    Button(
                        onClick = { onSave(wf) },
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                        shape = CircleShape
                    ) {
                        Text("Save")
                    }
                    Box {
                        IconButton(onClick = { showOverflowMenu = true }) {
                            Icon(Icons.Rounded.MoreVert, contentDescription = "More options")
                        }
                        DropdownMenu(
                            expanded = showOverflowMenu,
                            onDismissRequest = { showOverflowMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = {
                                    Text(if (wf.kind == WorkflowKind.RULE) "Convert to shortcut" else "Convert to automatic rule")
                                },
                                leadingIcon = { Icon(Icons.Rounded.SwapHoriz, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    wf = wf.copy(
                                        kind = if (wf.kind == WorkflowKind.RULE) WorkflowKind.SHORTCUT else WorkflowKind.RULE
                                    )
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Step debugger") },
                                leadingIcon = { Icon(Icons.Rounded.BugReport, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    startStepDebug()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Share JSON") },
                                leadingIcon = { Icon(Icons.Rounded.Share, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    onShare(wf)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                                leadingIcon = {
                                    Icon(Icons.Rounded.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                                },
                                onClick = {
                                    showOverflowMenu = false
                                    showDeleteConfirm = true
                                }
                            )
                        }
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 48.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            // Live test result banner (only shown after tapping Run)
            if (liveSummary != null) {
                item(key = "live_banner") {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = liveSummary!!,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = {
                                    liveSummary = null
                                    liveTraces = emptyMap()
                                },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = "Dismiss", modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }

            // Simple rule name input
            item(key = "name_input") {
                OutlinedTextField(
                    value = wf.name,
                    onValueChange = { wf = wf.copy(name = it) },
                    label = { Text("Name") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 20.dp)
                )
            }

            // SECTION 1: WHEN (Triggers)
            item(key = "when_header") {
                Text(
                    text = "When",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 8.dp, bottom = 8.dp)
                )
            }

            itemsIndexed(wf.triggers, key = { _, t -> "tr_${t.id}" }, contentType = { _, _ -> "trigger" }) { idx, trigger ->
                RelaySegmentedRow(
                    title = trigger.summary,
                    position = segmentPosition(idx, wf.triggers.size + 1),
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    leading = { Icon(Icons.Rounded.Bolt, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                    trailing = {
                        IconButton(
                            onClick = { wf = wf.copy(triggers = wf.triggers.toMutableList().apply { removeAt(idx) }) },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "Remove trigger", modifier = Modifier.size(18.dp))
                        }
                    },
                    onClick = { editingTriggerIndex = idx }
                )
            }

            item(key = "add_trigger") {
                RelaySegmentedRow(
                    title = "Add trigger",
                    position = if (wf.triggers.isEmpty()) SegmentPosition.Single else SegmentPosition.Last,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    leading = { Icon(Icons.Rounded.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                    onClick = { showTriggerPicker = true }
                )
            }

            // SECTION 2: THEN (Actions)
            item(key = "then_header") {
                Text(
                    text = "Then",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 8.dp, top = 22.dp, bottom = 8.dp)
                )
            }

            itemsIndexed(wf.actions, key = { _, b -> "act_${b.id}" }, contentType = { _, _ -> "action" }) { idx, block ->
                val trace = liveTraces[block.id]
                val traceSubtitle = trace?.let { t ->
                    val status = if (t.success) "${t.durationMs}ms" else "Failed"
                    val preview = t.error ?: t.outputPreview
                    if (preview.isNotBlank()) "$status · $preview" else status
                }
                RelaySegmentedRow(
                    title = "${idx + 1}. ${block.label}",
                    subtitle = traceSubtitle,
                    position = segmentPosition(idx, wf.actions.size + 1),
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    leading = {
                        Icon(
                            imageVector = when {
                                trace != null && trace.success -> Icons.Rounded.CheckCircle
                                trace != null && !trace.success -> Icons.Rounded.ErrorOutline
                                else -> Icons.Rounded.Tune
                            },
                            contentDescription = null,
                            tint = when {
                                trace != null && !trace.success -> MaterialTheme.colorScheme.error
                                else -> MaterialTheme.colorScheme.primary
                            }
                        )
                    },
                    trailing = {
                        IconButton(
                            onClick = { wf = wf.copy(actions = wf.actions.toMutableList().apply { removeAt(idx) }) },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "Remove action", modifier = Modifier.size(18.dp))
                        }
                    },
                    onClick = { editingActionIndex = idx }
                )
            }

            item(key = "add_action") {
                RelaySegmentedRow(
                    title = "Add action",
                    position = if (wf.actions.isEmpty()) SegmentPosition.Single else SegmentPosition.Last,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    leading = { Icon(Icons.Rounded.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                    onClick = { showActionPicker = true }
                )
            }

            // OPTIONAL SECTION: ONLY IF (shown only when non-empty)
            if (wf.constraints.isNotEmpty()) {
                item(key = "guards_header") {
                    Text(
                        text = "Only if",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 8.dp, top = 22.dp, bottom = 8.dp)
                    )
                }
                itemsIndexed(wf.constraints, key = { _, c -> "c_${c.id}" }, contentType = { _, _ -> "constraint" }) { idx, c ->
                    RelaySegmentedRow(
                        title = c.summary,
                        position = segmentPosition(idx, wf.constraints.size),
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        leading = { Icon(Icons.Rounded.FilterAlt, contentDescription = null, tint = MaterialTheme.colorScheme.secondary) },
                        trailing = {
                            IconButton(
                                onClick = { wf = wf.copy(constraints = wf.constraints.toMutableList().apply { removeAt(idx) }) },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = "Remove condition", modifier = Modifier.size(18.dp))
                            }
                        },
                        onClick = { editingConstraintIndex = idx }
                    )
                }
            }

            // OPTIONAL SECTION: ON EXIT (shown only when non-empty)
            if (wf.exitActions.isNotEmpty()) {
                item(key = "exit_header") {
                    Text(
                        text = "When rule ends",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 8.dp, top = 22.dp, bottom = 8.dp)
                    )
                }
                itemsIndexed(wf.exitActions, key = { _, b -> "exit_${b.id}" }, contentType = { _, _ -> "exit_action" }) { idx, block ->
                    RelaySegmentedRow(
                        title = "${idx + 1}. ${block.label}",
                        position = segmentPosition(idx, wf.exitActions.size),
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        leading = { Icon(Icons.Rounded.Undo, contentDescription = null, tint = MaterialTheme.colorScheme.secondary) },
                        trailing = {
                            IconButton(
                                onClick = { wf = wf.copy(exitActions = wf.exitActions.toMutableList().apply { removeAt(idx) }) },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = "Remove exit action", modifier = Modifier.size(18.dp))
                            }
                        },
                        onClick = { editingExitActionIndex = idx }
                    )
                }
            }

            // Quiet optional links at the bottom
            item(key = "optional_links") {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TextButton(onClick = { showConstraintPicker = true }) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Condition")
                    }
                    TextButton(onClick = { showExitActionPicker = true }) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Exit action")
                    }
                }
            }
        }
    }

    // Pickers
    if (showTriggerPicker) {
        val options: List<Pair<String, TriggerSpec>> = listOf(
            "Manual or home widget" to TriggerSpec.Manual(),
            "Share sheet (text, link, or file)" to TriggerSpec.ShareSheet(),
            "Quick Settings tile (#1–#3)" to TriggerSpec.QuickTile(),
            "Local HTTP webhook" to TriggerSpec.Webhook(),
            "NFC tag scan" to TriggerSpec.NfcTag(),
            "Daily time schedule" to TriggerSpec.TimeSchedule(hour = 22, minute = 0),
            "Location geofence (enter or exit)" to TriggerSpec.Geofence(label = "Home"),
            "Wi-Fi connected or disconnected" to TriggerSpec.WifiState(onConnect = true),
            "Bluetooth device connected" to TriggerSpec.BluetoothDevice(onConnect = true),
            "Charger plugged in or unplugged" to TriggerSpec.ChargingState(pluggedIn = true),
            "Battery level threshold" to TriggerSpec.BatteryLevel(thresholdPercent = 20, below = true),
            "Battery Saver toggled" to TriggerSpec.PowerSavingState(enabled = true),
            "Do Not Disturb toggled" to TriggerSpec.DndState(enabled = true),
            "Android Auto connected or disconnected" to TriggerSpec.AndroidAutoState(connected = true),
            "Screen on, off, or unlocked" to TriggerSpec.ScreenEvent(event = "SCREEN_ON"),
            "Device boot completed" to TriggerSpec.BootCompleted(),
            "App opened" to TriggerSpec.AppLaunched(packageName = ""),
            "App closed" to TriggerSpec.AppClosed(packageName = ""),
            "Smart 5G boost & stall healer" to TriggerSpec.Smart5gBoost(),
            "Notification received" to TriggerSpec.NotificationReceived(),
            "Broadcast intent received" to TriggerSpec.IntentReceived()
        )
        SearchablePickerSheet(
            title = "Add trigger",
            items = options.map { it.first },
            onSelect = { idx ->
                val newIdx = wf.triggers.size
                wf = wf.copy(triggers = wf.triggers + options[idx].second)
                showTriggerPicker = false
                editingTriggerIndex = newIdx
            },
            onDismiss = { showTriggerPicker = false }
        )
    }
    if (showConstraintPicker) {
        val options: List<Pair<String, ConstraintSpec>> = listOf(
            "Time window (22:00–07:00)" to ConstraintSpec.TimeWindow(startHour = 22, endHour = 7),
            "Battery range (0%–30%)" to ConstraintSpec.BatteryRange(minPercent = 0, maxPercent = 30),
            "Device is charging" to ConstraintSpec.ChargingRequired(mustBeCharging = true),
            "Battery Saver is on" to ConstraintSpec.PowerSavingRequired(mustBeActive = true),
            "Calendar event is active" to ConstraintSpec.CalendarEventActive(),
            "Wi-Fi is connected" to ConstraintSpec.WifiConnected(mustBeConnected = true),
            "Screen is off" to ConstraintSpec.ScreenState(screenOn = false),
            "Variable matches value" to ConstraintSpec.VariableCheck()
        )
        SearchablePickerSheet(
            title = "Add condition",
            items = options.map { it.first },
            onSelect = { idx ->
                val newIdx = wf.constraints.size
                wf = wf.copy(constraints = wf.constraints + options[idx].second)
                showConstraintPicker = false
                editingConstraintIndex = newIdx
            },
            onDismiss = { showConstraintPicker = false }
        )
    }
    if (showActionPicker) {
        val entries = remember { actionCatalogEntries() }
        SearchablePickerSheet(
            title = "Add action",
            items = entries.map { it.label },
            itemCategories = entries.map { it.category },
            onSelect = { idx ->
                val newIdx = wf.actions.size
                wf = wf.copy(actions = wf.actions + entries[idx].block)
                showActionPicker = false
                editingActionIndex = newIdx
            },
            onDismiss = { showActionPicker = false }
        )
    }
    if (showExitActionPicker) {
        val entries = remember { actionCatalogEntries() }
        SearchablePickerSheet(
            title = "Add exit action",
            items = entries.map { it.label },
            itemCategories = entries.map { it.category },
            onSelect = { idx ->
                val newIdx = wf.exitActions.size
                wf = wf.copy(exitActions = wf.exitActions + entries[idx].block)
                showExitActionPicker = false
                editingExitActionIndex = newIdx
            },
            onDismiss = { showExitActionPicker = false }
        )
    }

    // Inline Config Dialogs (reusing BlockEditors.kt)
    editingTriggerIndex?.let { idx ->
        wf.triggers.getOrNull(idx)?.let { current ->
            TriggerEditorDialog(
                initial = current,
                onSave = { updated ->
                    wf = wf.copy(triggers = wf.triggers.toMutableList().apply { set(idx, updated) })
                    editingTriggerIndex = null
                },
                onDismiss = { editingTriggerIndex = null }
            )
        }
    }
    editingConstraintIndex?.let { idx ->
        wf.constraints.getOrNull(idx)?.let { current ->
            ConstraintEditorDialog(
                initial = current,
                onSave = { updated ->
                    wf = wf.copy(constraints = wf.constraints.toMutableList().apply { set(idx, updated) })
                    editingConstraintIndex = null
                },
                onDismiss = { editingConstraintIndex = null }
            )
        }
    }
    editingActionIndex?.let { idx ->
        wf.actions.getOrNull(idx)?.let { current ->
            ActionEditorDialog(
                initial = current,
                upstreamBlocks = wf.actions.take(idx),
                onSave = { updated ->
                    wf = wf.copy(actions = wf.actions.toMutableList().apply { set(idx, updated) })
                    editingActionIndex = null
                },
                onDismiss = { editingActionIndex = null }
            )
        }
    }
    editingExitActionIndex?.let { idx ->
        wf.exitActions.getOrNull(idx)?.let { current ->
            ActionEditorDialog(
                initial = current,
                upstreamBlocks = wf.exitActions.take(idx),
                onSave = { updated ->
                    wf = wf.copy(exitActions = wf.exitActions.toMutableList().apply { set(idx, updated) })
                    editingExitActionIndex = null
                },
                onDismiss = { editingExitActionIndex = null }
            )
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete rule?") },
            text = { Text("Delete \"${wf.name.ifBlank { "Untitled rule" }}\"? This can't be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteConfirm = false
                    onDelete(wf.id)
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") }
            }
        )
    }

    debugSnapshot?.let { snap ->
        AlertDialog(
            onDismissRequest = { closeStepDebug() },
            title = { Text(if (snap.status == "READY") "Step #${snap.stepNumber}" else "Run finished") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(snap.blockLabel, style = MaterialTheme.typography.titleSmall)
                    if (snap.prevValue.isNotBlank()) {
                        Text("Previous output: ${snap.prevValue.take(200)}", style = RelayMonoStyle)
                    }
                    if (!snap.error.isNullOrBlank()) {
                        Text(snap.error, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                if (snap.status == "READY") {
                    Button(onClick = { debugGate?.complete(true) }) { Text("Next") }
                } else {
                    Button(onClick = { closeStepDebug() }) { Text("Done") }
                }
            },
            dismissButton = {
                if (snap.status == "READY") {
                    TextButton(onClick = { closeStepDebug() }) { Text("Stop") }
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchablePickerSheet(
    title: String,
    items: List<String>,
    itemCategories: List<String>? = null,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("All") }
    val categories = remember(itemCategories) {
        if (itemCategories == null) emptyList() else listOf("All") + itemCategories.distinct()
    }
    val indexed = remember(items, itemCategories, query, selectedCategory) {
        items.mapIndexedNotNull { idx, label ->
            val catMatch = selectedCategory == "All" || itemCategories == null || itemCategories.getOrNull(idx) == selectedCategory
            val qMatch = query.isBlank() || label.contains(query.trim(), ignoreCase = true) ||
                (itemCategories?.getOrNull(idx)?.contains(query.trim(), ignoreCase = true) == true)
            if (catMatch && qMatch) idx to label else null
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = 12.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search ${items.size} options") },
                singleLine = true,
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth().padding(bottom = if (categories.isNotEmpty()) 8.dp else 12.dp)
            )
            if (categories.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    categories.forEach { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = { selectedCategory = cat },
                            label = { Text(cat) }
                        )
                    }
                }
            }
            LazyColumn(
                modifier = Modifier.heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                itemsIndexed(indexed, key = { _, pair -> pair.first }, contentType = { _, _ -> "picker_item" }) { pos, (origIdx, label) ->
                    RelaySegmentedRow(
                        title = label,
                        subtitle = if (selectedCategory == "All") itemCategories?.getOrNull(origIdx) else null,
                        position = segmentPosition(pos, indexed.size),
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        onClick = { onSelect(origIdx) }
                    )
                }
            }
        }
    }
}
