package com.relay.automation.backend

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle

data class DiscoveredTaskerPlugin(
    val label: String,
    val packageName: String,
    val activityClass: String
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
}
