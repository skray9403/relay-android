package com.relay.automation.ui.screens

import android.Manifest
import android.app.NotificationManager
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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.relay.automation.backend.*
import com.relay.automation.data.CloudSyncManager
import com.relay.automation.data.StarterGallery
import com.relay.automation.model.*
import com.relay.automation.ui.MainActivity
import com.relay.automation.ui.components.RelaySegmentedRow
import com.relay.automation.ui.components.SectionHeaderLabel
import com.relay.automation.ui.components.SignalPillBadge
import com.relay.automation.ui.components.segmentPosition
import com.relay.automation.ui.components.toShape
import com.relay.automation.ui.theme.RelayMonoStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class RelayFilter(val label: String) {
    ALL("All"),
    AUTO("Auto"),
    SHORTCUTS("Shortcuts")
}

private enum class GalleryCategory(val label: String) {
    ALL("All"),
    SHORTCUTS("Shortcuts"),
    BRIDGES("Termux & Bridges"),
    CONNECTIVITY("Connectivity"),
    POWER("Battery & Power")
}

private data class GalleryItem(
    val workflow: Workflow,
    val category: GalleryCategory,
    val backendBadge: String,
    val pipelineSummary: String
)

// ============================================================================
// TAB 1: RELAYS (SIGNAL SWITCHBOARD)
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
    bottomContentPadding: Dp = 96.dp
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var filter by rememberSaveable { mutableStateOf(RelayFilter.ALL) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var runningIds by remember { mutableStateOf(setOf<String>()) }
    var lastLatencyMs by remember { mutableStateOf(mapOf<String, Pair<Boolean, Long>>()) }

    val quickRunList = remember(workflows) {
        workflows.filter {
            it.kind == WorkflowKind.SHORTCUT ||
                it.triggers.any { t -> t is TriggerSpec.Manual || t is TriggerSpec.QuickTile }
        }
    }

    val filtered = remember(workflows, filter, query) {
        workflows.filter { wf ->
            val matchesFilter = when (filter) {
                RelayFilter.ALL -> true
                RelayFilter.AUTO -> wf.kind == WorkflowKind.RULE || wf.kind == WorkflowKind.MACRO
                RelayFilter.SHORTCUTS -> wf.kind == WorkflowKind.SHORTCUT
            }
            val q = query.trim()
            val matchesQuery = q.isEmpty() ||
                wf.name.contains(q, ignoreCase = true) ||
                wf.description.contains(q, ignoreCase = true) ||
                wf.triggers.any { it.summary.contains(q, ignoreCase = true) } ||
                wf.actions.any { it.label.contains(q, ignoreCase = true) }
            matchesFilter && matchesQuery
        }
    }

    val armedList = remember(filtered) { filtered.filter { it.enabled } }
    val pausedList = remember(filtered) { filtered.filter { !it.enabled } }
    val totalArmed = remember(workflows) { workflows.count { it.enabled } }

    fun triggerRun(wf: Workflow) {
        if (wf.id in runningIds) return
        runningIds = runningIds + wf.id
        scope.launch {
            val started = System.currentTimeMillis()
            val log = onRun(wf)
            val elapsed = log.traces.sumOf { it.durationMs }.takeIf { it > 0 }
                ?: (System.currentTimeMillis() - started).coerceAtLeast(1L)
            runningIds = runningIds - wf.id
            lastLatencyMs = lastLatencyMs + (wf.id to (log.success to elapsed))
            delay(4500)
            lastLatencyMs = lastLatencyMs - wf.id
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = bottomContentPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Floating pill top chrome
        item(key = "header") {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Relay",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        SignalPillBadge(
                            text = "$totalArmed armed",
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                            monospace = true
                        )
                    }
                    IconButton(
                        onClick = {
                            searchOpen = !searchOpen
                            if (!searchOpen) query = ""
                        },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = if (searchOpen) Icons.Rounded.Close else Icons.Rounded.Search,
                            contentDescription = if (searchOpen) "Close search" else "Search relays"
                        )
                    }
                }
            }
        }

        if (searchOpen) {
            item(key = "search_field") {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search relays, triggers, or actions") },
                    singleLine = true,
                    shape = RoundedCornerShape(20.dp),
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // Connected 3-segment filter bar
        item(key = "filter_bar") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                RelayFilter.entries.forEachIndexed { idx, f ->
                    val selected = filter == f
                    val shape = when (idx) {
                        0 -> RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp, topEnd = 6.dp, bottomEnd = 6.dp)
                        RelayFilter.entries.lastIndex -> RoundedCornerShape(topStart = 6.dp, bottomStart = 6.dp, topEnd = 20.dp, bottomEnd = 20.dp)
                        else -> RoundedCornerShape(6.dp)
                    }
                    Surface(
                        shape = shape,
                        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                        contentColor = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .weight(1f)
                            .clip(shape)
                            .clickable { filter = f }
                    ) {
                        Box(
                            modifier = Modifier.padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = f.label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    }
                }
            }
        }

        // Quick Run Strip
        if (quickRunList.isNotEmpty() && query.isBlank()) {
            item(key = "quick_run_header") {
                SectionHeaderLabel(title = "Quick run", count = quickRunList.size)
            }
            item(key = "quick_run_strip") {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(quickRunList, key = { "qr_${it.id}" }) { wf ->
                        val isRunning = wf.id in runningIds
                        val lastResult = lastLatencyMs[wf.id]
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier
                                .width(196.dp)
                                .clip(RoundedCornerShape(20.dp))
                                .clickable { onEdit(wf) }
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = if (lastResult != null) {
                                            if (lastResult.first) MaterialTheme.colorScheme.tertiaryContainer
                                            else MaterialTheme.colorScheme.errorContainer
                                        } else MaterialTheme.colorScheme.primaryContainer,
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(CircleShape)
                                            .clickable { triggerRun(wf) }
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            when {
                                                isRunning -> CircularProgressIndicator(
                                                    modifier = Modifier.size(18.dp),
                                                    strokeWidth = 2.dp
                                                )
                                                lastResult != null -> Icon(
                                                    imageVector = if (lastResult.first) Icons.Rounded.Check else Icons.Rounded.PriorityHigh,
                                                    contentDescription = "Run result",
                                                    tint = if (lastResult.first) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onErrorContainer,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                                else -> Icon(
                                                    imageVector = Icons.Rounded.PlayArrow,
                                                    contentDescription = "Run ${wf.name}",
                                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                    modifier = Modifier.size(22.dp)
                                                )
                                            }
                                        }
                                    }

                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        if (lastResult != null) {
                                            SignalPillBadge(
                                                text = "${lastResult.second}ms",
                                                containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                                                contentColor = MaterialTheme.colorScheme.onSurface,
                                                monospace = true
                                            )
                                        }
                                        IconButton(
                                            onClick = { pinWorkflowShortcut(context, wf) },
                                            modifier = Modifier.size(30.dp)
                                        ) {
                                            Icon(
                                                Icons.Rounded.PushPin,
                                                contentDescription = "Pin to home screen",
                                                modifier = Modifier.size(16.dp),
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = wf.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${wf.actions.size} step${if (wf.actions.size == 1) "" else "s"} · ${wf.kind.name.lowercase().replaceFirstChar { it.uppercase() }}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Empty state
        if (filtered.isEmpty()) {
            item(key = "empty_state") {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Bolt,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(32.dp)
                        )
                        Text(
                            text = if (query.isNotBlank()) "No relays match \"$query\"" else "No relays yet",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = "Start from a ready-made recipe in Gallery or tap New relay.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FilledTonalButton(onClick = onOpenGallery) {
                            Text("Browse gallery")
                        }
                    }
                }
            }
        }

        // Armed relays section
        if (armedList.isNotEmpty()) {
            item(key = "armed_header") {
                SectionHeaderLabel(title = "Armed", count = armedList.size)
            }
            item(key = "armed_group") {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    armedList.forEachIndexed { idx, wf ->
                        val missingPerm = remember(wf) { missingPermissionLabel(context, wf) }
                        val triggerText = wf.triggers.joinToString(" · ") { it.summary }.ifBlank { "Manual" }
                        val actionCount = "${wf.actions.size} action${if (wf.actions.size == 1) "" else "s"}"
                        RelaySegmentedRow(
                            title = wf.name,
                            subtitle = "$triggerText  ->  $actionCount",
                            position = segmentPosition(idx, armedList.size),
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                            selected = wf.id == selectedWorkflowId,
                            indicatorColor = if (missingPerm != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
                            supportingExtra = if (wf.constraints.isNotEmpty() || missingPerm != null) {
                                {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (wf.constraints.isNotEmpty()) {
                                            SignalPillBadge(
                                                text = "${wf.constraints.size} guard${if (wf.constraints.size == 1) "" else "s"}",
                                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        if (missingPerm != null) {
                                            SignalPillBadge(
                                                text = "Needs $missingPerm",
                                                containerColor = MaterialTheme.colorScheme.errorContainer,
                                                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .clickable(onClick = onOpenConsole)
                                            )
                                        }
                                    }
                                }
                            } else null,
                            trailing = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        onClick = { triggerRun(wf) },
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        if (wf.id in runningIds) {
                                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                        } else {
                                            Icon(Icons.Rounded.PlayArrow, contentDescription = "Run ${wf.name}")
                                        }
                                    }
                                    Switch(
                                        checked = wf.enabled,
                                        onCheckedChange = { onToggle(wf.id, it) }
                                    )
                                }
                            },
                            onClick = { onEdit(wf) }
                        )
                    }
                }
            }
        }

        // Paused relays section
        if (pausedList.isNotEmpty()) {
            item(key = "paused_header") {
                SectionHeaderLabel(title = "Paused", count = pausedList.size)
            }
            item(key = "paused_group") {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    pausedList.forEachIndexed { idx, wf ->
                        val triggerText = wf.triggers.joinToString(" · ") { it.summary }.ifBlank { "Manual" }
                        RelaySegmentedRow(
                            title = wf.name,
                            subtitle = "$triggerText  ->  ${wf.actions.size} ${if (wf.actions.size == 1) "action" else "actions"}",
                            position = segmentPosition(idx, pausedList.size),
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            selected = wf.id == selectedWorkflowId,
                            trailing = {
                                Switch(
                                    checked = wf.enabled,
                                    onCheckedChange = { onToggle(wf.id, it) }
                                )
                            },
                            onClick = { onEdit(wf) }
                        )
                    }
                }
            }
        }
    }
}

