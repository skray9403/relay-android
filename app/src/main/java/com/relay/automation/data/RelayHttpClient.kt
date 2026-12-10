package com.relay.automation.data

import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * Shared singleton OkHttpClient with bounded response reading and redirect-safe loopback SSRF guard.
 */
object RelayHttpClient {
    const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024 // 2 MB cap to prevent OOM
    private const val WEBHOOK_PORT = 8765

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            // Network interceptor inspects every hop including 3xx redirects after DNS resolution
            .addNetworkInterceptor { chain ->
                val req = chain.request()
                assertNotSelfWebhook(req.url.toString())
                val host = req.url.host
                val port = req.url.port
                if (port == WEBHOOK_PORT) {
                    val addrs = runCatching { InetAddress.getAllByName(host) }.getOrNull().orEmpty()
                    if (addrs.any { it.isLoopbackAddress || it.isAnyLocalAddress }) {
                        throw SecurityException("Blocked SSRF redirect/request targeting Relay's local webhook server")
                    }
                }
                chain.proceed(req)
            }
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

    fun isLoopbackOrAnyLocalHost(rawHost: String): Boolean {
        val host = rawHost.trim().trim('[', ']').lowercase()
        if (host.isEmpty()) return false
        if (host == "localhost" || host.endsWith(".localhost")) return true
        if (host == "0.0.0.0" || host == "::" || host == "::1" || host == "0:0:0:0:0:0:0:1") return true
        if (host.startsWith("127.") || host.startsWith("::ffff:127.") || host.startsWith("0:0:0:0:0:ffff:127.")) return true
        return false
    }

    fun assertNotSelfWebhook(url: String) {
        val parsed = runCatching { URI(url.trim()) }.getOrNull() ?: return
        val host = parsed.host.orEmpty()
        val port = parsed.port
        if (port == WEBHOOK_PORT && isLoopbackOrAnyLocalHost(host)) {
            throw SecurityException("Blocked SSRF request targeting Relay's local webhook server")
        }
    }
}
