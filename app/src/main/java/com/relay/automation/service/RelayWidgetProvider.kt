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
        for (widgetId in appWidgetIds) {
            updateSingleWidget(context, appWidgetManager, widgetId)
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        for (widgetId in appWidgetIds) {
            deleteWidgetWorkflow(context, widgetId)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_RUN_WIDGET) {
            val widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            val explicitId = intent.getStringExtra(EXTRA_WORKFLOW_ID)
            val storedId = if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) getWidgetWorkflowId(context, widgetId) else null
            val app = RelayApplication.instance
            val wf = (explicitId ?: storedId)?.let { app.repository.getWorkflow(it) }
                ?: app.repository.workflows.value.firstOrNull { it.enabled }
                ?: app.repository.workflows.value.firstOrNull()
            if (wf != null) {
                CoroutineScope(Dispatchers.IO).launch {
                    app.runner.run(wf, "Home Widget")
                }
            }
        }
    }

    companion object {
        const val ACTION_RUN_WIDGET = "com.relay.automation.ACTION_RUN_WIDGET"
        const val EXTRA_WORKFLOW_ID = "workflow_id"
        private const val PREFS_NAME = "relay_widgets"
        private const val KEY_PREFIX = "widget_"

        fun saveWidgetWorkflow(context: Context, appWidgetId: Int, workflowId: String) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString("$KEY_PREFIX$appWidgetId", workflowId)
                .apply()
        }

        fun getWidgetWorkflowId(context: Context, appWidgetId: Int): String? =
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString("$KEY_PREFIX$appWidgetId", null)

        fun deleteWidgetWorkflow(context: Context, appWidgetId: Int) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove("$KEY_PREFIX$appWidgetId")
                .apply()
        }

        fun updateSingleWidget(context: Context, appWidgetManager: AppWidgetManager, widgetId: Int) {
            val repo = RelayApplication.instance.repository
            val boundId = getWidgetWorkflowId(context, widgetId)
            val wf = boundId?.let { repo.getWorkflow(it) }
                ?: repo.workflows.value.firstOrNull { it.enabled }
                ?: repo.workflows.value.firstOrNull()
            val intent = Intent(context, RelayWidgetProvider::class.java).apply {
                action = ACTION_RUN_WIDGET
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                putExtra(EXTRA_WORKFLOW_ID, wf?.id)
            }
            val pi = PendingIntent.getBroadcast(
                context,
                widgetId,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val views = RemoteViews(context.packageName, android.R.layout.simple_list_item_1).apply {
                setTextViewText(android.R.id.text1, "▶ ${wf?.name ?: "Relay Run"}")
                setOnClickPendingIntent(android.R.id.text1, pi)
            }
            appWidgetManager.updateAppWidget(widgetId, views)
        }
    }
}
