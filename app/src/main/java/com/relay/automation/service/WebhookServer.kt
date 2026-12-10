package com.relay.automation.service

import android.net.Uri
import com.relay.automation.RelayApplication
import com.relay.automation.data.SecretVault
import com.relay.automation.model.TriggerSpec
import com.relay.automation.model.TypedValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

class WebhookServer(private val scope: CoroutineScope, private val port: Int = 8765) {
    private var serverSocket: ServerSocket? = null
    private var serverJob: Job? = null
    private val clientPermits = Semaphore(8)

    fun start() {
        if (serverJob?.isActive == true) return
        serverJob = scope.launch(Dispatchers.IO) {
            runCatching {
                val ss = ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port))
                }
                serverSocket = ss
                while (isActive && !ss.isClosed) {
                    val client = runCatching { ss.accept() }.getOrNull() ?: break
                    launch(Dispatchers.IO) { clientPermits.withPermit { runCatching { handleClient(client) } } }
                }
            }
        }
    }

    fun stop() {
        runCatching { serverSocket?.close() }
        serverSocket = null
        serverJob?.cancel()
        serverJob = null
    }

    private suspend fun handleClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = CLIENT_TIMEOUT_MS
            val reader = BufferedReader(InputStreamReader(s.getInputStream()))
            val requestLine = reader.readLine() ?: return
            val parts = requestLine.split(" ")
            val method = parts.getOrNull(0)?.uppercase() ?: "GET"
            val rawPath = parts.getOrNull(1) ?: "/"

            var contentLength = 0
            var providedToken = ""
            var headerLines = 0
            while (headerLines < MAX_HEADER_LINES) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                headerLines++
                when {
                    line.startsWith("Content-Length:", ignoreCase = true) -> {
                        contentLength = line.substringAfter(":").trim().toIntOrNull() ?: 0
                    }
                    line.startsWith("Authorization:", ignoreCase = true) -> {
                        val v = line.substringAfter(":").trim()
                        if (v.startsWith("Bearer ", ignoreCase = true)) {
                            providedToken = v.substring(7).trim()
                        }
                    }
                    line.startsWith("X-Relay-Token:", ignoreCase = true) -> {
                        providedToken = line.substringAfter(":").trim()
                    }
                }
            }

            val body = if (contentLength > 0) {
                val toRead = contentLength.coerceAtMost(MAX_BODY_CHARS)
                val buf = CharArray(toRead)
                var offset = 0
                while (offset < toRead) {
                    val n = reader.read(buf, offset, toRead - offset)
                    if (n <= 0) break
                    offset += n
                }
                if (offset > 0) String(buf, 0, offset) else ""
            } else ""

            val uri = Uri.parse("http://localhost$rawPath")
            val pathSegments = uri.pathSegments
            if (pathSegments.size >= 2 && pathSegments[0] == "run") {
                val app = RelayApplication.instance
                val expectedToken = SecretVault.getOrCreateWebhookToken(app)
                if (!SecretVault.constantTimeEquals(providedToken, expectedToken)) {
                    writeResponse(
                        s,
                        401,
                        JSONObject().put("error", "Unauthorized: provide Authorization: Bearer <token>").toString()
                    )
                    return
                }

                val target = pathSegments[1]
                val queryInput = uri.getQueryParameter("input").orEmpty()
                val inputStr = body.ifBlank { queryInput }
                val wf = app.repository.workflows.value.firstOrNull { wf ->
                    wf.enabled && (
                        wf.triggers.any {
                            (it is TriggerSpec.Webhook && it.slug.equals(target, ignoreCase = true)) ||
                                (it is TriggerSpec.DeepLink && it.slug.equals(target, ignoreCase = true))
                        } || (wf.id == target && (wf.allowExternalTrigger || wf.triggers.any { it is TriggerSpec.Webhook }))
                    )
                }

                if (wf == null) {
                    writeResponse(s, 404, JSONObject().put("error", "Workflow not found or not webhook-enabled").put("target", target).toString())
                    return
                }

                val typedInput = if (inputStr.isBlank()) TypedValue.Empty else TypedValue.Text(inputStr)
                if (app.runner.hasInteractiveBlock(wf.actions)) {
                    scope.launch(Dispatchers.IO) {
                        app.runner.run(wf, "HTTP Webhook ($method)", typedInput)
                    }
                    val resp = JSONObject()
                        .put("status", "accepted")
                        .put("workflow", wf.name)
                        .put("note", "Interactive workflow dispatched asynchronously")
                        .toString()
                    writeResponse(s, 202, resp)
                } else {
                    val log = app.runner.run(wf, "HTTP Webhook ($method)", typedInput)
                    val resp = JSONObject()
                        .put("status", "triggered")
                        .put("workflow", wf.name)
                        .put("success", log.success)
                        .put("summary", log.summary)
                        .toString()
                    writeResponse(s, 200, resp)
                }
            } else {
                val info = JSONObject()
                    .put("service", "Relay Webhook Server")
                    .put("auth", "Authorization: Bearer <token> required on /run/*")
                    .put("usage", "POST /run/<workflowId_or_slug>")
                    .toString()
                writeResponse(s, 200, info)
            }
        }
    }

    private fun writeResponse(socket: Socket, code: Int, jsonBody: String) {
        val statusText = when (code) {
            200 -> "OK"
            202 -> "Accepted"
            401 -> "Unauthorized"
            else -> "Not Found"
        }
        val bytes = jsonBody.toByteArray(Charsets.UTF_8)
        val headers = "HTTP/1.1 $code $statusText\r\n" +
            "Content-Type: application/json; charset=utf-8\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Connection: close\r\n\r\n"
        socket.getOutputStream().apply {
            write(headers.toByteArray(Charsets.UTF_8))
            write(bytes)
            flush()
        }
    }

    companion object {
        private const val CLIENT_TIMEOUT_MS = 5_000
        private const val MAX_HEADER_LINES = 64
        private const val MAX_BODY_CHARS = 65_536
    }
}
