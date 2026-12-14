package com.relay.automation.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import android.app.Activity
import android.app.NotificationManager
import androidx.core.app.ActivityCompat
import androidx.compose.ui.unit.Dp
import com.relay.automation.backend.*
import com.relay.automation.data.CloudSyncConfig
import com.relay.automation.data.CloudSyncManager
import com.relay.automation.data.SecretVault
import com.relay.automation.data.StarterGallery
import com.relay.automation.model.*
import com.relay.automation.ui.components.RelaySegmentedRow
import com.relay.automation.ui.components.SegmentPosition
import com.relay.automation.ui.components.segmentPosition
import com.relay.automation.ui.theme.RelayMonoStyle
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class RuleFilter(val label: String) {
    ALL("All"),
    AUTO("Automatic"),
    SHORTCUTS("Shortcuts")
}

private enum class GalleryCategory(val label: String) {
    ALL("All"),
    SHORTCUTS("Shortcuts"),
    POWER("Power"),
    BRIDGES("Bridges"),
    CONNECTIVITY("Connectivity")
}

private data class GalleryItem(
    val workflow: Workflow,
    val category: GalleryCategory,
    val icon: ImageVector
)

private enum class SettingsSheet {
    ACTIVITY,
    PERMISSIONS,
    QS_TILES,
    VARIABLES_SYNC
}

