package com.relay.automation.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import com.relay.automation.RelayApplication
import com.relay.automation.model.TriggerSpec
import com.relay.automation.model.TypedValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class GeofenceReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val workflowId = intent.getStringExtra("workflow_id") ?: return
        val triggerId = intent.getStringExtra("trigger_id") ?: return
        val entering = intent.getBooleanExtra(LocationManager.KEY_PROXIMITY_ENTERING, true)

        val app = RelayApplication.instance
        val wf = app.repository.getWorkflow(workflowId) ?: return
        if (!wf.enabled) return
        val trig = wf.triggers.filterIsInstance<TriggerSpec.Geofence>().find { it.id == triggerId } ?: return

        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(9_000L) {
                    if (entering == trig.onEnter) {
                        app.runner.run(
                            wf,
                            "Geofence ${if (entering) "Enter" else "Exit"} (${trig.label})",
                            TypedValue.Text(trig.label)
                        )
                    } else if (trig.onEnter && !entering && wf.exitActions.isNotEmpty()) {
                        app.runner.run(
                            wf,
                            "Geofence Exit (${trig.label})",
                            TypedValue.Text(trig.label),
                            isExitRun = true
                        )
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }
}
