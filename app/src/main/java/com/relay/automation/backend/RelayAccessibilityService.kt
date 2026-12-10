package com.relay.automation.backend

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.relay.automation.RelayApplication
import com.relay.automation.model.TriggerSpec
import com.relay.automation.model.TypedValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.Locale

class RelayAccessibilityService : AccessibilityService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var lastPackage: String = ""

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onDestroy() {
        super.onDestroy()
        if (instance === this) instance = null
        scope.cancel()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString().orEmpty()
        if (pkg.isBlank() || pkg == lastPackage || pkg == packageName) return
        val previousPkg = lastPackage
        lastPackage = pkg

        val app = RelayApplication.instance
        val enabledWorkflows = app.repository.workflows.value.filter { it.enabled }
        enabledWorkflows.forEach { wf ->
            if (previousPkg.isNotBlank()) {
                wf.triggers.filterIsInstance<TriggerSpec.AppClosed>().forEach { trig ->
                    if (trig.packageName.isBlank() || trig.packageName == previousPkg) {
                        scope.launch { app.runner.run(wf, "App Closed ($previousPkg)", TypedValue.Text(previousPkg)) }
                    }
                }
                if (wf.exitActions.isNotEmpty()) {
                    wf.triggers.filterIsInstance<TriggerSpec.AppLaunched>().forEach { trig ->
                        if (trig.packageName == previousPkg) {
                            scope.launch { app.runner.run(wf, "App Exit ($previousPkg)", TypedValue.Text(previousPkg), isExitRun = true) }
                        }
                    }
                }
            }
            wf.triggers.filterIsInstance<TriggerSpec.AppLaunched>().forEach { trig ->
                if (trig.packageName.isBlank() || trig.packageName == pkg) {
                    scope.launch { app.runner.run(wf, "App Opened ($pkg)", TypedValue.Text(pkg)) }
                }
            }
        }
    }

    override fun onInterrupt() = Unit

    fun performTap(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 60L)
        return dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    fun performSwipe(sx: Float, sy: Float, ex: Float, ey: Float, durationMs: Long): Boolean {
        val path = Path().apply {
            moveTo(sx, sy)
            lineTo(ex, ey)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(50L, 3000L))
        return dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    fun clickByText(query: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val matches = root.findAccessibilityNodeInfosByText(query)
        for (node in matches) {
            var cur: AccessibilityNodeInfo? = node
            while (cur != null) {
                if (cur.isClickable) return cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                cur = cur.parent
            }
        }
        return false
    }

    fun readVisibleScreenText(): String {
        val root = rootInActiveWindow ?: return ""
        val sb = StringBuilder()
        var visited = 0
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > MAX_TREE_DEPTH || visited >= MAX_TREE_NODES) return
            visited++
            node.text?.toString()?.takeIf { it.isNotBlank() }?.let { sb.appendLine(it) }
            for (i in 0 until node.childCount) {
                if (visited >= MAX_TREE_NODES) break
                walk(node.getChild(i), depth + 1)
            }
        }
        walk(root, 0)
        return sb.toString().trim()
    }

    fun performNamedGlobalAction(name: String): Boolean {
        val code = when (name.uppercase(Locale.US)) {
            "BACK" -> GLOBAL_ACTION_BACK
            "HOME" -> GLOBAL_ACTION_HOME
            "RECENTS" -> GLOBAL_ACTION_RECENTS
            "NOTIFICATIONS" -> GLOBAL_ACTION_NOTIFICATIONS
            "SCREENSHOT" -> GLOBAL_ACTION_TAKE_SCREENSHOT
            "LOCK_SCREEN" -> GLOBAL_ACTION_LOCK_SCREEN
            "SPLIT_SCREEN" -> GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN
            else -> GLOBAL_ACTION_HOME
        }
        return performGlobalAction(code)
    }

    companion object {
        private const val MAX_TREE_DEPTH = 24
        private const val MAX_TREE_NODES = 400

        @Volatile
        var instance: RelayAccessibilityService? = null
            private set
    }
}
