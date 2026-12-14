package com.relay.automation.backend

import android.content.pm.PackageManager
import rikka.shizuku.Shizuku
import java.io.InputStream
import java.util.Locale
import java.util.concurrent.TimeUnit

object ShizukuBackend {
    private const val SHELL_TIMEOUT_SECONDS = 15L
    private const val MAX_OUTPUT_BYTES = 256 * 1024 // 256 KB cap

    fun isAvailable(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    fun hasPermission(): Boolean = runCatching {
        isAvailable() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    fun requestPermission(requestCode: Int = 9001) {
        if (isAvailable() && !hasPermission()) {
            Shizuku.requestPermission(requestCode)
        }
    }

    fun runShell(command: String): String {
        if (!hasPermission()) {
            throw SecurityException("Shizuku is not running or permission not granted")
        }
        val method = Shizuku::class.java.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java
        ).apply { isAccessible = true }
        val proc = method.invoke(null, arrayOf("sh", "-c", command), null, null) as Process
        return readProcessSafely(proc)
    }

    internal fun readProcessSafely(proc: Process): String {
        val outBuf = StringBuilder()
        val errBuf = StringBuilder()
        val tOut = Thread { readBounded(proc.inputStream, outBuf) }.apply { isDaemon = true; start() }
        val tErr = Thread { readBounded(proc.errorStream, errBuf) }.apply { isDaemon = true; start() }

        val waitThread = Thread {
            runCatching { proc.waitFor() }
        }.apply {
            isDaemon = true
            start()
        }
        waitThread.join(SHELL_TIMEOUT_SECONDS * 1000L)
        if (waitThread.isAlive) {
            runCatching { proc.destroyForcibly() }
            throw IllegalStateException("Shell command timed out after ${SHELL_TIMEOUT_SECONDS}s")
        }
        tOut.join(1000)
        tErr.join(1000)
        val out = outBuf.toString()
        val err = errBuf.toString()
        return (out + if (err.isNotBlank()) "\n$err" else "").trim()
    }

    private fun readBounded(stream: InputStream, target: StringBuilder) {
        runCatching {
            val buf = ByteArray(4096)
            var total = 0
            while (total < MAX_OUTPUT_BYTES) {
                val n = stream.read(buf, 0, minOf(buf.size, MAX_OUTPUT_BYTES - total))
                if (n <= 0) break
                target.append(String(buf, 0, n, Charsets.UTF_8))
                total += n
            }
        }
    }

    fun runPrivilegedShell(command: String, preferRoot: Boolean = false): String {
        if (preferRoot) return RootBackend.runSu(command)
        return if (hasPermission()) runShell(command) else RootBackend.runSu(command)
    }

    fun toggleRadio(target: String, enable: Boolean): String {
        val cmd = when (target.uppercase(Locale.US)) {
            "MOBILE_DATA" -> if (enable) "svc data enable" else "svc data disable"
            "REFRESH_DATA" -> "cmd phone data disable && sleep 2 && cmd phone data enable"
            "NETWORK_4G" -> com.relay.automation.service.ShizukuModemWriter.buildSetNetworkCommand("01001111101111111111", com.relay.automation.service.ShizukuModemWriter.resolveActiveDataSlotId().let { if (it >= 0) it else 0 })
            "NETWORK_5G" -> com.relay.automation.service.ShizukuModemWriter.buildSetNetworkCommand("11001111101111111111", com.relay.automation.service.ShizukuModemWriter.resolveActiveDataSlotId().let { if (it >= 0) it else 0 })
            "AIRPLANE" -> if (enable) "cmd connectivity airplane-mode enable" else "cmd connectivity airplane-mode disable"
            "NFC" -> if (enable) "svc nfc enable" else "svc nfc disable"
            "LOCATION" -> if (enable) "settings put secure location_mode 3" else "settings put secure location_mode 0"
            "HOTSPOT" -> if (enable) "cmd wifi start-softap RelayHotspot open" else "cmd wifi stop-softap"
            "BACK_GESTURE" -> if (enable) {
                "settings put secure back_gesture_inset_scale_left 1.0 && settings put secure back_gesture_inset_scale_right 1.0"
            } else {
                "settings put secure back_gesture_inset_scale_left 0.0 && settings put secure back_gesture_inset_scale_right 0.0"
            }
            else -> throw IllegalArgumentException("Unknown radio target: $target")
        }
        return runPrivilegedShell(cmd)
    }
}
