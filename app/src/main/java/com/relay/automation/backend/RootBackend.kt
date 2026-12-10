package com.relay.automation.backend

import java.util.concurrent.TimeUnit

object RootBackend {
    fun isRootAvailable(): Boolean = runCatching {
        val p = ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start()
        val ok = p.waitFor(5, TimeUnit.SECONDS) && p.exitValue() == 0
        if (!ok) p.destroyForcibly()
        ok
    }.getOrDefault(false)

    fun runSu(command: String): String {
        val proc = ProcessBuilder("su", "-c", command).start()
        val output = ShizukuBackend.readProcessSafely(proc)
        val code = proc.exitValue()
        if (code != 0) throw IllegalStateException("su exited $code: $output")
        return output
    }
}
