package com.relay.automation.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.relay.automation.RelayApplication
import com.relay.automation.model.TriggerSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            RelayForegroundService.startIfEnabled(context)
            val app = RelayApplication.instance
            TriggerScheduler.syncAll(context, app.repository.workflows.value)
            CoroutineScope(Dispatchers.IO).launch {
                app.repository.workflows.value
                    .filter { wf -> wf.enabled && wf.triggers.any { it is TriggerSpec.BootCompleted } }
                    .forEach { wf -> app.runner.run(wf, "Boot Completed") }
            }
        }
    }
}
