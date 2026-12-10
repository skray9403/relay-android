package com.relay.automation.backend

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.relay.automation.data.SecretVault
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.security.SecureRandom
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
    private val rng = SecureRandom()
    private val pending = ConcurrentHashMap<Int, Pair<String, CompletableDeferred<TermuxCommandResult>>>()

    fun nextId(): Int = seq.incrementAndGet()

    fun nextNonce(): String {
        val bytes = ByteArray(16).also { rng.nextBytes(it) }
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun register(execId: Int, nonce: String): CompletableDeferred<TermuxCommandResult> {
        val d = CompletableDeferred<TermuxCommandResult>()
        pending[execId] = nonce to d
        return d
    }

    fun complete(execId: Int, nonce: String, result: TermuxCommandResult) {
        val entry = pending[execId] ?: return
        if (!SecretVault.constantTimeEquals(entry.first, nonce)) return // Reject spoofed/mismatched callback
        if (pending.remove(execId, entry)) {
            entry.second.complete(result)
        }
    }

    fun cancel(execId: Int) {
        pending.remove(execId)?.second?.cancel()
    }
}

class TermuxResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val execId = intent.getIntExtra(EXTRA_EXEC_ID, -1)
        val nonce = intent.getStringExtra(EXTRA_NONCE).orEmpty()
        if (execId == -1 || nonce.isBlank()) return
        val resultBundle = intent.getBundleExtra("result")
        val stdout = resultBundle?.getString("stdout").orEmpty()
        val stderr = resultBundle?.getString("stderr").orEmpty()
        val exitCode = resultBundle?.getInt("exitCode", -1) ?: -1
        val err = resultBundle?.getInt("err", 0) ?: 0
        val errMsg = resultBundle?.getString("errmsg").orEmpty()
        TermuxResultBus.complete(
            execId,
            nonce,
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
        const val EXTRA_NONCE = "relay_termux_nonce"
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
        val nonce = TermuxResultBus.nextNonce()
        val deferred = if (waitForResult) TermuxResultBus.register(execId, nonce) else null

        val intent = Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", executablePath)
            if (args.isNotEmpty()) putExtra("com.termux.RUN_COMMAND_ARGUMENTS", args)
            if (workingDir.isNotBlank()) putExtra("com.termux.RUN_COMMAND_WORKDIR", workingDir)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", background)
            if (waitForResult) {
                val callbackIntent = Intent(context, TermuxResultReceiver::class.java).apply {
                    putExtra(TermuxResultReceiver.EXTRA_EXEC_ID, execId)
                    putExtra(TermuxResultReceiver.EXTRA_NONCE, nonce)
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
