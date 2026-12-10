package com.relay.automation.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.relay.automation.model.*
import com.relay.automation.service.RelayForegroundService
import com.relay.automation.service.SystemIntegrationManager
import com.relay.automation.service.TriggerScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class RelayRepository(context: Context) {
    private val appContext = context.applicationContext
    private val dbHelper = RelayDatabase(appContext)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dbScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    // Compact JSON for fast, small SQLite storage
    private val dbJson = Json {
        prettyPrint = false
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    // Readable JSON for user-facing export/import
    val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val _workflows = MutableStateFlow<List<Workflow>>(emptyList())
    val workflows: StateFlow<List<Workflow>> = _workflows.asStateFlow()

    private val _variables = MutableStateFlow<List<VariableEntry>>(emptyList())
    val variables: StateFlow<List<VariableEntry>> = _variables.asStateFlow()

    private val _logs = MutableStateFlow<List<ExecutionLog>>(emptyList())
    val logs: StateFlow<List<ExecutionLog>> = _logs.asStateFlow()

    // Startup load is dispatched off the main thread by RelayApplication.onCreate()

    fun refreshAll() {
        _workflows.value = loadWorkflows()
        _variables.value = loadVariables()
        _logs.value = loadLogs()
    }

    private fun loadWorkflows(): List<Workflow> {
        val list = mutableListOf<Workflow>()
        dbHelper.readableDatabase.rawQuery(
            "SELECT payload FROM workflows ORDER BY updated_at DESC", null
        ).use { c ->
            while (c.moveToNext()) {
                val raw = c.getString(0)
                runCatching { dbJson.decodeFromString<Workflow>(raw) }
                    .onSuccess { list.add(it) }
            }
        }
        return list
    }

    private fun loadVariables(): List<VariableEntry> {
        val list = mutableListOf<VariableEntry>()
        dbHelper.readableDatabase.rawQuery(
            "SELECT var_key, var_value, is_secret, updated_at FROM variables ORDER BY var_key ASC", null
        ).use { c ->
            while (c.moveToNext()) {
                val isSecret = c.getInt(2) == 1
                val rawVal = c.getString(1)
                list.add(
                    VariableEntry(
                        key = c.getString(0),
                        value = if (isSecret) SecretVault.decrypt(rawVal) else rawVal,
                        isSecret = isSecret,
                        updatedAtMs = c.getLong(3)
                    )
                )
            }
        }
        return list
    }

    private fun loadLogs(): List<ExecutionLog> {
        val list = mutableListOf<ExecutionLog>()
        dbHelper.readableDatabase.rawQuery(
            "SELECT payload FROM execution_logs ORDER BY timestamp_ms DESC LIMIT 100", null
        ).use { c ->
            while (c.moveToNext()) {
                runCatching { dbJson.decodeFromString<ExecutionLog>(c.getString(0)) }
                    .onSuccess { list.add(it) }
            }
        }
        return list
    }

    fun upsertWorkflow(workflow: Workflow) {
        val updated = workflow.copy(updatedAtMs = System.currentTimeMillis())
        // Incremental in-memory StateFlow update for instant UI responsiveness
        val nextList = (_workflows.value.filterNot { it.id == updated.id } + updated)
            .sortedByDescending { it.updatedAtMs }
        _workflows.value = nextList

        dbScope.launch {
            val cv = ContentValues().apply {
                put("id", updated.id)
                put("payload", dbJson.encodeToString(updated))
                put("updated_at", updated.updatedAtMs)
            }
            dbHelper.writableDatabase.insertWithOnConflict(
                "workflows", null, cv, SQLiteDatabase.CONFLICT_REPLACE
            )
        }
        ioScope.launch {
            TriggerScheduler.syncAll(appContext, nextList)
            RelayForegroundService.syncServiceState(appContext, nextList)
            SystemIntegrationManager.syncAll(appContext, nextList)
            if (CloudSyncManager.loadConfig(appContext).autoSync) {
                val snapshot = exportBackupJson(false)
                CloudSyncManager.pushEncryptedBackup(appContext, snapshot)
            }
        }
    }

    fun bindQuickTile(slot: Int, workflowId: String) {
        val all = _workflows.value
        all.forEach { wf ->
            val hadSlot = wf.triggers.any { it is TriggerSpec.QuickTile && it.tileSlot == slot }
            if (wf.id == workflowId) {
                if (!hadSlot) {
                    upsertWorkflow(wf.copy(enabled = true, triggers = wf.triggers + TriggerSpec.QuickTile(tileSlot = slot)))
                }
            } else if (hadSlot) {
                upsertWorkflow(wf.copy(triggers = wf.triggers.filterNot { it is TriggerSpec.QuickTile && it.tileSlot == slot }))
            }
        }
    }

    fun deleteWorkflow(id: String) {
        val existing = _workflows.value.find { it.id == id }
        val nextList = _workflows.value.filterNot { it.id == id }
        _workflows.value = nextList
        dbScope.launch {
            dbHelper.writableDatabase.delete("workflows", "id = ?", arrayOf(id))
        }
        ioScope.launch {
            existing?.let { TriggerScheduler.cancelWorkflow(appContext, it) }
            RelayForegroundService.syncServiceState(appContext, nextList)
            SystemIntegrationManager.syncAll(appContext, nextList)
        }
    }

    fun toggleWorkflow(id: String, enabled: Boolean) {
        val wf = _workflows.value.find { it.id == id } ?: return
        upsertWorkflow(wf.copy(enabled = enabled))
    }

    fun getWorkflow(id: String): Workflow? = _workflows.value.find { it.id == id }

    fun setVariable(key: String, value: String, isSecret: Boolean = false) {
        val cleanKey = key.trim().removePrefix("%")
        if (cleanKey.isBlank()) return
        val now = System.currentTimeMillis()
        val entry = VariableEntry(cleanKey, value, isSecret, now)
        _variables.value = (_variables.value.filterNot { it.key == cleanKey } + entry).sortedBy { it.key }
        dbScope.launch {
            val storedValue = if (isSecret) SecretVault.encrypt(value) else value
            val cv = ContentValues().apply {
                put("var_key", cleanKey)
                put("var_value", storedValue)
                put("is_secret", if (isSecret) 1 else 0)
                put("updated_at", now)
            }
            dbHelper.writableDatabase.insertWithOnConflict(
                "variables", null, cv, SQLiteDatabase.CONFLICT_REPLACE
            )
        }
    }

    fun deleteVariable(key: String) {
        _variables.value = _variables.value.filterNot { it.key == key }
        dbScope.launch {
            dbHelper.writableDatabase.delete("variables", "var_key = ?", arrayOf(key))
        }
    }

    fun getGlobalVariablesMap(): Map<String, String> =
        _variables.value.associate { it.key to it.value }

    fun recordLog(log: ExecutionLog) {
        _logs.value = (listOf(log) + _logs.value.filterNot { it.id == log.id }).take(100)
        dbScope.launch {
            val db = dbHelper.writableDatabase
            val cv = ContentValues().apply {
                put("id", log.id)
                put("payload", dbJson.encodeToString(log))
                put("timestamp_ms", log.timestampMs)
            }
            db.insertWithOnConflict("execution_logs", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            // Prune SQLite logs beyond latest 200 entries so DB never grows unbounded
            db.execSQL(
                "DELETE FROM execution_logs WHERE id NOT IN (SELECT id FROM execution_logs ORDER BY timestamp_ms DESC LIMIT 200)"
            )
        }
    }

    fun clearLogs() {
        _logs.value = emptyList()
        dbScope.launch {
            dbHelper.writableDatabase.delete("execution_logs", null, null)
        }
    }

    fun exportBackupJson(includeSecrets: Boolean = false): String {
        val vars = _variables.value.filter { includeSecrets || !it.isSecret }
        return json.encodeToString(RelayBackupBundle(workflows = _workflows.value, variables = vars))
    }

    fun exportSingleWorkflowJson(workflow: Workflow): String =
        json.encodeToString(RelayBackupBundle(workflows = listOf(workflow), variables = emptyList()))

    fun importBackupJson(raw: String): Result<Int> = runCatching {
        val bundle = json.decodeFromString<RelayBackupBundle>(raw)
        // Security: imported workflows default to allowExternalTrigger = false
        bundle.workflows.forEach { upsertWorkflow(it.copy(allowExternalTrigger = false)) }
        bundle.variables.forEach { setVariable(it.key, it.value, it.isSecret) }
        bundle.workflows.size
    }

    fun seedPresetsIfEmpty() {
        if (_workflows.value.isNotEmpty()) return
        val presets = listOf(
            Workflow(
                id = "preset_bedtime_dnd",
                name = "Bedtime Charging DND",
                description = "Pixel Rules style: Enable Priority DND when charging after 10 PM.",
                kind = WorkflowKind.RULE,
                enabled = false,
                accentHex = 0xFF3949AB,
                triggers = listOf(TriggerSpec.ChargingState(pluggedIn = true)),
                constraints = listOf(ConstraintSpec.TimeWindow(startHour = 22, endHour = 7)),
                actions = listOf(
                    ActionBlock.SetDnd(mode = "PRIORITY"),
                    ActionBlock.ShowNotification(titleExpr = "Bedtime Mode", bodyExpr = "DND enabled while charging")
                ),
                exitActions = listOf(ActionBlock.SetDnd(mode = "OFF"))
            ),
            Workflow(
                id = "preset_work_wifi",
                name = "Work Wi-Fi Vibrate",
                description = "Pixel Rules style: Switch to Vibrate on Work Wi-Fi and restore Normal on disconnect.",
                kind = WorkflowKind.RULE,
                enabled = false,
                accentHex = 0xFF00796B,
                triggers = listOf(TriggerSpec.WifiState(ssidFilter = "OfficeWiFi", onConnect = true)),
                actions = listOf(ActionBlock.SetRingerMode(mode = "VIBRATE")),
                exitActions = listOf(ActionBlock.SetRingerMode(mode = "NORMAL"))
            ),
            Workflow(
                id = "preset_share_ip_lookup",
                name = "Quick IP & Weather JSON",
                description = "Apple Shortcuts style: HTTP GET -> JSON extract -> Clipboard + Notification.",
                kind = WorkflowKind.SHORTCUT,
                enabled = true,
                accentHex = 0xFF6A1B9A,
                triggers = listOf(TriggerSpec.Manual(), TriggerSpec.QuickTile(tileSlot = 1)),
                actions = listOf(
                    ActionBlock.HttpRequest(method = "GET", urlExpr = "https://httpbin.org/ip"),
                    ActionBlock.JsonExtract(inputExpr = "@prev", path = "origin"),
                    ActionBlock.ClipboardAction(write = true, textExpr = "@prev"),
                    ActionBlock.ShowNotification(titleExpr = "Public IP Copied", bodyExpr = "IP: @prev")
                )
            ),
            Workflow(
                id = "preset_js_transform",
                name = "Share Text -> Text Formatter",
                description = "Pure-Kotlin Shortcut: Receive Share Sheet text, transform via sandboxed pipeline, copy & toast.",
                kind = WorkflowKind.SHORTCUT,
                enabled = true,
                accentHex = 0xFFC62828,
                triggers = listOf(TriggerSpec.ShareSheet(mimeFilter = "text/*"), TriggerSpec.Manual()),
                actions = listOf(
                    ActionBlock.EvalExpression(
                        expression = "{{@prev | default(Relay Ready) | trim | upper}} [{{@prev | default(Relay Ready) | trim | len}} chars]"
                    ),
                    ActionBlock.ClipboardAction(write = true, textExpr = "@prev"),
                    ActionBlock.ShowToast(messageExpr = "Formatted: @prev")
                )
            )
        )
        presets.forEach { upsertWorkflow(it) }
    }
}
