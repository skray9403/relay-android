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

class ScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val workflowId = intent.getStringExtra("workflow_id") ?: return
        val triggerId = intent.getStringExtra("trigger_id")
        val app = RelayApplication.instance
        val wf = app.repository.getWorkflow(workflowId) ?: return
        if (!wf.enabled) return

        // Re-arm the next scheduled occurrence
        wf.triggers.filterIsInstance<TriggerSpec.TimeSchedule>()
            .firstOrNull { triggerId == null || it.id == triggerId }
            ?.let { TriggerScheduler.scheduleAlarm(context, wf.id, it) }

        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(9_000L) {
                    app.runner.run(wf, "Scheduled Time")
                }
            } finally {
                pending.finish()
            }
        }
    }
}
