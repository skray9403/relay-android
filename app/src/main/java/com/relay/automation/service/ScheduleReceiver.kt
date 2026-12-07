package com.relay.automation.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.relay.automation.RelayApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class ScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val workflowId = intent.getStringExtra("workflow_id") ?: return
        val app = RelayApplication.instance
        val wf = app.repository.getWorkflow(workflowId) ?: return
        if (!wf.enabled) return
        CoroutineScope(Dispatchers.IO).launch {
            app.runner.run(wf, "Scheduled Time")
        }
    }
}
