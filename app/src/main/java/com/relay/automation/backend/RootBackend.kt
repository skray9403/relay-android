package com.relay.automation.backend

import java.io.BufferedReader
import java.io.InputStreamReader

object RootBackend {
    fun isRootAvailable(): Boolean = runCatching {
        val p = Runtime.getRuntime().exec(arrayOf("su", "-c", "id"))
        p.waitFor() == 0
    }.getOrDefault(false)

    fun runSu(command: String): String {
        val proc = Runtime.getRuntime().exec(arrayOf("su", "-c", command))
        val out = BufferedReader(InputStreamReader(proc.inputStream)).readText()
        val err = BufferedReader(InputStreamReader(proc.errorStream)).readText()
        val code = proc.waitFor()
        if (code != 0) throw IllegalStateException("su exited $code: $err")
        return out.trim()
    }
}
