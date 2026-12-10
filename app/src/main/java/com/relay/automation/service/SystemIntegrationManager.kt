package com.relay.automation.service

import android.app.AutomaticZenRule
import android.app.NotificationManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.service.quicksettings.TileService
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.relay.automation.model.ActionBlock
import com.relay.automation.model.TriggerSpec
import com.relay.automation.model.Workflow
import com.relay.automation.ui.MainActivity

/**
 * Synchronizes Relay workflows with native Android OS surfaces:
 * 1. Launcher Dynamic Shortcuts (long-press Relay icon, Pixel Search, Home pins)
 * 2. Android Direct Share Targets for Share Sheet workflows
 * 3. Quick Settings Tile listening state refresh
 * 4. Home screen widgets refresh
 * 5. Android Modes / Pixel Rules (NotificationManager.AutomaticZenRule) for DND rules
 */
object SystemIntegrationManager {
    private const val SHARE_CATEGORY = "com.relay.automation.category.SHARE_TARGET"

    fun syncAll(context: Context, workflows: List<Workflow>) {
        val appCtx = context.applicationContext
        syncLauncherAndDirectShareShortcuts(appCtx, workflows)
        refreshQuickSettingsTiles(appCtx)
        refreshWidgets(appCtx)
        syncNativeZenModes(appCtx, workflows)
    }

    private fun syncLauncherAndDirectShareShortcuts(context: Context, workflows: List<Workflow>) {
        runCatching {
            val maxCount = ShortcutManagerCompat.getMaxShortcutCountPerActivity(context).coerceAtLeast(4)
            val shortcuts = mutableListOf<ShortcutInfoCompat>()

            // Top enabled Share Sheet workflows -> Direct Share targets
            workflows
                .filter { wf -> wf.enabled && wf.triggers.any { it is TriggerSpec.ShareSheet } }
                .take(2)
                .forEach { wf ->
                    val intent = Intent(context, MainActivity::class.java).apply {
                        action = Intent.ACTION_VIEW
                        data = Uri.parse("relay://run?id=${Uri.encode(wf.id)}&internal=1")
                    }
                    val info = ShortcutInfoCompat.Builder(context, "share_${wf.id}")
                        .setShortLabel(wf.name.take(24))
                        .setLongLabel(wf.name)
                        .setIcon(IconCompat.createWithResource(context, android.R.drawable.ic_menu_share))
                        .setCategories(setOf(SHARE_CATEGORY))
                        .setIntent(intent)
                        .setLongLived(true)
                        .build()
                    shortcuts.add(info)
                }

            // Top enabled Manual shortcuts -> Launcher / Pixel Search shortcuts
            workflows
                .filter { wf -> wf.enabled && wf.triggers.any { it is TriggerSpec.Manual } }
                .take((maxCount - shortcuts.size).coerceAtLeast(0))
                .forEach { wf ->
                    val intent = Intent(context, MainActivity::class.java).apply {
                        action = Intent.ACTION_VIEW
                        data = Uri.parse("relay://run?id=${Uri.encode(wf.id)}&internal=1")
                    }
                    val info = ShortcutInfoCompat.Builder(context, "run_${wf.id}")
                        .setShortLabel(wf.name.take(24))
                        .setLongLabel("Run ${wf.name}")
                        .setIcon(IconCompat.createWithResource(context, android.R.drawable.ic_media_play))
                        .setIntent(intent)
                        .build()
                    shortcuts.add(info)
                }

            ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts)
        }
    }

    fun refreshQuickSettingsTiles(context: Context) {
        listOf(
            RelayQuickTileService::class.java,
            RelayQuickTileService2::class.java,
            RelayQuickTileService3::class.java
        ).forEach { cls ->
            runCatching {
                TileService.requestListeningState(context, ComponentName(context, cls))
            }
        }
    }

    fun refreshWidgets(context: Context) {
        runCatching {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, RelayWidgetProvider::class.java))
            ids.forEach { id -> RelayWidgetProvider.updateSingleWidget(context, mgr, id) }
        }
    }

    /**
     * Registers enabled DND-capable Relay rules into Android's native Modes / AutomaticZenRule
     * registry when DND policy access is granted, so they appear in System Settings -> Modes.
     */
    private fun syncNativeZenModes(context: Context, workflows: List<Workflow>) {
        runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (!nm.isNotificationPolicyAccessGranted) return

            val dndRules = workflows.filter { wf ->
                wf.actions.any { it is ActionBlock.SetDnd }
            }
            val existing = nm.automaticZenRules.orEmpty()
            val desiredNames = dndRules.map { "Relay: ${it.name}" }.toSet()

            // Remove stale Relay-owned zen rules that were deleted
            existing.forEach { (ruleId, rule) ->
                if (rule.name?.startsWith("Relay: ") == true && rule.name !in desiredNames) {
                    runCatching { nm.removeAutomaticZenRule(ruleId) }
                }
            }

            // Add or update each DND rule
            dndRules.forEach { wf ->
                val ruleName = "Relay: ${wf.name}"
                val conditionUri = Uri.parse("condition://relay.automation/rule/${wf.id}")
                val dndBlock = wf.actions.filterIsInstance<ActionBlock.SetDnd>().firstOrNull()
                val filter = when (dndBlock?.mode?.uppercase()) {
                    "ALARMS" -> NotificationManager.INTERRUPTION_FILTER_ALARMS
                    "NONE" -> NotificationManager.INTERRUPTION_FILTER_NONE
                    "OFF" -> NotificationManager.INTERRUPTION_FILTER_ALL
                    else -> NotificationManager.INTERRUPTION_FILTER_PRIORITY
                }
                val matchEntry = existing.entries.firstOrNull { it.value.name == ruleName }
                val zenRule = AutomaticZenRule(
                    ruleName,
                    null,
                    ComponentName(context, MainActivity::class.java),
                    conditionUri,
                    null,
                    filter,
                    wf.enabled
                )
                if (matchEntry == null) {
                    nm.addAutomaticZenRule(zenRule)
                } else {
                    nm.updateAutomaticZenRule(matchEntry.key, zenRule)
                }
            }
        }
    }
}
