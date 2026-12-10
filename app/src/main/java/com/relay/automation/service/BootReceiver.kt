package com.relay.automation.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.relay.automation.RelayApplication
import com.relay.automation.model.TriggerSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            RelayForegroundService.startIfEnabled(context)
            val app = RelayApplication.instance
            TriggerScheduler.syncAll(context, app.repository.workflows.value)
            val bootWorkflows = app.repository.workflows.value
                .filter { wf -> wf.enabled && wf.triggers.any { it is TriggerSpec.BootCompleted } }
            if (bootWorkflows.isEmpty()) return
            val pending = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    withTimeoutOrNull(9_000L) {
                        bootWorkflows.forEach { wf -> app.runner.run(wf, "Boot Completed") }
                    }
                } finally {
                    pending.finish()
                }
            }
        }
    }
}