// ============================================================================
// TAB 1: RULES (Google Pixel Rules-inspired calm, airy list)
// ============================================================================
@Composable
fun RelaysScreen(
    workflows: List<Workflow>,
    selectedWorkflowId: String?,
    onToggle: (String, Boolean) -> Unit,
    onEdit: (Workflow) -> Unit,
    onRun: suspend (Workflow) -> ExecutionLog,
    onOpenGallery: () -> Unit,
    onOpenConsole: () -> Unit,
    bottomContentPadding: Dp = 96.dp,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var filter by rememberSaveable { mutableStateOf(RuleFilter.ALL) }
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var runningId by remember { mutableStateOf<String?>(null) }

    val filtered = remember(workflows, filter, searchQuery) {
        workflows.filter { wf ->
            val matchesFilter = when (filter) {
                RuleFilter.ALL -> true
                RuleFilter.AUTO -> wf.kind == WorkflowKind.RULE
                RuleFilter.SHORTCUTS -> wf.kind != WorkflowKind.RULE
            }
            val q = searchQuery.trim()
            val matchesSearch = q.isEmpty() ||
                wf.name.contains(q, ignoreCase = true) ||
                wf.description.contains(q, ignoreCase = true)
            matchesFilter && matchesSearch
        }
    }

    val activeRules = remember(filtered) { filtered.filter { it.enabled } }
    val pausedRules = remember(filtered) { filtered.filter { !it.enabled } }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 140.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        // Pixel Settings large calm header (no floating pill chrome)
        item(key = "header") {
            Column(modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Rules",
                        style = MaterialTheme.typography.displaySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    IconButton(onClick = {
                        searchExpanded = !searchExpanded
                        if (!searchExpanded) searchQuery = ""
                    }) {
                        Icon(
                            imageVector = if (searchExpanded) Icons.Rounded.Close else Icons.Rounded.Search,
                            contentDescription = if (searchExpanded) "Close search" else "Search rules",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                AnimatedVisibility(visible = searchExpanded) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Search rules") },
                        singleLine = true,
                        shape = CircleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp)
                    )
                }

                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RuleFilter.entries.forEach { option ->
                        FilterChip(
                            selected = filter == option,
                            onClick = { filter = option },
                            label = { Text(option.label) }
                        )
                    }
                }
            }
        }

        if (filtered.isEmpty()) {
            item(key = "empty") {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = if (searchQuery.isNotBlank()) "No matching rules" else "No rules yet",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = "Tap + to create a rule, or pick a ready-made template from Gallery.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        if (activeRules.isNotEmpty()) {
            itemsIndexed(activeRules, key = { _, wf -> "active_${wf.id}" }, contentType = { _, _ -> "workflow_row" }) { index, wf ->
                val isShortcut = wf.kind != WorkflowKind.RULE
                val isRunning = runningId == wf.id
                PixelRuleRow(
                    workflow = wf,
                    position = segmentPosition(index, activeRules.size),
                    selected = selectedWorkflowId == wf.id,
                    isShortcut = isShortcut,
                    isRunning = isRunning,
                    onClick = { onEdit(wf) },
                    onToggle = { onToggle(wf.id, it) },
                    onRun = {
                        if (runningId == null) {
                            runningId = wf.id
                            scope.launch {
                                onRun(wf)
                                runningId = null
                            }
                        }
                    }
                )
            }
        }

        if (pausedRules.isNotEmpty()) {
            item(key = "paused_label") {
                Text(
                    text = "Paused",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 8.dp, top = 20.dp, bottom = 8.dp)
                )
            }
            itemsIndexed(pausedRules, key = { _, wf -> "paused_${wf.id}" }, contentType = { _, _ -> "workflow_row" }) { index, wf ->
                val isShortcut = wf.kind != WorkflowKind.RULE
                val isRunning = runningId == wf.id
                PixelRuleRow(
                    workflow = wf,
                    position = segmentPosition(index, pausedRules.size),
                    selected = selectedWorkflowId == wf.id,
                    isShortcut = isShortcut,
                    isRunning = isRunning,
                    onClick = { onEdit(wf) },
                    onToggle = { onToggle(wf.id, it) },
                    onRun = {
                        if (runningId == null) {
                            runningId = wf.id
                            scope.launch {
                                onRun(wf)
                                runningId = null
                            }
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun PixelRuleRow(
    workflow: Workflow,
    position: SegmentPosition,
    selected: Boolean,
    isShortcut: Boolean,
    isRunning: Boolean,
    onClick: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onRun: () -> Unit
) {
    val summary = remember(workflow.triggers, workflow.actions, isShortcut) {
        val count = "${workflow.actions.size} ${if (workflow.actions.size == 1) "action" else "actions"}"
        if (isShortcut) {
            "Shortcut · $count"
        } else {
            val trigger = workflow.triggers.firstOrNull()?.summary ?: "Manual"
            "$trigger · $count"
        }
    }
    val icon = remember(workflow.triggers, isShortcut) {
        when {
            isShortcut -> Icons.Rounded.PlayCircleOutline
            workflow.triggers.any { it is TriggerSpec.Smart5gBoost } -> Icons.Rounded.SignalCellularAlt
            workflow.triggers.any { it is TriggerSpec.WifiState } -> Icons.Rounded.Wifi
            workflow.triggers.any { it is TriggerSpec.ChargingState || it is TriggerSpec.BatteryLevel } -> Icons.Rounded.BatteryChargingFull
            workflow.triggers.any { it is TriggerSpec.TimeSchedule } -> Icons.Rounded.Schedule
            workflow.triggers.any { it is TriggerSpec.BluetoothDevice } -> Icons.Rounded.Bluetooth
            workflow.triggers.any { it is TriggerSpec.Geofence } -> Icons.Rounded.LocationOn
            else -> Icons.Rounded.Bolt
        }
    }

    RelaySegmentedRow(
        title = workflow.name,
        subtitle = summary,
        position = position,
        selected = selected,
        containerColor = if (workflow.enabled) {
            MaterialTheme.colorScheme.surfaceContainerLow
        } else {
            MaterialTheme.colorScheme.surfaceContainerLowest
        },
        leading = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (workflow.enabled) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
        },
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                VerticalDivider(
                    modifier = Modifier
                        .height(28.dp)
                        .padding(end = 12.dp),
                    color = MaterialTheme.colorScheme.outlineVariant
                )
                if (isShortcut) {
                    IconButton(onClick = onRun) {
                        if (isRunning) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = "Run ${workflow.name}",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                } else {
                    Switch(
                        checked = workflow.enabled,
                        onCheckedChange = onToggle
                    )
                }
            }
        },
        onClick = onClick
    )
}

// ============================================================================
// TAB 2: GALLERY (Clean Pixel list + step preview sheet on tap)
// ============================================================================
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GalleryScreen(
    installedWorkflows: List<Workflow>,
    onInstallTemplate: (Workflow) -> Unit,
    bottomContentPadding: Dp = 96.dp,
    modifier: Modifier = Modifier
) {
    val existingIds = remember(installedWorkflows) { installedWorkflows.map { it.id }.toSet() }
    val catalog = remember { buildGalleryCatalog() }
    var selectedCategory by rememberSaveable { mutableStateOf(GalleryCategory.ALL) }
    var previewItem by remember { mutableStateOf<GalleryItem?>(null) }

    val visibleItems = remember(catalog, selectedCategory) {
        if (selectedCategory == GalleryCategory.ALL) catalog
        else catalog.filter { it.category == selectedCategory }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 140.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        item(key = "header") {
            Column(modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
                Text(
                    text = "Gallery",
                    style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Ready-made rules you can add in one tap",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    GalleryCategory.entries.forEach { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = { selectedCategory = cat },
                            label = { Text(cat.label) }
                        )
                    }
                }
            }
        }

        itemsIndexed(visibleItems, key = { _, item -> item.workflow.id }, contentType = { _, _ -> "gallery_item" }) { index, item ->
            val installed = existingIds.contains(item.workflow.id)
            RelaySegmentedRow(
                title = item.workflow.name,
                subtitle = item.workflow.description,
                position = segmentPosition(index, visibleItems.size),
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                leading = {
                    Icon(
                        imageVector = item.icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                },
                trailing = {
                    FilledTonalButton(
                        onClick = { onInstallTemplate(item.workflow) },
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)
                    ) {
                        Text(if (installed) "Added" else "Add")
                    }
                },
                onClick = { previewItem = item }
            )
        }
    }

    previewItem?.let { item ->
        val installed = existingIds.contains(item.workflow.id)
        ModalBottomSheet(onDismissRequest = { previewItem = null }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp, vertical = 8.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(item.workflow.name, style = MaterialTheme.typography.titleLarge)
                Text(
                    text = item.workflow.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text(
                    text = "Steps (${item.workflow.actions.size})",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                item.workflow.actions.forEachIndexed { idx, act ->
                    Text(
                        text = "${idx + 1}. ${act.label}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Spacer(Modifier.height(4.dp))
                Button(
                    onClick = {
                        onInstallTemplate(item.workflow)
                        previewItem = null
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (installed) "Re-install rule" else "Add rule")
                }
            }
        }
    }
}

// ============================================================================
// TAB 3: SETTINGS (Pure Pixel Settings hub — 4 clean rows opening sheets)
// ============================================================================
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConsoleScreen(
    workflows: List<Workflow>,
    variables: List<VariableEntry>,
    logs: List<ExecutionLog>,
    onBindQuickTile: (Int, String) -> Unit,
    onSetVariable: (String, String, Boolean) -> Unit,
    onDeleteVariable: (String) -> Unit,
    onClearLogs: () -> Unit,
    onExportJson: () -> String,
    onImportJson: (String) -> Unit,
    bottomContentPadding: Dp = 96.dp,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var activeSheet by remember { mutableStateOf<SettingsSheet?>(null) }
    var permRefreshTick by remember { mutableIntStateOf(0) }
    var tileTick by remember { mutableIntStateOf(0) }

    var pendingRationale by remember { mutableStateOf<Pair<String, Array<String>>?>(null) }
    val hostActivity = context as? Activity

    val runtimePermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        permRefreshTick++
        val permanentlyDenied = results.entries.any { (perm, granted) ->
            !granted && hostActivity != null && !ActivityCompat.shouldShowRequestPermissionRationale(hostActivity, perm)
        }
        if (permanentlyDenied) {
            Toast.makeText(context, "Permission denied — open App Settings to enable it", Toast.LENGTH_SHORT).show()
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.fromParts("package", context.packageName, null)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
        }
    }

    fun requestPermissionsSafely(label: String, perms: Array<String>) {
        val needed = perms.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }.toTypedArray()
        if (needed.isEmpty()) {
            permRefreshTick++
            return
        }
        val showRationale = hostActivity != null && needed.any {
            ActivityCompat.shouldShowRequestPermissionRationale(hostActivity, it)
        }
        if (showRationale) {
            pendingRationale = label to needed
        } else {
            runtimePermLauncher.launch(needed)
        }
    }

    val calendarOk = remember(permRefreshTick) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
    }
    val contactsOk = remember(permRefreshTick) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
    }
    val locationOk = remember(permRefreshTick) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }
    val bgLocationOk = remember(permRefreshTick) {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
    }
    val bluetoothOk = remember(permRefreshTick) {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    }
    val notifPostOk = remember(permRefreshTick) {
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }
    val dndOk = remember(permRefreshTick) {
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)?.isNotificationPolicyAccessGranted == true
    }
    val writeSettingsOk = remember(permRefreshTick) { Settings.System.canWrite(context) }
    val a11yOk = remember(permRefreshTick) { RelayAccessibilityService.instance != null }
    val notifListenerOk = remember(permRefreshTick) { RelayNotificationListener.instance != null }
    val overlayOk = remember(permRefreshTick) { Settings.canDrawOverlays(context) }
    val shizukuOk = remember(permRefreshTick) { ShizukuBackend.hasPermission() }
    val termuxOk = remember(permRefreshTick) {
        ContextCompat.checkSelfPermission(context, "com.termux.permission.RUN_COMMAND") == PackageManager.PERMISSION_GRANTED
    }

    val activePermCount = listOf(
        calendarOk, contactsOk, locationOk, bgLocationOk, bluetoothOk, notifPostOk,
        dndOk, writeSettingsOk, a11yOk, notifListenerOk, overlayOk, shizukuOk, termuxOk
    ).count { it }

    val boundTileCount = remember(workflows, tileTick) {
        (1..3).count { slot -> workflows.any { wf -> wf.triggers.any { it is TriggerSpec.QuickTile && it.tileSlot == slot } } }
    }

    var syncCfg by remember { mutableStateOf(CloudSyncManager.loadConfig(context)) }
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    val activitySubtitle = remember(logs) {
        val latest = logs.firstOrNull()
        if (latest == null) "No runs yet"
        else "${logs.size} recent · Last at ${timeFmt.format(Date(latest.timestampMs))}"
    }
    val syncSubtitle = remember(variables, syncCfg) {
        val v = "${variables.size} ${if (variables.size == 1) "variable" else "variables"}"
        val s = if (syncCfg.target.isBlank()) "Local backup" else "${syncCfg.provider} sync"
        "$v · $s"
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 140.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        item(key = "header") {
            Text(
                text = "Settings",
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(bottom = 20.dp)
            )
        }

        item(key = "row_activity") {
            RelaySegmentedRow(
                title = "Activity log",
                subtitle = activitySubtitle,
                position = SegmentPosition.First,
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                leading = { Icon(Icons.Rounded.History, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                onClick = { activeSheet = SettingsSheet.ACTIVITY }
            )
        }

        item(key = "row_permissions") {
            RelaySegmentedRow(
                title = "Permissions & bridges",
                subtitle = "$activePermCount of 13 enabled",
                position = SegmentPosition.Middle,
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                leading = { Icon(Icons.Rounded.Shield, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                onClick = {
                    permRefreshTick++
                    activeSheet = SettingsSheet.PERMISSIONS
                }
            )
        }

        item(key = "row_tiles") {
            RelaySegmentedRow(
                title = "Quick Settings tiles",
                subtitle = "$boundTileCount of 3 tiles bound",
                position = SegmentPosition.Middle,
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                leading = { Icon(Icons.Rounded.Dashboard, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                onClick = {
                    tileTick++
                    activeSheet = SettingsSheet.QS_TILES
                }
            )
        }

        item(key = "row_vars_sync") {
            RelaySegmentedRow(
                title = "Variables & backup",
                subtitle = syncSubtitle,
                position = SegmentPosition.Last,
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                leading = { Icon(Icons.Rounded.CloudDone, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                onClick = { activeSheet = SettingsSheet.VARIABLES_SYNC }
            )
        }
    }

    // Focused Sheets for each Settings section
    pendingRationale?.let { (label, perms) ->
        AlertDialog(
            onDismissRequest = { pendingRationale = null },
            title = { Text("$label permission required") },
            text = { Text("Relay uses $label access only when running workflows you configure. Continue to grant this permission.") },
            confirmButton = {
                TextButton(onClick = {
                    pendingRationale = null
                    runtimePermLauncher.launch(perms)
                }) { Text("Continue") }
            },
            dismissButton = {
                TextButton(onClick = { pendingRationale = null }) { Text("Cancel") }
            }
        )
    }

    when (activeSheet) {
        SettingsSheet.ACTIVITY -> {
            ModalBottomSheet(onDismissRequest = { activeSheet = null }) {
                ActivityLogSheet(
                    logs = logs,
                    onClear = onClearLogs
                )
            }
        }
        SettingsSheet.PERMISSIONS -> {
            ModalBottomSheet(onDismissRequest = { activeSheet = null }) {
                PermissionsSheet(
                    context = context,
                    calendarOk = calendarOk,
                    contactsOk = contactsOk,
                    locationOk = locationOk,
                    bgLocationOk = bgLocationOk,
                    bluetoothOk = bluetoothOk,
                    notifPostOk = notifPostOk,
                    dndOk = dndOk,
                    writeSettingsOk = writeSettingsOk,
                    a11yOk = a11yOk,
                    notifListenerOk = notifListenerOk,
                    overlayOk = overlayOk,
                    shizukuOk = shizukuOk,
                    termuxOk = termuxOk,
                    onRequestPerms = { label, perms -> requestPermissionsSafely(label, perms) }
                )
            }
        }
        SettingsSheet.QS_TILES -> {
            ModalBottomSheet(onDismissRequest = { activeSheet = null }) {
                QsTilesSheet(
                    workflows = workflows,
                    onBindQuickTile = { slot, wfId -> onBindQuickTile(slot, wfId); tileTick++ }
                )
            }
        }
        SettingsSheet.VARIABLES_SYNC -> {
            ModalBottomSheet(onDismissRequest = { activeSheet = null }) {
                VariablesAndSyncSheet(
                    context = context,
                    variables = variables,
                    syncCfg = syncCfg,
                    onSyncCfgChange = {
                        syncCfg = it
                        CloudSyncManager.saveConfig(context, it)
                    },
                    onSetVariable = onSetVariable,
                    onDeleteVariable = onDeleteVariable,
                    onExportJson = onExportJson,
                    onImportJson = onImportJson
                )
            }
        }
        null -> Unit
    }
}

@Composable
private fun ActivityLogSheet(
    logs: List<ExecutionLog>,
    onClear: () -> Unit
) {
    val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
    var expandedId by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(bottom = 24.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Activity log", style = MaterialTheme.typography.titleLarge)
            if (logs.isNotEmpty()) {
                TextButton(onClick = onClear) { Text("Clear") }
            }
        }
        if (logs.isEmpty()) {
            Text(
                "No rules have run yet.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 16.dp)
            )
        } else {
            LazyColumn(
                modifier = Modifier.heightIn(max = 460.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                val recent = logs.take(25)
                itemsIndexed(recent, key = { _, l -> l.id }, contentType = { _, _ -> "log_row" }) { idx, log ->
                    val expanded = expandedId == log.id
                    RelaySegmentedRow(
                        title = log.workflowName,
                        subtitle = "${timeFmt.format(Date(log.timestampMs))} · ${log.summary}",
                        position = segmentPosition(idx, recent.size),
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        leading = {
                            Icon(
                                imageVector = if (log.success) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = if (log.success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                            )
                        },
                        supportingExtra = if (expanded && log.traces.isNotEmpty()) {
                            {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(3.dp),
                                    modifier = Modifier.padding(top = 6.dp)
                                ) {
                                    log.traces.forEach { t ->
                                        Text(
                                            text = "${if (t.success) "✓" else "✕"} ${t.blockLabel} (${t.durationMs}ms)",
                                            style = RelayMonoStyle,
                                            color = if (t.success) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                            }
                        } else null,
                        onClick = { expandedId = if (expanded) null else log.id }
                    )
                }
            }
        }
    }
}

@Composable
private fun PermissionsSheet(
    context: Context,
    calendarOk: Boolean,
    contactsOk: Boolean,
    locationOk: Boolean,
    bgLocationOk: Boolean,
    bluetoothOk: Boolean,
    notifPostOk: Boolean,
    dndOk: Boolean,
    writeSettingsOk: Boolean,
    a11yOk: Boolean,
    notifListenerOk: Boolean,
    overlayOk: Boolean,
    shizukuOk: Boolean,
    termuxOk: Boolean,
    onRequestPerms: (String, Array<String>) -> Unit
) {
    val rows = listOf(
        Triple("Calendar", calendarOk) { onRequestPerms("Calendar", arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)) },
        Triple("Contacts", contactsOk) { onRequestPerms("Contacts", arrayOf(Manifest.permission.READ_CONTACTS)) },
        Triple("Location", locationOk) { onRequestPerms("Location", arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) },
        Triple("Background location", bgLocationOk) {
            if (!locationOk) {
                Toast.makeText(context, "Grant foreground Location first", Toast.LENGTH_SHORT).show()
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                onRequestPerms("Background location", arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION))
            }
        },
        Triple("Bluetooth", bluetoothOk) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                onRequestPerms("Bluetooth", arrayOf(Manifest.permission.BLUETOOTH_CONNECT))
            }
        },
        Triple("Notifications", notifPostOk) {
            if (Build.VERSION.SDK_INT >= 33) onRequestPerms("Notifications", arrayOf(Manifest.permission.POST_NOTIFICATIONS))
        },
        Triple("Do Not Disturb", dndOk) {
            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        },
        Triple("System settings", writeSettingsOk) {
            context.startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        },
        Triple("Accessibility", a11yOk) {
            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        },
        Triple("Notification listener", notifListenerOk) {
            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        },
        Triple("Display over apps", overlayOk) {
            context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        },
        Triple("Shizuku", shizukuOk) { ShizukuBackend.requestPermission() },
        Triple("Termux bridge", termuxOk) { onRequestPerms("Termux bridge", arrayOf("com.termux.permission.RUN_COMMAND")) }
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(bottom = 24.dp)
    ) {
        Text("Permissions & bridges", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = 12.dp))
        LazyColumn(
            modifier = Modifier.heightIn(max = 460.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            itemsIndexed(rows, key = { _, (label, _, _) -> label }, contentType = { _, _ -> "perm_row" }) { idx, (label, ok, action) ->
                RelaySegmentedRow(
                    title = label,
                    subtitle = if (ok) "Allowed" else "Tap to allow",
                    position = segmentPosition(idx, rows.size),
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    trailing = {
                        Icon(
                            imageVector = if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.ChevronRight,
                            contentDescription = null,
                            tint = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    },
                    onClick = { if (!ok) action() }
                )
            }
            item(key = "webhook_info") {
                Spacer(Modifier.height(10.dp))
                RelaySegmentedRow(
                    title = "Local webhook endpoint",
                    subtitle = "POST http://127.0.0.1:8765/run/{id}",
                    position = SegmentPosition.First,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    trailing = { Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy endpoint", modifier = Modifier.size(18.dp)) },
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("Relay Webhook", "http://127.0.0.1:8765/run/"))
                        Toast.makeText(context, "Endpoint copied", Toast.LENGTH_SHORT).show()
                    }
                )
                Spacer(Modifier.height(2.dp))
                RelaySegmentedRow(
                    title = "Webhook bearer token",
                    subtitle = "Required in Authorization header",
                    position = SegmentPosition.Last,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    trailing = { Icon(Icons.Rounded.Key, contentDescription = "Copy token", modifier = Modifier.size(18.dp)) },
                    onClick = {
                        val token = SecretVault.getOrCreateWebhookToken(context)
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("Relay Webhook Token", token))
                        Toast.makeText(context, "Bearer token copied", Toast.LENGTH_SHORT).show()
                    }
                )
            }
        }
    }
}

@Composable
private fun QsTilesSheet(
    workflows: List<Workflow>,
    onBindQuickTile: (Int, String) -> Unit
) {
    var pickingSlot by remember { mutableStateOf<Int?>(null) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text("Quick Settings tiles", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = 12.dp))
        listOf(1, 2, 3).forEachIndexed { idx, slot ->
            val bound = workflows.firstOrNull { wf ->
                wf.triggers.any { it is TriggerSpec.QuickTile && it.tileSlot == slot }
            }
            RelaySegmentedRow(
                title = "Tile #$slot",
                subtitle = bound?.name ?: "Not assigned",
                position = segmentPosition(idx, 3),
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                trailing = { Text(if (bound == null) "Assign" else "Change", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary) },
                onClick = { pickingSlot = slot }
            )
        }
    }

    pickingSlot?.let { slot ->
        AlertDialog(
            onDismissRequest = { pickingSlot = null },
            title = { Text("Assign Tile #$slot") },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 280.dp)) {
                    items(workflows, key = { it.id }, contentType = { "qs_wf" }) { wf ->
                        TextButton(
                            onClick = {
                                onBindQuickTile(slot, wf.id)
                                pickingSlot = null
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(wf.name) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pickingSlot = null }) { Text("Close") } }
        )
    }
}

@Composable
private fun VariablesAndSyncSheet(
    context: Context,
    variables: List<VariableEntry>,
    syncCfg: CloudSyncConfig,
    onSyncCfgChange: (CloudSyncConfig) -> Unit,
    onSetVariable: (String, String, Boolean) -> Unit,
    onDeleteVariable: (String) -> Unit,
    onExportJson: () -> String,
    onImportJson: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var newKey by remember { mutableStateOf("") }
    var newVal by remember { mutableStateOf("") }
    var showCloudForm by remember { mutableStateOf(false) }
    var syncBusy by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(onExportJson().toByteArray()) }
                Toast.makeText(context, "Backup saved", Toast.LENGTH_SHORT).show()
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                val txt = context.contentResolver.openInputStream(uri)?.bufferedReader()?.readText().orEmpty()
                onImportJson(txt)
                Toast.makeText(context, "Rules imported", Toast.LENGTH_SHORT).show()
            }
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 520.dp)
            .navigationBarsPadding()
            .padding(horizontal = 20.dp),
        contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "v_title") { Text("Variables & backup", style = MaterialTheme.typography.titleLarge) }
        item(key = "v_input") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(value = newKey, onValueChange = { newKey = it }, label = { Text("Key") }, singleLine = true, modifier = Modifier.weight(1f))
                OutlinedTextField(value = newVal, onValueChange = { newVal = it }, label = { Text("Value") }, singleLine = true, modifier = Modifier.weight(1f))
                FilledTonalButton(onClick = {
                    if (newKey.isNotBlank()) {
                        onSetVariable(newKey.trim(), newVal, false)
                        newKey = ""
                        newVal = ""
                    }
                }) { Text("Add") }
            }
        }
        items(variables, key = { it.key }, contentType = { "var_row" }) { v ->
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("%${v.key} = ${if (v.isSecret) "••••" else v.value}", style = RelayMonoStyle, modifier = Modifier.weight(1f))
                IconButton(onClick = { onDeleteVariable(v.key) }) {
                    Icon(Icons.Rounded.Delete, contentDescription = "Delete variable", modifier = Modifier.size(18.dp))
                }
            }
        }
        item(key = "backup_div") { HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant) }
        item(key = "backup_btns") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(
                    onClick = { exportLauncher.launch("relay-backup.relay.json") },
                    modifier = Modifier.weight(1f)
                ) { Text("Export JSON") }
                OutlinedButton(
                    onClick = { importLauncher.launch(arrayOf("application/json", "*/*")) },
                    modifier = Modifier.weight(1f)
                ) { Text("Import JSON") }
            }
        }
        item(key = "cloud_toggle") {
            TextButton(onClick = { showCloudForm = !showCloudForm }) {
                Text(if (showCloudForm) "Hide encrypted cloud sync" else "Configure encrypted cloud sync")
            }
        }
        if (showCloudForm) {
            item(key = "cloud_form") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = syncCfg.target,
                        onValueChange = { onSyncCfgChange(syncCfg.copy(target = it)) },
                        label = { Text("GitHub repo (owner/repo) or WebDAV URL") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = syncCfg.token,
                        onValueChange = { onSyncCfgChange(syncCfg.copy(token = it)) },
                        label = { Text("Token") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = syncCfg.passphrase,
                        onValueChange = { onSyncCfgChange(syncCfg.copy(passphrase = it)) },
                        label = { Text("Encryption passphrase") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(
                            enabled = !syncBusy && syncCfg.target.isNotBlank(),
                            onClick = {
                                syncBusy = true
                                scope.launch {
                                    val res = CloudSyncManager.pushEncryptedBackup(context, onExportJson())
                                    syncBusy = false
                                    Toast.makeText(context, res.fold({ it }, { "Failed: ${it.message}" }), Toast.LENGTH_LONG).show()
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text(if (syncBusy) "Syncing..." else "Push") }
                        OutlinedButton(
                            enabled = !syncBusy && syncCfg.target.isNotBlank(),
                            onClick = {
                                syncBusy = true
                                scope.launch {
                                    val res = CloudSyncManager.pullEncryptedBackup(context)
                                    syncBusy = false
                                    res.onSuccess { onImportJson(it) }
                                        .onFailure { Toast.makeText(context, "Pull failed: ${it.message}", Toast.LENGTH_LONG).show() }
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Pull") }
                    }
                }
            }
        }
    }
}

private fun buildGalleryCatalog(): List<GalleryItem> {
    val starter = StarterGallery.templates().map { wf ->
        val (cat, icon) = when {
            wf.actions.any { it is ActionBlock.TermuxCommand } -> GalleryCategory.BRIDGES to Icons.Rounded.Terminal
            wf.actions.any { it is ActionBlock.OcrExtractText } -> GalleryCategory.SHORTCUTS to Icons.Rounded.DocumentScanner
            wf.actions.any { it is ActionBlock.MakePdf } -> GalleryCategory.SHORTCUTS to Icons.Rounded.PictureAsPdf
            else -> GalleryCategory.SHORTCUTS to Icons.Rounded.AutoAwesome
        }
        GalleryItem(wf, cat, icon)
    }

    val extra = listOf(
        GalleryItem(
            workflow = Workflow(
                id = "tpl_night_quiet",
                name = "Night quiet hours",
                description = "Turns on Do Not Disturb and silent ringer at 22:30.",
                kind = WorkflowKind.RULE,
                enabled = true,
                triggers = listOf(TriggerSpec.TimeSchedule(hour = 22, minute = 30)),
                actions = listOf(
                    ActionBlock.SetDnd(mode = "PRIORITY"),
                    ActionBlock.SetRingerMode(mode = "SILENT")
                ),
                exitActions = listOf(
                    ActionBlock.SetDnd(mode = "OFF"),
                    ActionBlock.SetRingerMode(mode = "NORMAL")
                )
            ),
            category = GalleryCategory.POWER,
            icon = Icons.Rounded.Bedtime
        ),
        GalleryItem(
            workflow = Workflow(
                id = "tpl_low_battery_guard",
                name = "Low battery dim",
                description = "Dims screen brightness to 25% when battery drops below 20%.",
                kind = WorkflowKind.RULE,
                enabled = true,
                triggers = listOf(TriggerSpec.BatteryLevel(thresholdPercent = 20, below = true)),
                constraints = listOf(ConstraintSpec.ChargingRequired(mustBeCharging = false)),
                actions = listOf(
                    ActionBlock.SetBrightness(percent = 25),
                    ActionBlock.ShowNotification(titleExpr = "Battery saver", bodyExpr = "Brightness dimmed to 25%.")
                )
            ),
            category = GalleryCategory.POWER,
            icon = Icons.Rounded.BatteryAlert
        ),
        GalleryItem(
            workflow = Workflow(
                id = "tpl_home_wifi_comfort",
                name = "Home Wi-Fi ring",
                description = "Switches ringer to normal when connected to your home Wi-Fi.",
                kind = WorkflowKind.RULE,
                enabled = true,
                triggers = listOf(TriggerSpec.WifiState(onConnect = true, ssidFilter = "HomeWiFi")),
                actions = listOf(
                    ActionBlock.SetRingerMode(mode = "NORMAL"),
                    ActionBlock.SetVolume(stream = "MEDIA", percent = 60)
                )
            ),
            category = GalleryCategory.CONNECTIVITY,
            icon = Icons.Rounded.Wifi
        )
    )
    return starter + extra
}
