package com.relay.automation.service

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import com.relay.automation.RelayApplication
import com.relay.automation.model.TriggerSpec
import com.relay.automation.model.TypedValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class ShareEntryActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val input = extractInput(intent)
        val app = RelayApplication.instance
        val targets = app.repository.workflows.value.filter { wf ->
            wf.enabled && wf.triggers.any { it is TriggerSpec.ShareSheet }
        }
        if (targets.isEmpty()) {
            Toast.makeText(this, "No enabled Share Sheet workflows in Relay", Toast.LENGTH_SHORT).show()
        } else {
            CoroutineScope(Dispatchers.IO).launch {
                targets.forEach { wf -> app.runner.run(wf, "Share Sheet", input) }
            }
            Toast.makeText(this, "Running ${targets.first().name}…", Toast.LENGTH_SHORT).show()
        }
        finish()
    }

    private fun extractInput(intent: Intent?): TypedValue {
        if (intent == null) return TypedValue.Empty
        val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
        if (!sharedText.isNullOrBlank()) {
            return if (sharedText.startsWith("http://") || sharedText.startsWith("https://")) {
                TypedValue.Url(sharedText)
            } else {
                TypedValue.Text(sharedText)
            }
        }
        @Suppress("DEPRECATION")
        val streamUri = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        if (streamUri != null) {
            return TypedValue.FileUri(streamUri.toString(), intent.type ?: "*/*")
        }
        return TypedValue.Empty
    }
}
