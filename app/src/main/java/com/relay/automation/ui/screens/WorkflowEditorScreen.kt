package com.relay.automation.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.relay.automation.RelayApplication
import com.relay.automation.engine.DebugStepSnapshot
import com.relay.automation.model.*
import com.relay.automation.ui.components.SectionHeaderLabel
import com.relay.automation.ui.components.SignalPillBadge
import com.relay.automation.ui.theme.RelayMonoStyle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkflowEditorScreen(
    initial: Workflow,
    onSave: (Workflow) -> Unit,
    onDelete: (String) -> Unit,
    onTestRun: suspend (Workflow) -> ExecutionLog,
    onShare: (Workflow) -> Unit = {},
    onBack: () -> Unit,
    showBackButton: Boolean = true
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var wf by remember(initial.id) { mutableStateOf(initial) }
    var showTriggerPicker by remember { mutableStateOf(false) }
    var showConstraintPicker by remember { mutableStateOf(false) }
    var showActionPickerForExit by remember { mutableStateOf<Boolean?>(null) }

    var editingTriggerIdx by remember { mutableStateOf<Int?>(null) }
    var editingConstraintIdx by remember { mutableStateOf<Int?>(null) }
    var editingActionTarget by remember { mutableStateOf<Pair<Boolean, Int>?>(null) }

    // In-place accordion expansion on the Signal Spine
    var expandedBlockId by remember(initial.id) { mutableStateOf<String?>(null) }
    var showExitZone by remember(initial.id) { mutableStateOf(initial.exitActions.isNotEmpty()) }

    // Live Execution Pulse state
    var isLiveRunning by remember { mutableStateOf(false) }
    var liveTraces by remember(initial.id) { mutableStateOf<Map<String, BlockTrace>>(emptyMap()) }
    var liveSummary by remember(initial.id) { mutableStateOf<String?>(null) }

    // Step Debugger state
    var debugSnapshot by remember { mutableStateOf<DebugStepSnapshot?>(null) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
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

    fun runLivePulse() {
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
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (showBackButton) {
                            IconButton(onClick = onBack, modifier = Modifier.size(38.dp)) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                            }
                        } else {
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(
                            text = wf.name.ifBlank { "Untitled relay" },
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { runLivePulse() }, modifier = Modifier.size(36.dp)) {
                            if (isLiveRunning) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(
                                    Icons.Rounded.PlayArrow,
                                    contentDescription = "Live test run",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        Button(
                            onClick = { onSave(wf) },
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            shape = CircleShape
                        ) {
                            Text("Save")
                        }
                        Box {
                            IconButton(onClick = { showOverflowMenu = true }, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Rounded.MoreVert, contentDescription = "More actions")
                            }
                            DropdownMenu(
                                expanded = showOverflowMenu,
                                onDismissRequest = { showOverflowMenu = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Step debugger") },
                                    leadingIcon = { Icon(Icons.Rounded.BugReport, contentDescription = null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        startStepDebug()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Share .relay JSON") },
                                    leadingIcon = { Icon(Icons.Rounded.Share, contentDescription = null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        onShare(wf)
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Delete relay", color = MaterialTheme.colorScheme.error) },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Rounded.Delete,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    },
                                    onClick = {
                                        showOverflowMenu = false
                                        showDeleteConfirm = true
                                    }
                                )
                            }
                        }
                    }
                }
            }
        },
        bottomBar = {
            // Sticky Magic Variable Rail docked above IME / navigation bar
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 4.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding()
                    .navigationBarsPadding()
            ) {
                val quickTokens = remember {
                    listOf("@prev", "%termux_stdout", "%termux_exit_code", "%battery", "%time", "%clipboard", "%wifi_ssid")
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "VARS",
                        style = RelayMonoStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(quickTokens, key = { it }) { token ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("Relay Magic Token", token))
                                        Toast.makeText(context, "Copied $token", Toast.LENGTH_SHORT).show()
                                    }
                            ) {
                                Text(
                                    text = token,
                                    style = RelayMonoStyle,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Identity + Kind Selector
            item(key = "identity") {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedTextField(
                            value = wf.name,
                            onValueChange = { wf = wf.copy(name = it) },
                            label = { Text("Relay name") },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            WorkflowKind.entries.forEach { kind ->
                                FilterChip(
                                    selected = wf.kind == kind,
                                    onClick = { wf = wf.copy(kind = kind) },
                                    label = {
                                        Text(kind.name.lowercase().replaceFirstChar { it.uppercase() })
                                    }
                                )
                            }
                        }
                        if (liveSummary != null) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.tertiaryContainer,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "Live pulse · $liveSummary",
                                        style = RelayMonoStyle,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer
                                    )
                                    IconButton(
                                        onClick = {
                                            liveTraces = emptyMap()
                                            liveSummary = null
                                        },
                                        modifier = Modifier.size(22.dp)
                                    ) {
                                        Icon(
                                            Icons.Rounded.Close,
                                            contentDescription = "Clear pulse",
                                            tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // ZONE 1: WHEN (TRIGGERS)
            item(key = "zone_triggers") {
                SpineZoneHeader(
                    title = "When · Triggers",
                    count = wf.triggers.size,
                    accentColor = MaterialTheme.colorScheme.tertiary,
                    onAdd = { showTriggerPicker = true }
                )
            }
            itemsIndexed(wf.triggers, key = { _, t -> "tr_${t.id}" }) { idx, trig ->
                SpineNodeRow(
                    dotColor = MaterialTheme.colorScheme.tertiary,
                    showBottomBus = true
                ) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .clickable { editingTriggerIdx = idx }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(trig.summary, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "Trigger #${idx + 1} · Tap to configure",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(
                                onClick = {
                                    wf = wf.copy(triggers = wf.triggers.toMutableList().apply { removeAt(idx) })
                                },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Remove trigger", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }

            // ZONE 2: ONLY IF (CONSTRAINTS)
            item(key = "zone_constraints") {
                SpineZoneHeader(
                    title = "Only if · Guards",
                    count = wf.constraints.size,
                    accentColor = MaterialTheme.colorScheme.secondary,
                    onAdd = { showConstraintPicker = true }
                )
            }
            itemsIndexed(wf.constraints, key = { _, c -> "cs_${c.id}" }) { idx, c ->
                SpineNodeRow(
                    dotColor = MaterialTheme.colorScheme.secondary,
                    showBottomBus = true
                ) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .clickable { editingConstraintIdx = idx }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(c.summary, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "Guard condition · Tap to configure",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(
                                onClick = {
                                    wf = wf.copy(constraints = wf.constraints.toMutableList().apply { removeAt(idx) })
                                },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Remove guard", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }

            // ZONE 3: DO (ACTIONS ON LIVE SIGNAL SPINE)
            item(key = "zone_actions") {
                SpineZoneHeader(
                    title = "Do · Signal spine",
                    count = wf.actions.size,
                    accentColor = MaterialTheme.colorScheme.primary,
                    onAdd = { showActionPickerForExit = false }
                )
            }

            if (wf.actions.isEmpty()) {
                item(key = "actions_empty") {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .clickable { showActionPickerForExit = false }
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(Icons.Rounded.AddCircleOutline, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text("Add your first action block", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            } else {
                itemsIndexed(wf.actions, key = { _, act -> "act_${act.id}" }) { idx, act ->
                    val trace = liveTraces[act.id]
                    val isExpanded = expandedBlockId == act.id
                    val outType = inferOutputTypeLabel(act)
                    val dotColor = when {
                        trace == null -> MaterialTheme.colorScheme.primary
                        trace.success -> MaterialTheme.colorScheme.tertiary
                        else -> MaterialTheme.colorScheme.error
                    }

                    SpineNodeRow(
                        dotColor = dotColor,
                        showBottomBus = idx < wf.actions.lastIndex,
                        connectorBadge = if (idx < wf.actions.lastIndex) outType else null
                    ) {
                        SignalSpineActionCard(
                            index = idx,
                            block = act,
                            trace = trace,
                            expanded = isExpanded,
                            canMoveUp = idx > 0,
                            canMoveDown = idx < wf.actions.lastIndex,
                            onToggleExpand = {
                                expandedBlockId = if (isExpanded) null else act.id
                            },
                            onConfigure = { editingActionTarget = false to idx },
                            onMoveUp = {
                                val list = wf.actions.toMutableList()
                                val item = list.removeAt(idx)
                                list.add(idx - 1, item)
                                wf = wf.copy(actions = list)
                            },
                            onMoveDown = {
                                val list = wf.actions.toMutableList()
                                val item = list.removeAt(idx)
                                list.add(idx + 1, item)
                                wf = wf.copy(actions = list)
                            },
                            onRemove = {
                                wf = wf.copy(actions = wf.actions.toMutableList().apply { removeAt(idx) })
                            }
                        )
                    }
                }
            }

            // ZONE 4: ON EXIT (COLLAPSIBLE)
            item(key = "zone_exit_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { showExitZone = !showExitZone }
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SectionHeaderLabel(
                        title = "On exit · Restore state",
                        count = wf.exitActions.size,
                        modifier = Modifier.weight(1f)
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (showExitZone) {
                            FilledTonalButton(
                                onClick = { showActionPickerForExit = true },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Add")
                            }
                        }
                        IconButton(onClick = { showExitZone = !showExitZone }) {
                            Icon(
                                imageVector = if (showExitZone) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = if (showExitZone) "Collapse exit zone" else "Expand exit zone"
                            )
                        }
                    }
                }
            }

            if (showExitZone) {
                itemsIndexed(wf.exitActions, key = { _, act -> "exit_${act.id}" }) { idx, act ->
                    val isExpanded = expandedBlockId == "exit_${act.id}"
                    SpineNodeRow(
                        dotColor = MaterialTheme.colorScheme.secondary,
                        showBottomBus = idx < wf.exitActions.lastIndex
                    ) {
                        SignalSpineActionCard(
                            index = idx,
                            block = act,
                            trace = liveTraces[act.id],
                            expanded = isExpanded,
                            canMoveUp = idx > 0,
                            canMoveDown = idx < wf.exitActions.lastIndex,
                            onToggleExpand = {
                                expandedBlockId = if (isExpanded) null else "exit_${act.id}"
                            },
                            onConfigure = { editingActionTarget = true to idx },
                            onMoveUp = {
                                val list = wf.exitActions.toMutableList()
                                val item = list.removeAt(idx)
                                list.add(idx - 1, item)
                                wf = wf.copy(exitActions = list)
                            },
                            onMoveDown = {
                                val list = wf.exitActions.toMutableList()
                                val item = list.removeAt(idx)
                                list.add(idx + 1, item)
                                wf = wf.copy(exitActions = list)
                            },
                            onRemove = {
                                wf = wf.copy(exitActions = wf.exitActions.toMutableList().apply { removeAt(idx) })
                            }
                        )
                    }
                }
            }
        }
    }

    // Step Debugger modal
    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete relay?") },
            text = { Text("Remove \"${wf.name.ifBlank { "Untitled relay" }}\" permanently? This cannot be undone.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        onDelete(wf.id)
                    }
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") }
            }
        )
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

    // Block configuration dialogs (preserve 100% of all 57 ActionBlocks + Triggers + Constraints)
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

    // Searchable ModalBottomSheet pickers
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
            "Battery <= 20%" to TriggerSpec.BatteryLevel(thresholdPercent = 20, below = true),
            "Screen Event (On / Off / Unlock)" to TriggerSpec.ScreenEvent(event = "SCREEN_ON"),
            "Boot Completed" to TriggerSpec.BootCompleted(),
            "Phase 2: App Opened" to TriggerSpec.AppLaunched(packageName = ""),
            "Phase 2: Notification Received" to TriggerSpec.NotificationReceived(),
            "Phase 3: Broadcast Intent Received" to TriggerSpec.IntentReceived()
        )
        SearchablePickerSheet(
            title = "Add trigger",
            items = options.map { it.first },
            onDismiss = { showTriggerPicker = false },
            onSelect = { idx ->
                val newIdx = wf.triggers.size
                wf = wf.copy(triggers = wf.triggers + options[idx].second)
                showTriggerPicker = false
                editingTriggerIdx = newIdx
            }
        )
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
        SearchablePickerSheet(
            title = "Add guard",
            items = options.map { it.first },
            onDismiss = { showConstraintPicker = false },
            onSelect = { idx ->
                val newIdx = wf.constraints.size
                wf = wf.copy(constraints = wf.constraints + options[idx].second)
                showConstraintPicker = false
                editingConstraintIdx = newIdx
            }
        )
    }

    showActionPickerForExit?.let { isExit ->
        val options = remember { actionCatalog() }
        SearchablePickerSheet(
            title = if (isExit) "Add exit action" else "Add action block",
            items = options.map { it.first },
            onDismiss = { showActionPickerForExit = null },
            onSelect = { idx ->
                val newBlock = options[idx].second
                val newIdx = if (isExit) wf.exitActions.size else wf.actions.size
                wf = if (isExit) wf.copy(exitActions = wf.exitActions + newBlock) else wf.copy(actions = wf.actions + newBlock)
                showActionPickerForExit = null
                editingActionTarget = isExit to newIdx
            }
        )
    }
}

@Composable
private fun SpineZoneHeader(
    title: String,
    count: Int,
    accentColor: Color,
    onAdd: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(accentColor)
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            SignalPillBadge(
                text = count.toString(),
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                monospace = true
            )
        }
        FilledTonalButton(
            onClick = onAdd,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
        ) {
            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Add")
        }
    }
}

@Composable
private fun SpineNodeRow(
    dotColor: Color,
    showBottomBus: Boolean,
    connectorBadge: String? = null,
    content: @Composable () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            verticalAlignment = Alignment.Top
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .width(24.dp)
                    .fillMaxHeight()
            ) {
                Box(
                    modifier = Modifier
                        .padding(top = 18.dp)
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
                if (showBottomBus) {
                    Box(
                        modifier = Modifier
                            .width(2.dp)
                            .weight(1f)
                            .background(MaterialTheme.colorScheme.outlineVariant)
                    )
                }
            }
            Box(modifier = Modifier.weight(1f)) {
                content()
            }
        }
        if (showBottomBus && connectorBadge != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 11.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .width(2.dp)
                        .height(22.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant)
                )
                Spacer(Modifier.width(12.dp))
                SignalPillBadge(
                    text = "@prev · $connectorBadge",
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.primary,
                    monospace = true
                )
            }
        }
    }
}

@Composable
private fun SignalSpineActionCard(
    index: Int,
    block: ActionBlock,
    trace: BlockTrace?,
    expanded: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onToggleExpand: () -> Unit,
    onConfigure: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRemove: () -> Unit
) {
    val containerColor = when {
        trace != null && !trace.success -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
        expanded -> MaterialTheme.colorScheme.surfaceContainerHigh
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = containerColor,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onToggleExpand)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${index + 1}. ${block.label}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${actionCategoryLabel(block)} · ${if (expanded) "Tap to collapse" else "Tap to expand"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (trace != null) {
                    SignalPillBadge(
                        text = "${trace.durationMs}ms",
                        containerColor = if (trace.success) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.errorContainer,
                        contentColor = if (trace.success) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onErrorContainer,
                        monospace = true
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 6.dp)
                )
            }

            // Indented sub-spine preview for control-flow blocks
            when (block) {
                is ActionBlock.IfBranch -> {
                    NestedSubSpinePreview("Then", block.thenBlocks)
                    if (block.elseBlocks.isNotEmpty()) {
                        NestedSubSpinePreview("Else", block.elseBlocks)
                    }
                }
                is ActionBlock.RepeatCount -> {
                    NestedSubSpinePreview("Repeat ×${block.countExpr}", block.body)
                }
                is ActionBlock.RepeatEach -> {
                    NestedSubSpinePreview("For each item", block.body)
                }
                else -> Unit
            }

            // Live execution trace preview
            if (trace != null && (trace.outputPreview.isNotBlank() || !trace.error.isNullOrBlank())) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        if (trace.outputPreview.isNotBlank()) {
                            Text(
                                text = trace.outputPreview,
                                style = RelayMonoStyle,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (!trace.error.isNullOrBlank()) {
                            Text(
                                text = "Error: ${trace.error}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }

            // In-place accordion action bar
            AnimatedVisibility(
                visible = expanded,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilledTonalButton(
                        onClick = onConfigure,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Rounded.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Configure")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (canMoveUp) {
                            IconButton(onClick = onMoveUp, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = "Move up")
                            }
                        }
                        if (canMoveDown) {
                            IconButton(onClick = onMoveDown, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Move down")
                            }
                        }
                        IconButton(onClick = onRemove, modifier = Modifier.size(34.dp)) {
                            Icon(
                                Icons.Rounded.Delete,
                                contentDescription = "Remove action",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NestedSubSpinePreview(branchLabel: String, actions: List<ActionBlock>) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp)
            .height(IntrinsicSize.Min)
    ) {
        Box(
            modifier = Modifier
                .width(2.dp)
                .fillMaxHeight()
                .background(MaterialTheme.colorScheme.outlineVariant)
        )
        Spacer(Modifier.width(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "$branchLabel (${actions.size})",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
            actions.take(3).forEachIndexed { i, child ->
                Text(
                    text = "${i + 1}. ${child.label}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (actions.size > 3) {
                Text(
                    text = "+${actions.size - 3} more...",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

private fun inferOutputTypeLabel(block: ActionBlock): String = when (block) {
    is ActionBlock.HttpRequest, is ActionBlock.JsonExtract, is ActionBlock.DictionaryOperation -> "JSON"
    is ActionBlock.ListOperation -> "LIST"
    is ActionBlock.MakePdf, is ActionBlock.ImageTransform, is ActionBlock.FileOperation -> "FILE"
    is ActionBlock.IfBranch, is ActionBlock.SetDnd, is ActionBlock.ToggleFlashlight -> "BOOL"
    else -> "TEXT"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchablePickerSheet(
    title: String,
    items: List<String>,
    onDismiss: () -> Unit,
    onSelect: (Int) -> Unit
) {
    var search by remember { mutableStateOf("") }
    val indexed = remember(items, search) {
        val q = search.trim()
        items.mapIndexedNotNull { idx, label ->
            if (q.isEmpty() || label.contains(q, ignoreCase = true)) idx to label else null
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text("Filter ${items.size} options...") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            )
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                items(indexed, key = { it.first }) { (origIdx, label) ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onSelect(origIdx) }
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                        )
                    }
                }
            }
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
                Text("Step debugger", style = MaterialTheme.typography.titleLarge)
                SignalPillBadge(text = snapshot.status, monospace = true)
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
                            if (isReady) "Next step #${snapshot.stepNumber}" else "Session summary",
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

                Text("Live variable inspector", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            "@prev = ${snapshot.prevValue.ifBlank { "(empty)" }.take(140)}",
                            style = RelayMonoStyle
                        )
                        snapshot.localVars.forEach { (k, v) ->
                            Text(
                                "%$k (local) = ${v.take(100)}",
                                style = RelayMonoStyle,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        snapshot.globalVars.entries.take(8).forEach { (k, v) ->
                            val masked = if (k.contains("key", true) || k.contains("token", true) || k.contains("secret", true)) "••••" else v.take(80)
                            Text(
                                "%$k (global) = $masked",
                                style = RelayMonoStyle,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                if (snapshot.traces.isNotEmpty()) {
                    Text("Trace history (${snapshot.traces.size})", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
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
                                Text("${tr.durationMs}ms", style = RelayMonoStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (tr.outputPreview.isNotBlank()) {
                                Text(tr.outputPreview, style = RelayMonoStyle, color = MaterialTheme.colorScheme.primary)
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
                Button(onClick = onStepNext) { Text("Step next") }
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

private fun actionCategoryLabel(block: ActionBlock): String = when (block) {
    is ActionBlock.IfBranch,
    is ActionBlock.RepeatCount,
    is ActionBlock.RepeatEach,
    is ActionBlock.WaitDelay,
    is ActionBlock.StopWorkflow,
    is ActionBlock.RunWorkflow -> "Control flow"
    is ActionBlock.HttpRequest,
    is ActionBlock.JsonExtract,
    is ActionBlock.OpenUrl -> "Network & JSON"
    is ActionBlock.TermuxCommand,
    is ActionBlock.RunTaskerTask,
    is ActionBlock.MacroDroidTrigger,
    is ActionBlock.TaskerPlugin,
    is ActionBlock.SendIntent -> "Bridges"
    is ActionBlock.UiTap,
    is ActionBlock.UiReadText,
    is ActionBlock.UiGlobalAction,
    is ActionBlock.NotificationAction,
    is ActionBlock.ShowOverlayScene -> "Assisted UI"
    is ActionBlock.ShizukuToggleRadio,
    is ActionBlock.ShizukuShell,
    is ActionBlock.RootShell -> "Privileged"
    is ActionBlock.SetVariable,
    is ActionBlock.TextTransform,
    is ActionBlock.RegexMatch,
    is ActionBlock.MathEval,
    is ActionBlock.RunJavaScript,
    is ActionBlock.DateMath -> "Data & variables"
    else -> "Device"
}
