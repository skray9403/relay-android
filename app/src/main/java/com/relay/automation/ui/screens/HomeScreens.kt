package com.relay.automation.ui.screens

import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.relay.automation.backend.*
import com.relay.automation.model.ExecutionLog
import com.relay.automation.model.VariableEntry
import com.relay.automation.model.Workflow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun RulesScreen(
    workflows: List<Workflow>,
    onToggle: (String, Boolean) -> Unit,
    onEdit: (Workflow) -> Unit,
    onRun: (Workflow) -> Unit
) {
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("Pixel Rules & Profiles", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
            Text(
                "Context-driven rules with Enter/Exit tasks and MacroDroid constraints.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        items(workflows, key = { it.id }) { wf ->
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth().clickable { onEdit(wf) }
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(wf.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            wf.triggers.joinToString(" • ") { it.summary },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        if (wf.constraints.isNotEmpty()) {
                            Text(
                                "Guards: " + wf.constraints.joinToString(", ") { it.summary },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    IconButton(onClick = { onRun(wf) }) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = "Run rule")
                    }
                    Switch(checked = wf.enabled, onCheckedChange = { onToggle(wf.id, it) })
                }
            }
        }
    }
}

@Composable
fun ShortcutsScreen(
    workflows: List<Workflow>,
    onRun: (Workflow) -> Unit,
    onEdit: (Workflow) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(16.dp))
        Text("Shortcuts", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
        Text(
            "Tap a tile to run with Magic Variables, or tap edit to build action stacks.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(12.dp))
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 156.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(bottom = 88.dp)
        ) {
            items(workflows, key = { it.id }) { wf ->
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = Color(wf.accentHex).copy(alpha = 0.16f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(132.dp)
                        .clickable { onRun(wf) }
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AssistChip(
                                onClick = { onRun(wf) },
                                label = { Text("${wf.actions.size} actions", style = MaterialTheme.typography.labelSmall) }
                            )
                            IconButton(onClick = { onEdit(wf) }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Rounded.Edit, contentDescription = "Edit shortcut", modifier = Modifier.size(18.dp))
                            }
                        }
                        Column {
                            Text(
                                wf.name,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                wf.kind.name,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PowerScreen(
    variables: List<VariableEntry>,
    logs: List<ExecutionLog>,
    onSetVariable: (String, String, Boolean) -> Unit,
    onDeleteVariable: (String) -> Unit,
    onClearLogs: () -> Unit,
    onExportJson: () -> String,
    onImportJson: (String) -> Unit
) {
    val context = LocalContext.current
    var newVarKey by remember { mutableStateOf("") }
    var newVarVal by remember { mutableStateOf("") }
    var showImportDialog by remember { mutableStateOf(false) }
    var importText by remember { mutableStateOf("") }

    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    val hasDnd = nm.isNotificationPolicyAccessGranted
    val hasWriteSettings = Settings.System.canWrite(context)
    val hasOverlay = Settings.canDrawOverlays(context)
    val hasAccessibility = RelayAccessibilityService.instance != null
    val hasNotifListener = RelayNotificationListener.instance != null
    val hasShizuku = ShizukuBackend.hasPermission()
    val plugins = remember { TaskerPluginHost.discoverPlugins(context) }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text("Power Console", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
            Text("Phase 1–3 Privilege Tiers, Variables, Tasker Plugins & Execution Logs", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        item {
            Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Privilege Tiers", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    PermissionRow("DND Policy (Phase 1)", hasDnd) {
                        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
                    }
                    PermissionRow("Modify System Settings (Phase 1)", hasWriteSettings) {
                        context.startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${context.packageName}")))
                    }
                    PermissionRow("Accessibility UI Engine (Phase 2)", hasAccessibility) {
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    }
                    PermissionRow("Notification Listener (Phase 2)", hasNotifListener) {
                        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    }
                    PermissionRow("Shizuku Privileged Shell (Phase 2)", hasShizuku) {
                        ShizukuBackend.requestPermission()
                    }
                    PermissionRow("Floating Overlay Scenes (Phase 3)", hasOverlay) {
                        context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
                    }
                    Text(
                        "Discovered Tasker/Locale Plugins on device: ${plugins.size}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        item {
            Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Global Variables (%var)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(value = newVarKey, onValueChange = { newVarKey = it }, label = { Text("Key") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = newVarVal, onValueChange = { newVarVal = it }, label = { Text("Value") }, singleLine = true, modifier = Modifier.weight(1f))
                        FilledTonalButton(onClick = {
                            if (newVarKey.isNotBlank()) {
                                onSetVariable(newVarKey, newVarVal, false)
                                newVarKey = ""; newVarVal = ""
                            }
                        }) { Text("Set") }
                    }
                    variables.forEach { v ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text("%${v.key} = ${if (v.isSecret) "••••" else v.value}", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            IconButton(onClick = { onDeleteVariable(v.key) }) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Delete variable")
                            }
                        }
                    }
                }
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = {
                    val json = onExportJson()
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("Relay Backup JSON", json))
                }, modifier = Modifier.weight(1f)) { Text("Copy Backup JSON") }
                OutlinedButton(onClick = { showImportDialog = true }, modifier = Modifier.weight(1f)) { Text("Import JSON") }
            }
        }

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Execution Logs (${logs.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (logs.isNotEmpty()) {
                    TextButton(onClick = onClearLogs) { Text("Clear") }
                }
            }
        }

        items(logs.take(25), key = { it.id }) { log ->
            val timeStr = remember(log.timestampMs) {
                SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(log.timestampMs))
            }
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                    Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text("${if (log.success) "✓" else "✕"} ${log.workflowName}", fontWeight = FontWeight.SemiBold)
                        Text(timeStr, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text("${log.triggerSource} • ${log.summary}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }

    if (showImportDialog) {
        AlertDialog(
            onDismissRequest = { showImportDialog = false },
            title = { Text("Import Relay Backup JSON") },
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
}

@Composable
private fun PermissionRow(label: String, granted: Boolean, onGrant: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        if (granted) {
            AssistChip(onClick = {}, label = { Text("Active") })
        } else {
            FilledTonalButton(onClick = onGrant, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                Text("Enable")
            }
        }
    }
}
