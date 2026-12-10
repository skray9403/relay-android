package com.relay.automation.backend

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.relay.automation.RelayApplication
import com.relay.automation.model.TypedValue
import com.relay.automation.model.Workflow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class RelayExternalTriggerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_RUN_WORKFLOW) return
        val senderPkg = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) sentFromPackage else null
        val wfId = intent.getStringExtra("workflow_id").orEmpty()
        val wfName = intent.getStringExtra("workflow_name").orEmpty()
        val input = intent.getStringExtra("input").orEmpty()
        val baseSource = intent.getStringExtra("source").orEmpty().ifBlank { "External Intent" }
        val source = if (!senderPkg.isNullOrBlank()) "$baseSource ($senderPkg)" else baseSource

        val repo = RelayApplication.instance.repository
        val wf = (repo.getWorkflow(wfId)
            ?: repo.workflows.value.firstOrNull { it.name.equals(wfName, ignoreCase = true) })
            ?.takeIf { it.enabled && it.allowExternalTrigger }
            ?: return

        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(9_000L) {
                    RelayApplication.instance.runner.run(
                        workflow = wf,
                        triggerSource = source,
                        initialInput = if (input.isNotBlank()) TypedValue.Text(input) else TypedValue.Empty,
                        isUntrustedExternal = true
                    )
                }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_RUN_WORKFLOW = "com.relay.automation.RUN_WORKFLOW"
    }
}

class RelayPluginEditActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val existingBundle = intent.getBundleExtra(TaskerPluginHost.EXTRA_BUNDLE)
        val initialWfId = existingBundle?.getString("workflow_id").orEmpty()
        val initialInput = existingBundle?.getString("input").orEmpty()

        setContent {
            MaterialTheme {
                val workflows = remember { RelayApplication.instance.repository.workflows.value }
                var selectedId by remember { mutableStateOf(initialWfId) }
                var inputExpr by remember { mutableStateOf(initialInput) }

                Surface(modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .statusBarsPadding()
                            .navigationBarsPadding()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            "Relay Plugin Action",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            "Select a Relay workflow to run when triggered from Tasker or MacroDroid.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedTextField(
                            value = inputExpr,
                            onValueChange = { inputExpr = it },
                            label = { Text("Input to Pass (optional, e.g. %par1)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        LazyColumn(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(workflows, key = { it.id }) { wf: Workflow ->
                                val isSel = wf.id == selectedId
                                FilledTonalButton(
                                    onClick = { selectedId = wf.id },
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = if (isSel) {
                                        ButtonDefaults.buttonColors()
                                    } else {
                                        ButtonDefaults.filledTonalButtonColors()
                                    }
                                ) {
                                    Text("${if (isSel) "✓ " else ""}${wf.name}")
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    setResult(Activity.RESULT_CANCELED)
                                    finish()
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("Cancel") }
                            Button(
                                onClick = {
                                    val chosen = workflows.firstOrNull { it.id == selectedId }
                                        ?: workflows.firstOrNull()
                                    if (chosen == null) {
                                        setResult(Activity.RESULT_CANCELED)
                                        finish()
                                        return@Button
                                    }
                                    val bundle = Bundle().apply {
                                        putString("workflow_id", chosen.id)
                                        putString("workflow_name", chosen.name)
                                        putString("input", inputExpr)
                                    }
                                    val result = Intent().apply {
                                        putExtra(TaskerPluginHost.EXTRA_BUNDLE, bundle)
                                        putExtra(
                                            TaskerPluginHost.EXTRA_STRING_BLURB,
                                            "Run Relay: ${chosen.name}" + if (inputExpr.isNotBlank()) " ($inputExpr)" else ""
                                        )
                                    }
                                    setResult(Activity.RESULT_OK, result)
                                    finish()
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("Save") }
                        }
                    }
                }
            }
        }
    }
}

class RelayPluginFireReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TaskerPluginHost.ACTION_FIRE_SETTING) return
        val bundle = intent.getBundleExtra(TaskerPluginHost.EXTRA_BUNDLE) ?: return
        val wfId = bundle.getString("workflow_id").orEmpty()
        val wfName = bundle.getString("workflow_name").orEmpty()
        val input = bundle.getString("input").orEmpty()

        val repo = RelayApplication.instance.repository
        val senderPkg = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) sentFromPackage else null
        val wf = (repo.getWorkflow(wfId)
            ?: repo.workflows.value.firstOrNull { it.name.equals(wfName, ignoreCase = true) })
            ?.takeIf { it.enabled && it.allowExternalTrigger }
            ?: return

        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val log = withTimeoutOrNull(9_000L) {
                    RelayApplication.instance.runner.run(
                        workflow = wf,
                        triggerSource = if (!senderPkg.isNullOrBlank()) "Plugin ($senderPkg)" else "Tasker/MacroDroid Plugin",
                        initialInput = if (input.isNotBlank()) TypedValue.Text(input) else TypedValue.Empty,
                        isUntrustedExternal = true
                    )
                } ?: return@launch
                if (isOrderedBroadcast) {
                    val outBundle = Bundle().apply {
                        putString("relay_summary", log.summary)
                        putBoolean("relay_success", log.success)
                    }
                    setResult(Activity.RESULT_OK, log.summary, outBundle)
                }
            } finally {
                pending.finish()
            }
        }
    }
}
