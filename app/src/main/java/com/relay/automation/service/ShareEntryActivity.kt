package com.relay.automation.service

import android.app.Activity
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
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
        if (intent?.action != Intent.ACTION_SEND) {
            finish()
            return
        }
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
        val streamUri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        if (streamUri != null) {
            val ownAuthority = "${packageName}.fileprovider"
            if (!isSafeExternalShareUri(streamUri.scheme, streamUri.authority, ownAuthority)) {
                return TypedValue.Empty
            }
            val mime = intent.type ?: "*/*"
            // Stage external content:// stream into scoped cache with strict size cap
            val stagedUri = stageStreamToCache(streamUri, mime) ?: return TypedValue.Empty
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
        pruneOldSharedFiles(dir)
        val out = File(dir, "share_${System.currentTimeMillis()}.$ext")
        val copied = contentResolver.openInputStream(uri)?.use { input ->
            out.outputStream().use { output ->
                val buf = ByteArray(8192)
                var total = 0L
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_SHARED_BYTES) {
                        out.delete()
                        return null
                    }
                    output.write(buf, 0, read)
                }
                total
            }
        } ?: return null
        if (copied <= 0L) {
            out.delete()
            return null
        }
        FileProvider.getUriForFile(this, "${packageName}.fileprovider", out)
    }.getOrNull()

    private fun pruneOldSharedFiles(dir: File) {
        val files = dir.listFiles()?.sortedByDescending { it.lastModified() } ?: return
        files.drop(MAX_CACHED_SHARED_FILES).forEach { runCatching { it.delete() } }
    }

    companion object {
        private const val MAX_SHARED_BYTES = 25L * 1024L * 1024L // 25 MB cap
        private const val MAX_CACHED_SHARED_FILES = 20

        internal fun isSafeExternalShareUri(
            scheme: String?,
            authority: String?,
            ownFileProviderAuthority: String
        ): Boolean {
            if (!ContentResolver.SCHEME_CONTENT.equals(scheme, ignoreCase = true)) return false
            if (authority.isNullOrBlank()) return false
            if (authority.equals(ownFileProviderAuthority, ignoreCase = true)) return false
            return true
        }
    }
}
