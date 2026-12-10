package com.relay.automation.data

import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * Shared singleton OkHttpClient with bounded response reading and loopback SSRF guard.
 */
object RelayHttpClient {
    const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024 // 2 MB cap to prevent OOM

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    fun readBoundedBody(response: Response, maxBytes: Int = MAX_RESPONSE_BYTES): String {
        val stream = response.body?.byteStream() ?: return ""
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (total < maxBytes) {
            val read = stream.read(buf, 0, minOf(buf.size, maxBytes - total))
            if (read <= 0) break
            out.write(buf, 0, read)
            total += read
        }
        return out.toString(Charsets.UTF_8.name())
    }

    fun assertNotSelfWebhook(url: String) {
        val parsed = runCatching { URI(url.trim()) }.getOrNull() ?: return
        val host = parsed.host?.trim('[', ']')?.lowercase().orEmpty()
        val port = parsed.port
        if ((host == "127.0.0.1" || host == "localhost" || host == "::1" || host == "0.0.0.0") && port == 8765) {
            throw SecurityException("Blocked SSRF request targeting Relay's local webhook server")
        }
    }
}
