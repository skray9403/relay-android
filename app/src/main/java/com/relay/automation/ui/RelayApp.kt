package com.relay.automation.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.relay.automation.RelayApplication
import com.relay.automation.engine.PromptRequest
import com.relay.automation.model.Workflow
import com.relay.automation.model.WorkflowKind
import com.relay.automation.ui.screens.PowerScreen
import com.relay.automation.ui.screens.RulesScreen
import com.relay.automation.ui.screens.ShortcutsScreen
import com.relay.automation.ui.screens.WorkflowEditorScreen
import kotlinx.coroutines.launch

enum class RelayTab(val label: String) { RULES("Rules"), SHORTCUTS("Shortcuts"), POWER("Power") }

@Composable
fun RelayApp() {
    val app = remember { RelayApplication.instance }
    val context = LocalContext.current
    val workflows by app.repository.workflows.collectAsStateWithLifecycle()
    val variables by app.repository.variables.collectAsStateWithLifecycle()
    val logs by app.repository.logs.collectAsStateWithLifecycle()
    val activePrompt by app.promptBus.activePrompt.collectAsStateWithLifecycle()

    var currentTab by remember { mutableStateOf(RelayTab.SHORTCUTS) }
    var editingWorkflow by remember { mutableStateOf<Workflow?>(null) }
    val snackbarHost = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val runWorkflow: (Workflow) -> Unit = { wf ->
        scope.launch {
            val log = app.runner.run(wf, "Manual")
            snackbarHost.showSnackbar(log.summary)
        }
    }

    if (editingWorkflow != null) {
        WorkflowEditorScreen(
            initial = editingWorkflow!!,
            onSave = { updated ->
                app.repository.upsertWorkflow(updated)
                editingWorkflow = null
            },
            onDelete = { id ->
                app.repository.deleteWorkflow(id)
                editingWorkflow = null
            },
            onTestRun = { wf -> runWorkflow(wf) },
            onShare = { wf ->
                val payload = app.repository.exportSingleWorkflowJson(wf)
                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "${wf.name}.relay.json")
                    putExtra(Intent.EXTRA_TEXT, payload)
                }
                context.startActivity(Intent.createChooser(sendIntent, "Share ${wf.name}"))
            },
            onBack = { editingWorkflow = null }
        )
    } else {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHost) },
            floatingActionButton = {
                if (currentTab != RelayTab.POWER) {
                    FloatingActionButton(
                        onClick = {
                            editingWorkflow = Workflow(
                                name = if (currentTab == RelayTab.RULES) "New Rule" else "New Shortcut",
                                kind = if (currentTab == RelayTab.RULES) WorkflowKind.RULE else WorkflowKind.SHORTCUT
                            )
                        }
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = "Create automation")
                    }
                }
            },
            bottomBar = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        shape = RoundedCornerShape(32.dp),
                        tonalElevation = 6.dp,
                        shadowElevation = 4.dp
                    ) {
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            tonalElevation = 0.dp,
                            modifier = Modifier.height(68.dp)
                        ) {
                            NavigationBarItem(
                                selected = currentTab == RelayTab.RULES,
                                onClick = { currentTab = RelayTab.RULES },
                                icon = { Icon(Icons.Rounded.Tune, contentDescription = null) },
                                label = { Text(RelayTab.RULES.label) }
                            )
                            NavigationBarItem(
                                selected = currentTab == RelayTab.SHORTCUTS,
                                onClick = { currentTab = RelayTab.SHORTCUTS },
                                icon = { Icon(Icons.Rounded.AutoAwesome, contentDescription = null) },
                                label = { Text(RelayTab.SHORTCUTS.label) }
                            )
                            NavigationBarItem(
                                selected = currentTab == RelayTab.POWER,
                                onClick = { currentTab = RelayTab.POWER },
                                icon = { Icon(Icons.Rounded.Bolt, contentDescription = null) },
                                label = { Text(RelayTab.POWER.label) }
                            )
                        }
                    }
                }
            }
        ) { padding ->
            Box(modifier = Modifier.fillMaxSize().padding(padding)) {
                when (currentTab) {
                    RelayTab.RULES -> RulesScreen(
                        workflows = workflows.filter { it.kind == WorkflowKind.RULE || it.kind == WorkflowKind.MACRO },
                        onToggle = { id, en -> app.repository.toggleWorkflow(id, en) },
                        onEdit = { editingWorkflow = it },
                        onRun = runWorkflow
                    )
                    RelayTab.SHORTCUTS -> ShortcutsScreen(
                        workflows = workflows,
                        onRun = runWorkflow,
                        onEdit = { editingWorkflow = it },
                        onInstallTemplate = { tpl ->
                            app.repository.upsertWorkflow(tpl)
                            scope.launch { snackbarHost.showSnackbar("Installed template: ${tpl.name}") }
                        }
                    )
                    RelayTab.POWER -> PowerScreen(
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
                                        onSuccess = { "Imported $it workflow(s)" },
                                        onFailure = { "Import failed: ${it.message}" }
                                    )
                                )
                            }
                        }
                    )
                }
            }
        }
    }

    // Modal Host for Apple Shortcuts ChooseMenu & AskInput blocks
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
