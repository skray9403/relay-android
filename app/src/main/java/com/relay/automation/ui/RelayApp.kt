package com.relay.automation.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.ReportDrawnAfter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.relay.automation.RelayApplication
import com.relay.automation.engine.PromptRequest
import com.relay.automation.model.ExecutionLog
import com.relay.automation.model.Workflow
import com.relay.automation.model.WorkflowKind
import com.relay.automation.ui.components.RelayFloatingBottomBar
import com.relay.automation.ui.components.RelayFloatingNavItem
import com.relay.automation.ui.components.RelaySegmentedRow
import com.relay.automation.ui.components.SegmentPosition
import com.relay.automation.ui.screens.ConsoleScreen
import com.relay.automation.ui.screens.GalleryScreen
import com.relay.automation.ui.screens.RelaysScreen
import com.relay.automation.ui.screens.WorkflowEditorScreen
import kotlinx.coroutines.launch

enum class RelayTab(val label: String) {
    RELAYS("Rules"),
    GALLERY("Gallery"),
    CONSOLE("Settings")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RelayApp() {
    val app = remember { RelayApplication.instance }
    ReportDrawnAfter { app.initialLoadJob.join() }
    val context = LocalContext.current
    val workflows by app.repository.workflows.collectAsStateWithLifecycle()
    val variables by app.repository.variables.collectAsStateWithLifecycle()
    val logs by app.repository.logs.collectAsStateWithLifecycle()
    val activePrompt by app.promptBus.activePrompt.collectAsStateWithLifecycle()

    var currentTab by rememberSaveable { mutableStateOf(RelayTab.RELAYS) }
    var editingWorkflowId by rememberSaveable { mutableStateOf<String?>(null) }
    var draftNewWorkflow by remember { mutableStateOf<Workflow?>(null) }
    var showCreateSheet by remember { mutableStateOf(false) }

    val snackbarHost = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val editingWorkflow: Workflow? = remember(editingWorkflowId, draftNewWorkflow, workflows) {
        draftNewWorkflow ?: editingWorkflowId?.let { id -> workflows.firstOrNull { it.id == id } }
    }

    val runWorkflowSuspend: suspend (Workflow) -> ExecutionLog = { wf ->
        val log = app.runner.run(wf, "Manual")
        scope.launch { snackbarHost.showSnackbar(log.summary) }
        log
    }

    val shareWorkflow: (Workflow) -> Unit = { wf ->
        val payload = app.repository.exportSingleWorkflowJson(wf)
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "${wf.name}.relay.json")
            putExtra(Intent.EXTRA_TEXT, payload)
        }
        context.startActivity(Intent.createChooser(sendIntent, "Share ${wf.name}"))
    }

    val navItems = remember {
        listOf(
            RelayFloatingNavItem(
                id = RelayTab.RELAYS,
                label = RelayTab.RELAYS.label,
                selectedIcon = Icons.Filled.Bolt,
                unselectedIcon = Icons.Outlined.Bolt
            ),
            RelayFloatingNavItem(
                id = RelayTab.GALLERY,
                label = RelayTab.GALLERY.label,
                selectedIcon = Icons.Filled.AutoAwesome,
                unselectedIcon = Icons.Outlined.AutoAwesome
            ),
            RelayFloatingNavItem(
                id = RelayTab.CONSOLE,
                label = RelayTab.CONSOLE.label,
                selectedIcon = Icons.Filled.Tune,
                unselectedIcon = Icons.Outlined.Tune
            )
        )
    }

    val isExpanded = LocalConfiguration.current.screenWidthDp >= 840
    Box(modifier = Modifier.fillMaxSize()) {

        if (!isExpanded && editingWorkflow != null) {
            BackHandler {
                editingWorkflowId = null
                draftNewWorkflow = null
            }
            WorkflowEditorScreen(
                initial = editingWorkflow,
                onSave = { updated ->
                    app.repository.upsertWorkflow(updated)
                    editingWorkflowId = null
                    draftNewWorkflow = null
                    scope.launch { snackbarHost.showSnackbar("Saved ${updated.name}") }
                },
                onDelete = { id ->
                    app.repository.deleteWorkflow(id)
                    editingWorkflowId = null
                    draftNewWorkflow = null
                    scope.launch { snackbarHost.showSnackbar("Deleted rule") }
                },
                onTestRun = runWorkflowSuspend,
                onShare = shareWorkflow,
                onBack = {
                    editingWorkflowId = null
                    draftNewWorkflow = null
                }
            )
        } else if (isExpanded) {
            // Adaptive Expanded Layout (>= 840dp): NavigationRail + Two-Pane List-Detail
            Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxSize()) {
                Row(modifier = Modifier.fillMaxSize()) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        header = {
                            FloatingActionButton(
                                onClick = { showCreateSheet = true },
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(top = 12.dp)
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = "New rule")
                            }
                        }
                    ) {
                        Spacer(Modifier.height(16.dp))
                        navItems.forEach { item ->
                            val selected = currentTab == item.id
                            NavigationRailItem(
                                selected = selected,
                                onClick = { currentTab = item.id },
                                icon = {
                                    Icon(
                                        if (selected) item.selectedIcon else item.unselectedIcon,
                                        contentDescription = item.label
                                    )
                                },
                                label = { Text(item.label) }
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .width(if (currentTab == RelayTab.RELAYS) 380.dp else 440.dp)
                            .fillMaxHeight()
                    ) {
                        when (currentTab) {
                            RelayTab.RELAYS -> RelaysScreen(
                                workflows = workflows,
                                selectedWorkflowId = editingWorkflow?.id,
                                onToggle = { id, en -> app.repository.toggleWorkflow(id, en) },
                                onEdit = { wf ->
                                    draftNewWorkflow = null
                                    editingWorkflowId = wf.id
                                },
                                onRun = runWorkflowSuspend,
                                onOpenGallery = { currentTab = RelayTab.GALLERY },
                                onOpenConsole = { currentTab = RelayTab.CONSOLE },
                                bottomContentPadding = 24.dp
                            )
                            RelayTab.GALLERY -> GalleryScreen(
                                installedWorkflows = workflows,
                                onInstallTemplate = { tpl ->
                                    app.repository.upsertWorkflow(tpl)
                                    scope.launch { snackbarHost.showSnackbar("Added ${tpl.name}") }
                                },
                                bottomContentPadding = 24.dp
                            )
                            RelayTab.CONSOLE -> ConsoleScreen(
                                workflows = workflows,
                                variables = variables,
                                logs = logs,
                                onBindQuickTile = { slot, wfId ->
                                    app.repository.bindQuickTile(slot, wfId)
                                    scope.launch { snackbarHost.showSnackbar("Bound Quick Settings Tile #$slot") }
                                },
                                onSetVariable = { k, v, sec -> app.repository.setVariable(k, v, sec) },
                                onDeleteVariable = { app.repository.deleteVariable(it) },
                                onClearLogs = { app.repository.clearLogs() },
                                onExportJson = { app.repository.exportBackupJson(false) },
                                onImportJson = { raw ->
                                    val res = app.repository.importBackupJson(raw)
                                    scope.launch {
                                        snackbarHost.showSnackbar(
                                            res.fold(
                                                onSuccess = { "Imported $it rule(s)" },
                                                onFailure = { "Import failed: ${it.message}" }
                                            )
                                        )
                                    }
                                },
                                bottomContentPadding = 24.dp
                            )
                        }
                    }

                    VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                    Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        val activeEditorWf = editingWorkflow ?: workflows.firstOrNull()
                        if (activeEditorWf != null) {
                            WorkflowEditorScreen(
                                initial = activeEditorWf,
                                onSave = { updated ->
                                    app.repository.upsertWorkflow(updated)
                                    draftNewWorkflow = null
                                    editingWorkflowId = updated.id
                                    scope.launch { snackbarHost.showSnackbar("Saved ${updated.name}") }
                                },
                                onDelete = { id ->
                                    app.repository.deleteWorkflow(id)
                                    draftNewWorkflow = null
                                    editingWorkflowId = null
                                    scope.launch { snackbarHost.showSnackbar("Deleted rule") }
                                },
                                onTestRun = runWorkflowSuspend,
                                onShare = shareWorkflow,
                                onBack = {
                                    draftNewWorkflow = null
                                    editingWorkflowId = null
                                },
                                showBackButton = false
                            )
                        } else {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "Select a rule or create a new one",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        } else {
            // Compact Layout (< 840dp): Floating ADNS Bottom Bar + Single FAB on Relays
            Scaffold(
                containerColor = MaterialTheme.colorScheme.surface,
                snackbarHost = {
                    SnackbarHost(
                        hostState = snackbarHost,
                        modifier = Modifier.padding(bottom = 104.dp)
                    )
                },
                floatingActionButton = {
                    if (currentTab == RelayTab.RELAYS) {
                        ExtendedFloatingActionButton(
                            onClick = { showCreateSheet = true },
                            icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                            text = { Text("New rule") },
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            shape = RoundedCornerShape(20.dp)
                        )
                    }
                },
                bottomBar = {
                    RelayFloatingBottomBar(
                        items = navItems,
                        selectedItem = currentTab,
                        onItemSelected = { currentTab = it }
                    )
                }
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = innerPadding.calculateTopPadding()),
                    contentAlignment = Alignment.TopCenter
                ) {
                Box(
                    modifier = Modifier
                        .widthIn(max = 600.dp)
                        .fillMaxSize()
                ) {
                    val bottomPad = innerPadding.calculateBottomPadding() + 88.dp
                    when (currentTab) {
                        RelayTab.RELAYS -> RelaysScreen(
                            workflows = workflows,
                            selectedWorkflowId = null,
                            onToggle = { id, en -> app.repository.toggleWorkflow(id, en) },
                            onEdit = { wf ->
                                draftNewWorkflow = null
                                editingWorkflowId = wf.id
                            },
                            onRun = runWorkflowSuspend,
                            onOpenGallery = { currentTab = RelayTab.GALLERY },
                            onOpenConsole = { currentTab = RelayTab.CONSOLE },
                            bottomContentPadding = bottomPad
                        )
                        RelayTab.GALLERY -> GalleryScreen(
                            installedWorkflows = workflows,
                            onInstallTemplate = { tpl ->
                                app.repository.upsertWorkflow(tpl)
                                scope.launch { snackbarHost.showSnackbar("Added ${tpl.name}") }
                            },
                            bottomContentPadding = bottomPad
                        )
                        RelayTab.CONSOLE -> ConsoleScreen(
                            workflows = workflows,
                            variables = variables,
                            logs = logs,
                            onBindQuickTile = { slot, wfId ->
                                app.repository.bindQuickTile(slot, wfId)
                                scope.launch { snackbarHost.showSnackbar("Bound Quick Settings Tile #$slot") }
                            },
                            onSetVariable = { k, v, sec -> app.repository.setVariable(k, v, sec) },
                            onDeleteVariable = { app.repository.deleteVariable(it) },
                            onClearLogs = { app.repository.clearLogs() },
                            onExportJson = { app.repository.exportBackupJson(false) },
                            onImportJson = { raw ->
                                val res = app.repository.importBackupJson(raw)
                                scope.launch {
                                    snackbarHost.showSnackbar(
                                        res.fold(
                                            onSuccess = { "Imported $it rule(s)" },
                                            onFailure = { "Import failed: ${it.message}" }
                                        )
                                    )
                                }
                            },
                            bottomContentPadding = bottomPad
                        )
                    }
                }
                }
            }
        }
    }

    // Origin-aware "New relay" sheet
    if (showCreateSheet) {
        ModalBottomSheet(
            onDismissRequest = { showCreateSheet = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    "Create a rule",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                RelaySegmentedRow(
                    title = "Automated rule",
                    subtitle = "Runs on Wi-Fi, battery, time, geofence, or notifications",
                    position = SegmentPosition.First,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    leading = {
                        Icon(
                            Icons.Rounded.Bolt,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                    },
                    onClick = {
                        showCreateSheet = false
                        draftNewWorkflow = Workflow(name = "New rule", kind = WorkflowKind.RULE)
                    }
                )
                RelaySegmentedRow(
                    title = "Manual shortcut",
                    subtitle = "Run from a tap, Share sheet, or Quick Settings tile",
                    position = SegmentPosition.Last,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    leading = {
                        Icon(
                            Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary
                        )
                    },
                    onClick = {
                        showCreateSheet = false
                        draftNewWorkflow = Workflow(name = "New shortcut", kind = WorkflowKind.SHORTCUT)
                    }
                )
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    // Modal Host for Apple Shortcuts ChooseMenu, AskInput & QuickLook blocks
    when (val req = activePrompt) {
        is PromptRequest.Menu -> {
            AlertDialog(
                onDismissRequest = { app.promptBus.submit(null) },
                title = { Text(req.title) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        req.options.forEach { opt ->
                            FilledTonalButton(
                                onClick = { app.promptBus.submit(opt) },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(opt) }
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = { app.promptBus.submit(null) }) { Text("Cancel") }
                }
            )
        }
        is PromptRequest.TextInput -> {
            var draft by remember(req) { mutableStateOf(req.defaultValue) }
            AlertDialog(
                onDismissRequest = { app.promptBus.submit(null) },
                title = { Text(req.title) },
                text = {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                },
                confirmButton = {
                    Button(onClick = { app.promptBus.submit(draft) }) { Text("Continue") }
                },
                dismissButton = {
                    TextButton(onClick = { app.promptBus.submit(null) }) { Text("Cancel") }
                }
            )
        }
        is PromptRequest.QuickLook -> {
            AlertDialog(
                onDismissRequest = { app.promptBus.submit(null) },
                title = { Text(req.title) },
                text = {
                    Box(
                        modifier = Modifier
                            .heightIn(max = 380.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        Text(
                            req.content.ifBlank { "(empty)" },
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = if (req.content.trimStart().startsWith("{") || req.content.trimStart().startsWith("[")) {
                                FontFamily.Monospace
                            } else {
                                FontFamily.Default
                            }
                        )
                    }
                },
                confirmButton = {
                    Button(onClick = { app.promptBus.submit("ok") }) { Text("Done") }
                },
                dismissButton = {
                    TextButton(onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText(req.title, req.content))
                    }) { Text("Copy") }
                }
            )
        }
        null -> Unit
    }
}
