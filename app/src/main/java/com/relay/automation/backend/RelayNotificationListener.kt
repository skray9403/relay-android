package com.relay.automation.backend

import android.app.Notification
import android.app.RemoteInput
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.relay.automation.RelayApplication
import com.relay.automation.model.TriggerSpec
import com.relay.automation.model.TypedValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class RelayNotificationListener : NotificationListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        if (instance === this) instance = null
    }

    override fun onDestroy() {
        super.onDestroy()
        if (instance === this) instance = null
        scope.cancel()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null || sbn.packageName == packageName) return
        val extras = sbn.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val combined = "$title: $text".trim(':', ' ')

        val app = RelayApplication.instance
        app.repository.workflows.value.filter { it.enabled }.forEach { wf ->
            wf.triggers.filterIsInstance<TriggerSpec.NotificationReceived>().forEach { trig ->
                val pkgOk = trig.packageFilter.isBlank() || trig.packageFilter == sbn.packageName
                val txtOk = trig.textContains.isBlank() || combined.contains(trig.textContains, ignoreCase = true)
                if (pkgOk && txtOk) {
                    scope.launch {
                        app.runner.run(wf, "Notification (${sbn.packageName})", TypedValue.Text(combined))
                    }
                }
            }
        }
    }

    fun dismissMatching(packageFilter: String): Int {
        val list = activeNotifications?.filter {
            packageFilter.isBlank() || it.packageName == packageFilter
        }.orEmpty()
        list.forEach { cancelNotification(it.key) }
        return list.size
    }

    fun replyToMatching(packageFilter: String, replyText: String): Int {
        var count = 0
        activeNotifications?.filter {
            packageFilter.isBlank() || it.packageName == packageFilter
        }?.forEach { sbn ->
            val action = sbn.notification.actions?.firstOrNull { !it.remoteInputs.isNullOrEmpty() } ?: return@forEach
            val remoteInput = action.remoteInputs.first()
            val intent = Intent()
            val bundle = Bundle().apply { putCharSequence(remoteInput.resultKey, replyText) }
            RemoteInput.addResultsToIntent(arrayOf(remoteInput), intent, bundle)
            runCatching {
                action.actionIntent.send(this, 0, intent)
                count++
            }
        }
        return count
    }

    companion object {
        @Volatile
        var instance: RelayNotificationListener? = null
            private set
    }
}
