package com.relay.automation.ui.screens

import android.Manifest
import android.app.NotificationManager
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.relay.automation.data.CloudSyncConfig
import com.relay.automation.data.CloudSyncManager
import com.relay.automation.data.StarterGallery
import com.relay.automation.model.TriggerSpec
import kotlinx.coroutines.launch
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.rounded.PushPin
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.relay.automation.ui.MainActivity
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
    onEdit: (Workflow) -> Unit,
    onInstallTemplate: (Workflow) -> Unit = {}
) {
    val context = LocalContext.current
    var showGallery by remember { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Shortcuts", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
            FilledTonalButton(onClick = { showGallery = true }) {
                Text("Starter Gallery")
            }
        }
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
                            Row {
                                IconButton(onClick = { pinWorkflowShortcut(context, wf) }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Rounded.PushPin, contentDescription = "Pin to Home Screen", modifier = Modifier.size(16.dp))
                                }
                                IconButton(onClick = { onEdit(wf) }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Rounded.Edit, contentDescription = "Edit shortcut", modifier = Modifier.size(18.dp))
                                }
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
    if (showGallery) {
        val templates = remember { StarterGallery.templates() }
        AlertDialog(
            onDismissRequest = { showGallery = false },
            title = { Text("Starter Shortcuts Gallery") },
            text = {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(templates, key = { it.id }) { tpl ->
                        val installed = workflows.any { it.id == tpl.id }
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(tpl.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text(tpl.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                    FilledTonalButton(onClick = {
                                        onInstallTemplate(tpl)
                                    }) {
                                        Text(if (installed) "Re-install" else "Install")
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { showGallery = false }) { Text("Close") } }
        )
    }
}

@Composable
fun PowerScreen(
    workflows: List<Workflow> = emptyList(),
    variables: List<VariableEntry>,
    logs: List<ExecutionLog>,
    onBindQuickTile: (Int, String) -> Unit = { _, _ -> },
    onSetVariable: (String, String, Boolean) -> Unit,
    onDeleteVariable: (String) -> Unit,
    onClearLogs: () -> Unit,
    onExportJson: () -> String,
    onImportJson: (String) -> Unit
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
    val localIp = remember { readLocalWifiIp(context) }

    val runtimePermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        permTick++
    }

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
                context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    ?: ""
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
                        "Webhook Server: http://$localIp:8765/run/<id_or_slug> • Plugins: ${plugins.size}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        item {
            Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Runtime Permissions & Bridges", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    PermissionRow("Calendar (Read & Create)", hasCalendar) {
                        runtimePermLauncher.launch(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR))
                    }
                    PermissionRow("Contacts (Search)", hasContacts) {
                        runtimePermLauncher.launch(arrayOf(Manifest.permission.READ_CONTACTS))
                    }
                    PermissionRow("Location (GPS & Address)", hasLocation) {
                        runtimePermLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                    }
                    PermissionRow("Notifications", hasNotifPerm) {
                        if (Build.VERSION.SDK_INT >= 33) {
                            runtimePermLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                        }
                    }
                    PermissionRow("Termux RUN_COMMAND", hasTermuxPerm) {
                        runtimePermLauncher.launch(arrayOf(TermuxBridge.PERMISSION_RUN_COMMAND))
                    }
                    HorizontalDivider()
                    Text(
                        "Installed Bridges: Termux=${if (hasTermuxApp) "Ready" else "Missing"} • MacroDroid=${if (hasMacroDroidApp) "Ready" else "Missing"} • Tasker=${if (hasTaskerApp) "Ready" else "Not installed"} • Shizuku=${if (hasShizuku) "Ready" else "Off"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item {
            Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Quick Settings Tiles", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    listOf(1, 2, 3).forEach { slot ->
                        val bound = workflows.firstOrNull { wf ->
                            wf.triggers.any { it is TriggerSpec.QuickTile && it.tileSlot == slot }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("QS Tile #$slot", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                Text(bound?.name ?: "Unbound", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            FilledTonalButton(onClick = { bindingTileSlot = slot }) { Text("Bind") }
                        }
                    }
                }
            }
        }

        item {
            Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Encrypted Cloud Sync (AES-256-GCM)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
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
                        label = { Text(if (syncCfg.provider == "GITHUB") "GitHub Repo (owner/repo)" else "WebDAV File URL") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (syncCfg.provider == "GITHUB") {
                        OutlinedTextField(
                            value = syncCfg.filePath,
                            onValueChange = { syncCfg = syncCfg.copy(filePath = it) },
                            label = { Text("Backup File Path in Repo") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    OutlinedTextField(
                        value = syncCfg.token,
                        onValueChange = { syncCfg = syncCfg.copy(token = it) },
                        label = { Text(if (syncCfg.provider == "GITHUB") "GitHub PAT" else "Auth Header / Token (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = syncCfg.passphrase,
                        onValueChange = { syncCfg = syncCfg.copy(passphrase = it) },
                        label = { Text("Encryption Passphrase (min 4 chars)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Auto-Sync on Workflow Save", style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = syncCfg.autoSync, onCheckedChange = {
                            syncCfg = syncCfg.copy(autoSync = it)
                            CloudSyncManager.saveConfig(context, syncCfg)
                        })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(
                            enabled = !syncBusy,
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
                        ) { Text(if (syncBusy) "Syncing..." else "Push Encrypted") }
                        OutlinedButton(
                            enabled = !syncBusy,
                            onClick = {
                                CloudSyncManager.saveConfig(context, syncCfg)
                                syncBusy = true
                                scope.launch {
                                    val res = CloudSyncManager.pullEncryptedBackup(context)
                                    syncBusy = false
                                    res.onSuccess { plain ->
                                        onImportJson(plain)
                                    }.onFailure { err ->
                                        Toast.makeText(context, "Pull failed: ${err.message}", Toast.LENGTH_LONG).show()
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Pull & Restore") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                CloudSyncManager.saveConfig(context, syncCfg)
                                exportEncryptedLauncher.launch("relay-backup.relay.enc")
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Save .relay.enc (Drive)") }
                        OutlinedButton(
                            onClick = {
                                CloudSyncManager.saveConfig(context, syncCfg)
                                importEncryptedLauncher.launch(arrayOf("*/*"))
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Load .relay.enc") }
                    }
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
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        onClick = { exportFileLauncher.launch("relay-backup.relay.json") },
                        modifier = Modifier.weight(1f)
                    ) { Text("Export .relay File") }
                    OutlinedButton(
                        onClick = { importFileLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                        modifier = Modifier.weight(1f)
                    ) { Text("Import .relay File") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = {
                        val json = onExportJson()
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("Relay Backup JSON", json))
                        Toast.makeText(context, "Backup JSON copied", Toast.LENGTH_SHORT).show()
                    }, modifier = Modifier.weight(1f)) { Text("Copy JSON") }
                    OutlinedButton(onClick = { showImportDialog = true }, modifier = Modifier.weight(1f)) { Text("Paste JSON") }
                }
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
            val expanded = log.id in expandedLogIds
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth().clickable {
                    expandedLogIds = if (expanded) expandedLogIds - log.id else expandedLogIds + log.id
                }
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text("${if (log.success) "✓" else "✕"} ${log.workflowName}", fontWeight = FontWeight.SemiBold)
                        Text(timeStr, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text("${log.triggerSource} • ${log.summary}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (expanded && log.traces.isNotEmpty()) {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                        log.traces.forEachIndexed { i, tr ->
                            Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                                Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                    Text(
                                        "${i + 1}. ${if (tr.success) "✓" else "✕"} ${tr.blockLabel}",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text("${tr.durationMs}ms", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (tr.outputPreview.isNotBlank()) {
                                    Text(tr.outputPreview, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                }
                                if (!tr.error.isNullOrBlank()) {
                                    Text("Error: ${tr.error}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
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
