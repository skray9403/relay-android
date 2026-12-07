package com.relay.automation.backend

import android.content.pm.PackageManager
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.Locale

object ShizukuBackend {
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
        // Uses Shizuku's privileged newProcess via reflection for compatibility across Shizuku 13.x
        val method = Shizuku::class.java.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java
        ).apply { isAccessible = true }
        val proc = method.invoke(null, arrayOf("sh", "-c", command), null, null) as Process
        val out = BufferedReader(InputStreamReader(proc.inputStream)).readText()
        val err = BufferedReader(InputStreamReader(proc.errorStream)).readText()
        proc.waitFor()
        return (out + if (err.isNotBlank()) "\n$err" else "").trim()
    }

    fun toggleRadio(target: String, enable: Boolean): String {
        val cmd = when (target.uppercase(Locale.US)) {
            "MOBILE_DATA" -> if (enable) "svc data enable" else "svc data disable"
            "AIRPLANE" -> if (enable) "cmd connectivity airplane-mode enable" else "cmd connectivity airplane-mode disable"
            "NFC" -> if (enable) "svc nfc enable" else "svc nfc disable"
            "LOCATION" -> if (enable) "settings put secure location_mode 3" else "settings put secure location_mode 0"
            else -> throw IllegalArgumentException("Unknown radio target: $target")
        }
        return runShell(cmd)
    }
}
