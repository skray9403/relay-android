package com.relay.automation.backend

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

data class DiscoveredTaskerPlugin(
    val label: String,
    val packageName: String,
    val activityClass: String
)

data class TaskerPluginResult(
    val resultCode: Int,
    val resultData: String,
    val returnedVars: Map<String, String>
)

object TaskerPluginHost {
    const val ACTION_EDIT_SETTING = "com.twofortyfouram.locale.intent.action.EDIT_SETTING"
    const val ACTION_FIRE_SETTING = "com.twofortyfouram.locale.intent.action.FIRE_SETTING"
    const val EXTRA_BUNDLE = "com.twofortyfouram.locale.intent.extra.BUNDLE"
    const val EXTRA_STRING_BLURB = "com.twofortyfouram.locale.intent.extra.BLURB"

    fun discoverPlugins(context: Context): List<DiscoveredTaskerPlugin> {
        val pm = context.packageManager
        val resolved = pm.queryIntentActivities(Intent(ACTION_EDIT_SETTING), 0)
        return resolved.map { info ->
            DiscoveredTaskerPlugin(
                label = info.loadLabel(pm).toString(),
                packageName = info.activityInfo.packageName,
                activityClass = info.activityInfo.name
            )
        }.sortedBy { it.label }
    }

    fun fireSetting(
        context: Context,
        pluginPackage: String,
        pluginClass: String,
        extras: Map<String, String>
    ) {
        if (pluginPackage.isBlank()) throw IllegalArgumentException("No Tasker plugin configured")
        val bundle = Bundle().apply {
            extras.forEach { (k, v) -> putString(k, v) }
        }
        val intent = Intent(ACTION_FIRE_SETTING).apply {
            if (pluginClass.isNotBlank()) {
                component = ComponentName(pluginPackage, pluginClass)
            } else {
                setPackage(pluginPackage)
            }
            putExtra(EXTRA_BUNDLE, bundle)
        }
        context.sendBroadcast(intent)
    }

    suspend fun fireSettingAndAwait(
        context: Context,
        pluginPackage: String,
        pluginClass: String,
        extras: Map<String, String>,
        timeoutMs: Long = 8_000L
    ): TaskerPluginResult {
        if (pluginPackage.isBlank()) throw IllegalArgumentException("No Tasker plugin configured")
        val bundle = Bundle().apply {
            extras.forEach { (k, v) -> putString(k, v) }
        }
        val intent = Intent(ACTION_FIRE_SETTING).apply {
            if (pluginClass.isNotBlank()) {
                component = ComponentName(pluginPackage, pluginClass)
            } else {
                setPackage(pluginPackage)
            }
            putExtra(EXTRA_BUNDLE, bundle)
        }
        val deferred = CompletableDeferred<TaskerPluginResult>()
        val resultReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, resIntent: Intent?) {
                val outVars = mutableMapOf<String, String>()
                val resExtras = getResultExtras(false)
                resExtras?.keySet()?.forEach { key ->
                    val v = resExtras.get(key)
                    if (v is Bundle) {
                        v.keySet().forEach { subKey ->
                            outVars[subKey.removePrefix("%")] = v.get(subKey)?.toString().orEmpty()
                        }
                    } else if (v != null) {
                        outVars[key.removePrefix("%")] = v.toString()
                    }
                }
                deferred.complete(
                    TaskerPluginResult(
                        resultCode = resultCode,
                        resultData = resultData.orEmpty(),
                        returnedVars = outVars
                    )
                )
            }
        }
        context.sendOrderedBroadcast(
            intent,
            null,
            resultReceiver,
            null,
            Activity.RESULT_OK,
            null,
            null
        )
        return withTimeoutOrNull(timeoutMs) { deferred.await() }
            ?: TaskerPluginResult(Activity.RESULT_OK, "", emptyMap())
    }
}