// ============================================================================
// TAB 2: GALLERY (CURATED RECIPES + STARTER GALLERY)
// ============================================================================
@Composable
fun GalleryScreen(
    installedWorkflows: List<Workflow>,
    onInstallTemplate: (Workflow) -> Unit,
    bottomContentPadding: Dp = 96.dp
) {
    var selectedCategory by rememberSaveable { mutableStateOf(GalleryCategory.ALL) }
    var expandedGalleryId by rememberSaveable { mutableStateOf<String?>(null) }

    val catalog = remember { buildGalleryCatalog() }
    val filtered = remember(catalog, selectedCategory) {
        if (selectedCategory == GalleryCategory.ALL) catalog
        else catalog.filter { it.category == selectedCategory }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = bottomContentPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "gallery_header") {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Gallery",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    SignalPillBadge(
                        text = "${catalog.size} recipes",
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        monospace = true
                    )
                }
            }
        }

        item(key = "gallery_chips") {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(GalleryCategory.entries, key = { it.name }) { cat ->
                    FilterChip(
                        selected = selectedCategory == cat,
                        onClick = { selectedCategory = cat },
                        label = { Text(cat.label) }
                    )
                }
            }
        }

        items(filtered, key = { it.workflow.id }) { item ->
            val installed = installedWorkflows.any { it.id == item.workflow.id }
            val isExpanded = expandedGalleryId == item.workflow.id
            Surface(
                onClick = { expandedGalleryId = if (isExpanded) null else item.workflow.id },
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = item.workflow.name,
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.width(8.dp))
                        SignalPillBadge(
                            text = item.backendBadge,
                            containerColor = when (item.backendBadge) {
                                "Termux" -> MaterialTheme.colorScheme.tertiaryContainer
                                "Shizuku" -> MaterialTheme.colorScheme.secondaryContainer
                                else -> MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            contentColor = when (item.backendBadge) {
                                "Termux" -> MaterialTheme.colorScheme.onTertiaryContainer
                                "Shizuku" -> MaterialTheme.colorScheme.onSecondaryContainer
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }

                    Text(
                        text = item.workflow.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = if (isExpanded) 10 else 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    AnimatedVisibility(visible = isExpanded) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(top = 4.dp)
                        ) {
                            item.workflow.actions.forEachIndexed { idx, act ->
                                Text(
                                    text = "${idx + 1}. ${act.label}",
                                    style = RelayMonoStyle,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = item.pipelineSummary,
                            style = RelayMonoStyle,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${item.workflow.actions.size} ${if (item.workflow.actions.size == 1) "action" else "actions"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FilledTonalButton(
                            onClick = { onInstallTemplate(item.workflow) },
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                imageVector = if (installed) Icons.Rounded.Refresh else Icons.Rounded.Add,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(if (installed) "Re-install" else "Add")
                        }
                    }
                }
            }
        }
    }
}

// ============================================================================
// TAB 3: CONSOLE (3-TIER CAPABILITIES, QS TILES, VARS, SYNC, MINI SPINE TRACES)
// ============================================================================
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
    bottomContentPadding: Dp = 96.dp
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var newVarKey by remember { mutableStateOf("") }
    var newVarVal by remember { mutableStateOf("") }
    var showImportDialog by remember { mutableStateOf(false) }
    var importText by remember { mutableStateOf("") }
    var expandedLogIds by remember { mutableStateOf(setOf<String>()) }
    var permTick by remember { mutableIntStateOf(0) }
    var bindingTileSlot by remember { mutableStateOf<Int?>(null) }
    var syncCfg by remember { mutableStateOf(CloudSyncManager.loadConfig(context)) }
    var syncBusy by remember { mutableStateOf(false) }
    var showSyncForm by rememberSaveable { mutableStateOf(false) }
    var showSyncTools by rememberSaveable { mutableStateOf(syncCfg.target.isNotBlank()) }
    val localIp = remember { readLocalWifiIp(context) }

    val runtimePermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permTick++ }

    val exportEncryptedLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        if (uri != null) {
            runCatching {
                val enc = CloudSyncManager.encryptToEnvelope(onExportJson(), syncCfg.passphrase)
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(enc.toByteArray(Charsets.UTF_8))
                }
            }.onSuccess {
                Toast.makeText(context, "Exported encrypted .relay.enc", Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                Toast.makeText(context, "Encrypted export failed: ${err.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    val importEncryptedLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                val raw = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                CloudSyncManager.decryptFromEnvelope(raw, syncCfg.passphrase)
            }.onSuccess { plain ->
                if (plain.isNotBlank()) onImportJson(plain)
            }.onFailure { err ->
                Toast.makeText(context, "Decrypt/import failed: ${err.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    val exportFileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(onExportJson().toByteArray(Charsets.UTF_8))
                }
            }.onSuccess {
                Toast.makeText(context, "Exported .relay backup file", Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                Toast.makeText(context, "Export failed: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val importFileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            }.onSuccess { raw ->
                if (raw.isNotBlank()) onImportJson(raw)
            }.onFailure { err ->
                Toast.makeText(context, "Import failed: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    val hasDnd = nm.isNotificationPolicyAccessGranted
    val hasWriteSettings = Settings.System.canWrite(context)
    val hasOverlay = Settings.canDrawOverlays(context)
    val hasAccessibility = RelayAccessibilityService.instance != null
    val hasNotifListener = RelayNotificationListener.instance != null
    val hasShizuku = ShizukuBackend.hasPermission()
    val plugins = remember { TaskerPluginHost.discoverPlugins(context) }

    val hasCalendar = remember(permTick) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED
    }
    val hasContacts = remember(permTick) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
    }
    val hasLocation = remember(permTick) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }
    val hasNotifPerm = remember(permTick) {
        Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }
    val hasTermuxPerm = remember(permTick) {
        ContextCompat.checkSelfPermission(context, TermuxBridge.PERMISSION_RUN_COMMAND) == PackageManager.PERMISSION_GRANTED
    }
    val isInstalled = { pkg: String ->
        runCatching { context.packageManager.getPackageInfo(pkg, 0); true }.getOrDefault(false)
    }
    val hasTermuxApp = remember { isInstalled("com.termux") }
    val hasMacroDroidApp = remember { isInstalled("com.arlosoft.macrodroid") }
    val hasTaskerApp = remember { isInstalled("net.dinglisch.android.taskerm") }

    val tier1Items = listOf(
        Triple("Calendar access", hasCalendar) {
            runtimePermLauncher.launch(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR))
        },
        Triple("Contacts access", hasContacts) {
            runtimePermLauncher.launch(arrayOf(Manifest.permission.READ_CONTACTS))
        },
        Triple("Location & GPS", hasLocation) {
            runtimePermLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        },
        Triple("Notifications", hasNotifPerm) {
            if (Build.VERSION.SDK_INT >= 33) {
                runtimePermLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
            }
        },
        Triple("Do Not Disturb policy", hasDnd) {
            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        },
        Triple("Modify system settings", hasWriteSettings) {
            context.startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${context.packageName}")))
        }
    )

    val tier2Items = listOf(
        Triple("Accessibility UI engine", hasAccessibility) {
            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        },
        Triple("Notification listener", hasNotifListener) {
            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        },
        Triple("Floating overlay scenes", hasOverlay) {
            context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
        }
    )

    val tier3Items = listOf(
        Triple("Shizuku privileged shell", hasShizuku) {
            ShizukuBackend.requestPermission()
        },
        Triple("Termux RUN_COMMAND", hasTermuxPerm) {
            runtimePermLauncher.launch(arrayOf(TermuxBridge.PERMISSION_RUN_COMMAND))
        }
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = bottomContentPadding),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Floating pill header
        item(key = "console_header") {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Console",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    SignalPillBadge(
                        text = ":8765 live",
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                        monospace = true
                    )
                }
            }
        }

        // Section A: 3-Tier Backend Capability Matrix
        item(key = "tier1_header") { SectionHeaderLabel("Tier 1 · Standard Android") }
        item(key = "tier1_group") {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                tier1Items.forEachIndexed { idx, (label, granted, action) ->
                    CapabilityRow(
                        label = label,
                        granted = granted,
                        position = segmentPosition(idx, tier1Items.size),
                        onGrant = action
                    )
                }
            }
        }

        item(key = "tier2_header") { SectionHeaderLabel("Tier 2 · Assisted UI") }
        item(key = "tier2_group") {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                tier2Items.forEachIndexed { idx, (label, granted, action) ->
                    CapabilityRow(
                        label = label,
                        granted = granted,
                        position = segmentPosition(idx, tier2Items.size),
                        onGrant = action
                    )
                }
            }
        }

        item(key = "tier3_header") { SectionHeaderLabel("Tier 3 · Privileged & bridges") }
        item(key = "tier3_group") {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                tier3Items.forEachIndexed { idx, (label, granted, action) ->
                    CapabilityRow(
                        label = label,
                        granted = granted,
                        position = segmentPosition(idx, tier3Items.size + 1),
                        onGrant = action
                    )
                }
                val webhookUrl = "http://$localIp:8765/run/<id>"
                RelaySegmentedRow(
                    title = "Local webhook & bridges",
                    subtitle = webhookUrl,
                    position = segmentPosition(tier3Items.size, tier3Items.size + 1),
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    supportingExtra = {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(top = 2.dp)
                        ) {
                            SignalPillBadge(
                                text = "Termux: ${if (hasTermuxApp) "Ready" else "Missing"}",
                                containerColor = if (hasTermuxApp) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                                contentColor = if (hasTermuxApp) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            SignalPillBadge(
                                text = "MacroDroid: ${if (hasMacroDroidApp) "Ready" else "Off"}",
                                containerColor = if (hasMacroDroidApp) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                                contentColor = if (hasMacroDroidApp) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (hasTaskerApp || plugins.isNotEmpty()) {
                                SignalPillBadge(
                                    text = "Plugins: ${plugins.size}",
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                    monospace = true
                                )
                            }
                        }
                    },
                    trailing = {
                        IconButton(onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("Relay Webhook URL", webhookUrl))
                            Toast.makeText(context, "Webhook URL copied", Toast.LENGTH_SHORT).show()
                        }) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy webhook URL")
                        }
                    }
                )
            }
        }

        // Section B: Quick Settings Tiles
        item(key = "qs_header") { SectionHeaderLabel("Quick Settings tiles") }
        item(key = "qs_group") {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                listOf(1, 2, 3).forEachIndexed { idx, slot ->
                    val bound = workflows.firstOrNull { wf ->
                        wf.triggers.any { it is TriggerSpec.QuickTile && it.tileSlot == slot }
                    }
                    RelaySegmentedRow(
                        title = "QS Tile #$slot",
                        subtitle = bound?.name ?: "Unbound",
                        position = segmentPosition(idx, 3),
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        trailing = {
                            FilledTonalButton(
                                onClick = { bindingTileSlot = slot },
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)
                            ) { Text(if (bound == null) "Bind" else "Change") }
                        },
                        onClick = { bindingTileSlot = slot }
                    )
                }
            }
        }

        // Section C: Global Variables
        item(key = "vars_header") { SectionHeaderLabel("Global variables (%var)", count = variables.size) }
        item(key = "vars_card") {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = newVarKey,
                            onValueChange = { newVarKey = it },
                            label = { Text("Key") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = newVarVal,
                            onValueChange = { newVarVal = it },
                            label = { Text("Value") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        FilledTonalButton(onClick = {
                            if (newVarKey.isNotBlank()) {
                                onSetVariable(newVarKey.trim(), newVarVal, false)
                                newVarKey = ""
                                newVarVal = ""
                            }
                        }) { Text("Set") }
                    }
                    variables.forEach { v ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "%${v.key} = ${if (v.isSecret) "••••" else v.value}",
                                style = RelayMonoStyle,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = { onDeleteVariable(v.key) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Delete variable", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }

        // Section D: Encrypted Cloud Sync & Backup
        item(key = "sync_header") {
            SectionHeaderLabel(
                title = "Encrypted sync & backup",
                trailing = {
                    TextButton(onClick = { showSyncForm = !showSyncForm }) {
                        Text(if (showSyncForm) "Hide config" else "Configure")
                    }
                }
            )
        }
        item(key = "sync_card") {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("AES-256-GCM cloud sync", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = if (syncCfg.target.isBlank()) "Not configured · Tap Configure"
                                else "${syncCfg.provider} · ${syncCfg.target}",
                                style = RelayMonoStyle,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Switch(
                            checked = syncCfg.autoSync,
                            onCheckedChange = {
                                syncCfg = syncCfg.copy(autoSync = it)
                                CloudSyncManager.saveConfig(context, syncCfg)
                            }
                        )
                    }

                    AnimatedVisibility(visible = showSyncForm) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("GITHUB", "WEBDAV").forEach { prov ->
                                    FilterChip(
                                        selected = syncCfg.provider == prov,
                                        onClick = { syncCfg = syncCfg.copy(provider = prov) },
                                        label = { Text(prov) }
                                    )
                                }
                            }
                            OutlinedTextField(
                                value = syncCfg.target,
                                onValueChange = { syncCfg = syncCfg.copy(target = it) },
                                label = { Text(if (syncCfg.provider == "GITHUB") "GitHub repo (owner/repo)" else "WebDAV file URL") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (syncCfg.provider == "GITHUB") {
                                OutlinedTextField(
                                    value = syncCfg.filePath,
                                    onValueChange = { syncCfg = syncCfg.copy(filePath = it) },
                                    label = { Text("Backup file path in repo") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            OutlinedTextField(
                                value = syncCfg.token,
                                onValueChange = { syncCfg = syncCfg.copy(token = it) },
                                label = { Text(if (syncCfg.provider == "GITHUB") "GitHub PAT" else "Auth header / token") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = syncCfg.passphrase,
                                onValueChange = { syncCfg = syncCfg.copy(passphrase = it) },
                                label = { Text("Encryption passphrase (min 4 chars)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }

                    TextButton(
                        onClick = { showSyncTools = !showSyncTools },
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
                    ) {
                        Text(if (showSyncTools) "Hide backup & export tools" else "Show backup & export tools")
                    }

                    AnimatedVisibility(visible = showSyncTools) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(
                            enabled = !syncBusy && syncCfg.target.isNotBlank(),
                            onClick = {
                                CloudSyncManager.saveConfig(context, syncCfg)
                                syncBusy = true
                                scope.launch {
                                    val res = CloudSyncManager.pushEncryptedBackup(context, onExportJson())
                                    syncBusy = false
                                    Toast.makeText(
                                        context,
                                        res.fold(onSuccess = { it }, onFailure = { "Sync failed: ${it.message}" }),
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text(if (syncBusy) "Syncing..." else "Push encrypted") }
                        OutlinedButton(
                            enabled = !syncBusy && syncCfg.target.isNotBlank(),
                            onClick = {
                                CloudSyncManager.saveConfig(context, syncCfg)
                                syncBusy = true
                                scope.launch {
                                    val res = CloudSyncManager.pullEncryptedBackup(context)
                                    syncBusy = false
                                    res.onSuccess { plain -> onImportJson(plain) }
                                        .onFailure { err ->
                                            Toast.makeText(context, "Pull failed: ${err.message}", Toast.LENGTH_LONG).show()
                                        }
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Pull & restore") }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                CloudSyncManager.saveConfig(context, syncCfg)
                                exportEncryptedLauncher.launch("relay-backup.relay.enc")
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Save .relay.enc") }
                        OutlinedButton(
                            onClick = {
                                CloudSyncManager.saveConfig(context, syncCfg)
                                importEncryptedLauncher.launch(arrayOf("*/*"))
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Load .relay.enc") }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { exportFileLauncher.launch("relay-backup.relay.json") },
                            modifier = Modifier.weight(1f)
                        ) { Text("Export JSON") }
                        OutlinedButton(
                            onClick = { importFileLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                            modifier = Modifier.weight(1f)
                        ) { Text("Import JSON") }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            onClick = {
                                val json = onExportJson()
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("Relay Backup JSON", json))
                                Toast.makeText(context, "Backup JSON copied", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Copy JSON") }
                        TextButton(
                            onClick = { showImportDialog = true },
                            modifier = Modifier.weight(1f)
                        ) { Text("Paste JSON") }
                    }
                        }
                    }
                }
            }
        }

        // Section E: Execution Trace Timeline (Mini Signal Spine)
        item(key = "logs_header") {
            SectionHeaderLabel(
                title = "Execution trace timeline",
                count = logs.size,
                trailing = if (logs.isNotEmpty()) {
                    { TextButton(onClick = onClearLogs) { Text("Clear") } }
                } else null
            )
        }

        if (logs.isEmpty()) {
            item(key = "logs_empty") {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "No runs recorded yet. Tap play on any relay to inspect its live signal trace here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            val recentLogs = logs.take(25)
            itemsIndexed(recentLogs, key = { _, log -> log.id }) { idx, log ->
                val timeStr = remember(log.timestampMs) {
                    SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(log.timestampMs))
                }
                val totalMs = remember(log.traces) { log.traces.sumOf { it.durationMs } }
                val expanded = log.id in expandedLogIds
                Surface(
                    shape = segmentPosition(idx, recentLogs.size).toShape(),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(segmentPosition(idx, recentLogs.size).toShape())
                        .clickable {
                            expandedLogIds = if (expanded) expandedLogIds - log.id else expandedLogIds + log.id
                        }
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (log.success) MaterialTheme.colorScheme.tertiary
                                            else MaterialTheme.colorScheme.error
                                        )
                                )
                                Text(
                                    text = log.workflowName,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (totalMs > 0) {
                                    SignalPillBadge(
                                        text = "${totalMs}ms",
                                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        contentColor = MaterialTheme.colorScheme.onSurface,
                                        monospace = true
                                    )
                                }
                                Text(
                                    text = timeStr,
                                    style = RelayMonoStyle,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        Text(
                            text = "${log.triggerSource} · ${log.summary}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        AnimatedVisibility(visible = expanded && log.traces.isNotEmpty()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                log.traces.forEachIndexed { tIdx, tr ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.Top
                                    ) {
                                        // Mini Signal Spine rail
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            modifier = Modifier.width(20.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .padding(top = 4.dp)
                                                    .size(8.dp)
                                                    .clip(CircleShape)
                                                    .background(
                                                        if (tr.success) MaterialTheme.colorScheme.primary
                                                        else MaterialTheme.colorScheme.error
                                                    )
                                            )
                                            if (tIdx < log.traces.lastIndex) {
                                                Box(
                                                    modifier = Modifier
                                                        .width(2.dp)
                                                        .height(22.dp)
                                                        .background(MaterialTheme.colorScheme.outlineVariant)
                                                )
                                            }
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text(
                                                    text = tr.blockLabel,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.Medium,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                Text(
                                                    text = "${tr.durationMs}ms",
                                                    style = RelayMonoStyle,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            if (tr.outputPreview.isNotBlank()) {
                                                Text(
                                                    text = tr.outputPreview,
                                                    style = RelayMonoStyle,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            if (!tr.error.isNullOrBlank()) {
                                                Text(
                                                    text = tr.error,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.error
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showImportDialog) {
        AlertDialog(
            onDismissRequest = { showImportDialog = false },
            title = { Text("Import Relay backup JSON") },
            text = {
                OutlinedTextField(
                    value = importText,
                    onValueChange = { importText = it },
                    minLines = 5,
                    maxLines = 10,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    onImportJson(importText)
                    importText = ""
                    showImportDialog = false
                }) { Text("Import") }
            },
            dismissButton = { TextButton(onClick = { showImportDialog = false }) { Text("Cancel") } }
        )
    }

    bindingTileSlot?.let { slot ->
        AlertDialog(
            onDismissRequest = { bindingTileSlot = null },
            title = { Text("Bind Quick Settings Tile #$slot") },
            text = {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(workflows, key = { it.id }) { wf ->
                        FilledTonalButton(
                            onClick = {
                                onBindQuickTile(slot, wf.id)
                                bindingTileSlot = null
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(wf.name) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { bindingTileSlot = null }) { Text("Close") } }
        )
    }
}

@Composable
private fun CapabilityRow(
    label: String,
    granted: Boolean,
    position: com.relay.automation.ui.components.SegmentPosition,
    onGrant: () -> Unit
) {
    RelaySegmentedRow(
        title = label,
        position = position,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        indicatorColor = if (granted) MaterialTheme.colorScheme.tertiary else null,
        trailing = {
            if (granted) {
                SignalPillBadge(
                    text = "Active",
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                )
            } else {
                FilledTonalButton(
                    onClick = onGrant,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)
                ) { Text("Enable") }
            }
        },
        onClick = { if (!granted) onGrant() }
    )
}

private fun missingPermissionLabel(context: Context, wf: Workflow): String? {
    val allActions = wf.actions + wf.exitActions
    if (allActions.any { it is ActionBlock.TermuxCommand }) {
        val granted = ContextCompat.checkSelfPermission(context, TermuxBridge.PERMISSION_RUN_COMMAND) == PackageManager.PERMISSION_GRANTED
        if (!granted) return "Termux perm"
    }
    if (allActions.any { it is ActionBlock.ShizukuShell || it is ActionBlock.ShizukuToggleRadio }) {
        if (!ShizukuBackend.hasPermission()) return "Shizuku"
    }
    if (allActions.any { it is ActionBlock.UiTap || it is ActionBlock.UiSwipe || it is ActionBlock.UiReadText || it is ActionBlock.UiGlobalAction }) {
        if (RelayAccessibilityService.instance == null) return "Accessibility"
    }
    if (allActions.any { it is ActionBlock.CalendarAction }) {
        val ok = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
        if (!ok) return "Calendar"
    }
    if (allActions.any { it is ActionBlock.ContactsAction }) {
        val ok = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        if (!ok) return "Contacts"
    }
    if (allActions.any { it is ActionBlock.GetLocation }) {
        val ok = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!ok) return "Location"
    }
    return null
}

private fun buildGalleryCatalog(): List<GalleryItem> {
    val starter = StarterGallery.templates().map { wf ->
        val (cat, badge) = when {
            wf.actions.any { it is ActionBlock.TermuxCommand } -> GalleryCategory.BRIDGES to "Termux"
            else -> GalleryCategory.SHORTCUTS to "Standard"
        }
        val pipeline = wf.actions.joinToString(" -> ") { shortBlockName(it) }
        GalleryItem(wf, cat, badge, pipeline)
    }

    val extra = listOf(
        GalleryItem(
            workflow = Workflow(
                id = "tpl_night_quiet",
                name = "Night quiet hours",
                description = "Silences ringer and enables Do Not Disturb at 22:30, then restores normal ringer on exit.",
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
            backendBadge = "Standard",
            pipelineSummary = "22:30 -> DND On -> Silent"
        ),
        GalleryItem(
            workflow = Workflow(
                id = "tpl_low_battery_guard",
                name = "Low battery dim & notify",
                description = "When battery drops below 20% while unplugged, dims screen brightness to 25% and alerts you.",
                kind = WorkflowKind.RULE,
                enabled = true,
                triggers = listOf(TriggerSpec.BatteryLevel(thresholdPercent = 20, below = true)),
                constraints = listOf(ConstraintSpec.ChargingRequired(mustBeCharging = false)),
                actions = listOf(
                    ActionBlock.SetBrightness(percent = 25),
                    ActionBlock.ShowNotification(titleExpr = "Battery saver", bodyExpr = "Battery below 20% — dimmed brightness.")
                )
            ),
            category = GalleryCategory.POWER,
            backendBadge = "Standard",
            pipelineSummary = "Battery <= 20% -> Brightness 25% -> Notify"
        ),
        GalleryItem(
            workflow = Workflow(
                id = "tpl_wifi_home_mode",
                name = "Home Wi-Fi comfort",
                description = "Sets ringer to normal and announces connection when joining your Wi-Fi network.",
                kind = WorkflowKind.RULE,
                enabled = true,
                triggers = listOf(TriggerSpec.WifiState(onConnect = true)),
                actions = listOf(
                    ActionBlock.SetRingerMode(mode = "NORMAL"),
                    ActionBlock.ShowToast(messageExpr = "Connected to Wi-Fi · Normal mode")
                )
            ),
            category = GalleryCategory.CONNECTIVITY,
            backendBadge = "Standard",
            pipelineSummary = "Wi-Fi Connected -> Ringer Normal -> Toast"
        ),
        GalleryItem(
            workflow = Workflow(
                id = "tpl_webhook_bridge",
                name = "LAN webhook clipboard drop",
                description = "Receives text over HTTP :8765/run/clip from your PC and copies it straight to Android clipboard.",
                kind = WorkflowKind.RULE,
                enabled = true,
                triggers = listOf(TriggerSpec.Webhook(slug = "clip")),
                actions = listOf(
                    ActionBlock.ClipboardAction(write = true, textExpr = "@prev"),
                    ActionBlock.ShowToast(messageExpr = "Copied from LAN webhook")
                )
            ),
            category = GalleryCategory.BRIDGES,
            backendBadge = "Standard",
            pipelineSummary = "HTTP :8765/run/clip -> Copy @prev -> Toast"
        )
    )
    return starter + extra
}

private fun pinWorkflowShortcut(context: Context, wf: Workflow) {
    if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) {
        Toast.makeText(context, "Launcher does not support pinned shortcuts", Toast.LENGTH_SHORT).show()
        return
    }
    val launchIntent = Intent(context, MainActivity::class.java).apply {
        action = Intent.ACTION_VIEW
        data = Uri.parse("relay://run?id=${wf.id}")
    }
    val shortcut = ShortcutInfoCompat.Builder(context, "relay_wf_${wf.id}")
        .setShortLabel(wf.name.take(24).ifBlank { "Relay" })
        .setLongLabel(wf.name.ifBlank { "Relay Shortcut" })
        .setIcon(IconCompat.createWithResource(context, android.R.drawable.ic_media_play))
        .setIntent(launchIntent)
        .build()
    ShortcutManagerCompat.requestPinShortcut(context, shortcut, null)
}

private fun shortBlockName(block: ActionBlock): String = when (block) {
    is ActionBlock.HttpRequest -> "HTTP ${block.method}"
    is ActionBlock.JsonExtract -> "JSON Get"
    is ActionBlock.ClipboardAction -> if (block.write) "Copy" else "Read Clipboard"
    is ActionBlock.ShowNotification -> "Notify"
    is ActionBlock.ShowToast -> "Toast"
    is ActionBlock.OcrExtractText -> "ML Kit OCR"
    is ActionBlock.QuickLook -> "Quick Look"
    is ActionBlock.MakePdf -> "Make PDF"
    is ActionBlock.AskInput -> "Ask Input"
    is ActionBlock.ChooseMenu -> "Choose Menu"
    is ActionBlock.DateMath -> "Date"
    is ActionBlock.DeviceDetails -> "Device Info"
    is ActionBlock.SetVariable -> "Set %var"
    is ActionBlock.GetLocation -> "Location"
    is ActionBlock.CalendarAction -> "Calendar"
    is ActionBlock.ContactsAction -> "Contacts"
    is ActionBlock.TermuxCommand -> "Termux"
    is ActionBlock.RunTaskerTask -> "Tasker"
    is ActionBlock.MacroDroidTrigger -> "MacroDroid"
    is ActionBlock.SetDnd -> "DND"
    is ActionBlock.SetRingerMode -> "Ringer"
    is ActionBlock.SetBrightness -> "Brightness"
    is ActionBlock.SetVolume -> "Volume"
    is ActionBlock.RunJavaScript -> "JavaScript"
    is ActionBlock.TextTransform -> "Transform"
    is ActionBlock.RegexMatch -> "Regex"
    is ActionBlock.IfBranch -> "If / Else"
    is ActionBlock.RepeatCount -> "Repeat"
    is ActionBlock.RepeatEach -> "For Each"
    is ActionBlock.RunWorkflow -> "Sub-relay"
    is ActionBlock.ShareContent -> "Share"
    else -> block.javaClass.simpleName.replace(Regex("([a-z])([A-Z])"), "$1 $2")
}
