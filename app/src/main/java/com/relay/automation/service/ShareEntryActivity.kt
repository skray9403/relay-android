package com.relay.automation.service

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.core.content.FileProvider
import com.relay.automation.RelayApplication
import com.relay.automation.model.TriggerSpec
import com.relay.automation.model.TypedValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

class ShareEntryActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mimeType = intent?.type ?: "text/plain"
        val input = extractInput(intent)
        val app = RelayApplication.instance
        val targets = app.repository.workflows.value.filter { wf ->
            wf.enabled && wf.triggers.any { trig ->
                trig is TriggerSpec.ShareSheet && matchesMime(trig.mimeFilter, mimeType)
            }
        }
        if (targets.isEmpty()) {
            Toast.makeText(this, "No matching Share Sheet workflows in Relay", Toast.LENGTH_SHORT).show()
        } else {
            CoroutineScope(Dispatchers.IO).launch {
                targets.forEach { wf -> app.runner.run(wf, "Share Sheet", input, isUntrustedExternal = !wf.allowExternalTrigger) }
            }
            Toast.makeText(this, "Running ${targets.first().name}…", Toast.LENGTH_SHORT).show()
        }
        finish()
    }

    private fun matchesMime(filter: String, incoming: String): Boolean {
        val f = filter.trim().lowercase()
        val inc = incoming.trim().lowercase()
        if (f.isBlank() || f == "*/*") return true
        if (f.endsWith("/*")) return inc.startsWith(f.removeSuffix("*"))
        return inc == f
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
            val mime = intent.type ?: "*/*"
            // Stage content:// stream into app cache before finish() revokes temporary URI permission
            val stagedUri = stageStreamToCache(streamUri, mime) ?: streamUri
            return TypedValue.FileUri(stagedUri.toString(), mime)
        }
        return TypedValue.Empty
    }

    private fun stageStreamToCache(uri: Uri, mime: String): Uri? = runCatching {
        val ext = when {
            mime.contains("png") -> "png"
            mime.contains("jpeg") || mime.contains("jpg") -> "jpg"
            mime.contains("webp") -> "webp"
            mime.contains("pdf") -> "pdf"
            mime.contains("text") -> "txt"
            else -> "bin"
        }
        val dir = File(cacheDir, "shared_inputs").apply { mkdirs() }
        val out = File(dir, "share_${System.currentTimeMillis()}.$ext")
        contentResolver.openInputStream(uri)?.use { input ->
            out.outputStream().use { output -> input.copyTo(output) }
        } ?: return null
        FileProvider.getUriForFile(this, "${packageName}.fileprovider", out)
    }.getOrNull()
}
