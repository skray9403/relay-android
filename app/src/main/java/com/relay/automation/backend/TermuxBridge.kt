package com.relay.automation.backend

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class TermuxCommandResult(
    val stdout: String,
    val stderr: String,
    val exitCode: Int,
    val err: Int = 0,
    val errMsg: String = ""
)

object TermuxResultBus {
    private val seq = AtomicInteger(1000)
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<TermuxCommandResult>>()

    fun nextId(): Int = seq.incrementAndGet()

    fun register(execId: Int): CompletableDeferred<TermuxCommandResult> {
        val d = CompletableDeferred<TermuxCommandResult>()
        pending[execId] = d
        return d
    }

    fun complete(execId: Int, result: TermuxCommandResult) {
        pending.remove(execId)?.complete(result)
    }

    fun cancel(execId: Int) {
        pending.remove(execId)?.cancel()
    }
}

class TermuxResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val execId = intent.getIntExtra(EXTRA_EXEC_ID, -1)
        if (execId == -1) return
        val resultBundle = intent.getBundleExtra("result")
        val stdout = resultBundle?.getString("stdout").orEmpty()
        val stderr = resultBundle?.getString("stderr").orEmpty()
        val exitCode = resultBundle?.getInt("exitCode", -1) ?: -1
        val err = resultBundle?.getInt("err", 0) ?: 0
        val errMsg = resultBundle?.getString("errmsg").orEmpty()
        TermuxResultBus.complete(
            execId,
            TermuxCommandResult(
                stdout = stdout,
                stderr = stderr,
                exitCode = exitCode,
                err = err,
                errMsg = errMsg
            )
        )
    }

    companion object {
        const val EXTRA_EXEC_ID = "relay_termux_exec_id"
    }
}

object TermuxBridge {
    const val PERMISSION_RUN_COMMAND = "com.termux.permission.RUN_COMMAND"

    suspend fun runCommand(
        context: Context,
        executablePath: String,
        args: Array<String>,
        workingDir: String,
        background: Boolean,
        waitForResult: Boolean,
        timeoutMs: Long = 30_000L
    ): TermuxCommandResult {
        val execId = TermuxResultBus.nextId()
        val deferred = if (waitForResult) TermuxResultBus.register(execId) else null

        val intent = Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", executablePath)
            if (args.isNotEmpty()) putExtra("com.termux.RUN_COMMAND_ARGUMENTS", args)
            if (workingDir.isNotBlank()) putExtra("com.termux.RUN_COMMAND_WORKDIR", workingDir)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", background)
            if (waitForResult) {
                val callbackIntent = Intent(context, TermuxResultReceiver::class.java).apply {
                    putExtra(TermuxResultReceiver.EXTRA_EXEC_ID, execId)
                }
                val pi = PendingIntent.getBroadcast(
                    context,
                    execId,
                    callbackIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                )
                putExtra("com.termux.RUN_COMMAND_PENDING_INTENT", pi)
            }
        }

        try {
            runCatching { context.startForegroundService(intent) }
                .recoverCatching { context.startService(intent) }
                .getOrThrow()
        } catch (e: Throwable) {
            TermuxResultBus.cancel(execId)
            throw e
        }

        if (!waitForResult || deferred == null) {
            return TermuxCommandResult(
                stdout = "Termux dispatched: $executablePath ${args.joinToString(" ")}".trim(),
                stderr = "",
                exitCode = 0
            )
        }

        val res = withTimeoutOrNull(timeoutMs) { deferred.await() }
        if (res == null) {
            TermuxResultBus.cancel(execId)
            return TermuxCommandResult(
                stdout = "",
                stderr = "Timed out waiting for Termux output (${timeoutMs / 1000}s). Ensure allow-external-apps=true and RUN_COMMAND permission is granted.",
                exitCode = -1
            )
        }
        return res
    }
}
