package com.relay.automation.service

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.relay.automation.RelayApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class RelayWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val wf = RelayApplication.instance.repository.workflows.value.firstOrNull { it.enabled }
        for (widgetId in appWidgetIds) {
            val intent = Intent(context, RelayWidgetProvider::class.java).apply {
                action = ACTION_RUN_WIDGET
                putExtra("workflow_id", wf?.id)
            }
            val pi = PendingIntent.getBroadcast(
                context, widgetId, intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val views = RemoteViews(context.packageName, android.R.layout.simple_list_item_1).apply {
                setTextViewText(android.R.id.text1, "▶ ${wf?.name ?: "Relay Run"}")
                setOnClickPendingIntent(android.R.id.text1, pi)
            }
            appWidgetManager.updateAppWidget(widgetId, views)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_RUN_WIDGET) {
            val id = intent.getStringExtra("workflow_id")
            val app = RelayApplication.instance
            val wf = id?.let { app.repository.getWorkflow(it) } ?: app.repository.workflows.value.firstOrNull()
            if (wf != null) {
                CoroutineScope(Dispatchers.IO).launch {
                    app.runner.run(wf, "Home Widget")
                }
            }
        }
    }

    companion object {
        const val ACTION_RUN_WIDGET = "com.relay.automation.ACTION_RUN_WIDGET"
    }
}
