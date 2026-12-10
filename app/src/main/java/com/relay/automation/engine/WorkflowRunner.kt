package com.relay.automation.engine

import android.content.Context
import com.relay.automation.data.RelayRepository
import com.relay.automation.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray

data class DebugStepSnapshot(
    val stepNumber: Int,
    val blockLabel: String,
    val blockPhase: Int,
    val status: String, // READY, COMPLETED, FAILED, STOPPED
    val prevValue: String,
    val localVars: Map<String, String>,
    val globalVars: Map<String, String>,
    val traces: List<BlockTrace>,
    val error: String? = null
)

class WorkflowRunner(
    private val context: Context,
    private val repository: RelayRepository,
    private val promptBus: InteractivePromptBus
) {
    private val executor = ActionExecutors(context, repository, promptBus)

    private fun extractRepeatItems(block: ActionBlock.RepeatEach, execCtx: ExecutionContext): List<String> {
        if (block.inputExpr.trim() == "@prev" && execCtx.lastOutput is TypedValue.ListVal) {
            return (execCtx.lastOutput as TypedValue.ListVal).items
        }
        val raw = ExpressionResolver.resolve(block.inputExpr, execCtx)
        val trimmed = raw.trim()
        if (trimmed.startsWith("[")) {
            val parsed = runCatching {
                Json.parseToJsonElement(trimmed).jsonArray.map { el ->
                    if (el is JsonPrimitive) el.content else el.toString()
                }
            }.getOrNull()
            if (parsed != null) return parsed
        }
        val delim = block.delimiter.replace("\\n", "\n").ifEmpty { "\n" }
        return raw.split(delim).filter { it.isNotEmpty() }
    }

    companion object {
        internal fun isPrivilegedBlock(block: ActionBlock): Boolean = when (block) {
            is ActionBlock.ShizukuShell,
            is ActionBlock.ShizukuToggleRadio,
            is ActionBlock.RootShell,
            is ActionBlock.TermuxCommand,
            is ActionBlock.UiTap,
            is ActionBlock.UiSwipe,
            is ActionBlock.SendIntent,
            is ActionBlock.RunTaskerTask,
            is ActionBlock.MacroDroidTrigger,
            is ActionBlock.TaskerPlugin,
            is ActionBlock.OpenUrl,
            is ActionBlock.FileOperation,
            is ActionBlock.GetLocation,
            is ActionBlock.CalendarAction,
            is ActionBlock.ContactsAction,
            is ActionBlock.ClipboardAction,
            is ActionBlock.SetPowerSaving,
            is ActionBlock.SetDarkTheme,
            is ActionBlock.SetChargingMode,
            is ActionBlock.SetCustomSetting,
            is ActionBlock.FreezeApps,
            is ActionBlock.SetKeyboard,
            is ActionBlock.LaunchActivity,
            is ActionBlock.SystemQuickAction -> true
            else -> false
        }
    }

    fun hasInteractiveBlock(blocks: List<ActionBlock>): Boolean = blocks.any { b ->
        when (b) {
            is ActionBlock.AskInput, is ActionBlock.ChooseMenu, is ActionBlock.QuickLook -> true
            is ActionBlock.IfBranch -> hasInteractiveBlock(b.thenBlocks) || hasInteractiveBlock(b.elseBlocks)
            is ActionBlock.RepeatCount -> hasInteractiveBlock(b.body)
            is ActionBlock.RepeatEach -> hasInteractiveBlock(b.body)
            else -> false
        }
    }

    suspend fun run(
        workflow: Workflow,
        triggerSource: String,
        initialInput: TypedValue = TypedValue.Empty,
        isExitRun: Boolean = false,
        isUntrustedExternal: Boolean = false
    ): ExecutionLog = runInternal(workflow, triggerSource, initialInput, isExitRun, isUntrustedExternal, depth = 0).first

    private suspend fun runInternal(
        workflow: Workflow,
        triggerSource: String,
        initialInput: TypedValue,
        isExitRun: Boolean,
        isUntrustedExternal: Boolean,
        depth: Int
    ): Pair<ExecutionLog, TypedValue> = withContext(Dispatchers.IO) {
        val execCtx = ExecutionContext(
            appContext = context.applicationContext,
            initialInput = initialInput,
            globalVars = repository.getGlobalVariablesMap().toMutableMap(),
            isUntrustedExternal = isUntrustedExternal,
            allowExternalPrivileged = workflow.allowExternalTrigger
        )

        if (!isExitRun && !ConstraintEvaluator.evaluateAll(workflow.constraints, workflow.constraintMode, execCtx)) {
            val skipped = ExecutionLog(
                workflowId = workflow.id,
                workflowName = workflow.name,
                triggerSource = triggerSource,
                success = true,
                summary = "Skipped: constraints not met"
            )
            if (depth == 0) repository.recordLog(skipped)
            return@withContext skipped to TypedValue.Empty
        }

        val blocks = if (isExitRun) workflow.exitActions else workflow.actions
        val traces = mutableListOf<BlockTrace>()
        var stopped = false
        var failedError: String? = null

        suspend fun runBlockList(list: List<ActionBlock>) {
            for (block in list) {
                if (stopped || failedError != null) break
                val start = System.currentTimeMillis()
                try {
                    when (block) {
                        is ActionBlock.StopWorkflow -> {
                            stopped = true
                            traces.add(BlockTrace(block.id, block.label, true, "Stopped", 0))
                        }
                        is ActionBlock.WaitDelay -> {
                            delay(block.durationMs.coerceIn(0L, 300_000L))
                            traces.add(BlockTrace(block.id, block.label, true, "Waited ${block.durationMs}ms", System.currentTimeMillis() - start))
                        }
                        is ActionBlock.IfBranch -> {
                            val left = ExpressionResolver.resolve(block.leftExpr, execCtx)
                            val right = ExpressionResolver.resolve(block.rightExpr, execCtx)
                            val matched = ExpressionResolver.compare(left, block.operator, right)
                            traces.add(BlockTrace(block.id, block.label, true, if (matched) "TRUE branch" else "FALSE branch", System.currentTimeMillis() - start))
                            runBlockList(if (matched) block.thenBlocks else block.elseBlocks)
                        }
                        is ActionBlock.RepeatCount -> {
                            val count = ExpressionResolver.resolve(block.countExpr, execCtx).toIntOrNull()?.coerceIn(0, 50) ?: 1
                            traces.add(BlockTrace(block.id, block.label, true, "Loop x$count", System.currentTimeMillis() - start))
                            repeat(count) { idx ->
                                if (!stopped && failedError == null) {
                                    execCtx.localVars["repeat_index"] = (idx + 1).toString()
                                    runBlockList(block.body)
                                }
                            }
                        }
                        is ActionBlock.RepeatEach -> {
                            val items = extractRepeatItems(block, execCtx).take(100)
                            traces.add(BlockTrace(block.id, block.label, true, "For-each ${items.size} item(s)", System.currentTimeMillis() - start))
                            val collected = mutableListOf<String>()
                            items.forEachIndexed { idx, item ->
                                if (!stopped && failedError == null) {
                                    execCtx.localVars["repeat_index"] = (idx + 1).toString()
                                    execCtx.localVars["repeat_item"] = item
                                    execCtx.lastOutput = TypedValue.Text(item)
                                    runBlockList(block.body)
                                    collected.add(execCtx.lastOutput.asString())
                                }
                            }
                            if (collected.isNotEmpty()) {
                                val out = TypedValue.ListVal(collected)
                                execCtx.blockOutputs[block.id] = out
                                execCtx.lastOutput = out
                            }
                        }
                        is ActionBlock.RunWorkflow -> {
                            if (depth >= 5) throw IllegalStateException("Max sub-workflow depth (5) exceeded")
                            val target = repository.getWorkflow(block.workflowId)
                                ?: repository.workflows.value.firstOrNull { it.name.equals(block.workflowName, ignoreCase = true) }
                                ?: throw IllegalStateException("Sub-workflow not found: ${block.workflowName.ifBlank { block.workflowId }}")
                            val subInput = TypedValue.Text(ExpressionResolver.resolve(block.inputExpr, execCtx))
                            val (subLog, subOut) = runInternal(target, "Sub-workflow (${workflow.name})", subInput, isExitRun = false, isUntrustedExternal = isUntrustedExternal, depth = depth + 1)
                            if (!subLog.success) throw IllegalStateException("Sub-workflow '${target.name}' failed: ${subLog.summary}")
                            execCtx.blockOutputs[block.id] = subOut
                            if (subOut !is TypedValue.Empty) execCtx.lastOutput = subOut
                            traces.add(BlockTrace(block.id, block.label, true, subOut.asString().take(120), System.currentTimeMillis() - start))
                        }
                        else -> {
                            if (execCtx.isUntrustedExternal && !execCtx.allowExternalPrivileged && isPrivilegedBlock(block)) {
                                throw SecurityException("Blocked privileged action '${block.label}' from untrusted external trigger ($triggerSource)")
                            }
                            val out = executor.execute(block, execCtx)
                            execCtx.blockOutputs[block.id] = out
                            if (out !is TypedValue.Empty) {
                                execCtx.lastOutput = out
                            }
                            traces.add(
                                BlockTrace(
                                    blockId = block.id,
                                    blockLabel = block.label,
                                    success = true,
                                    outputPreview = out.asString().take(120),
                                    durationMs = System.currentTimeMillis() - start
                                )
                            )
                        }
                    }
                } catch (t: Throwable) {
                    failedError = t.message ?: t::class.java.simpleName
                    traces.add(
                        BlockTrace(
                            blockId = block.id,
                            blockLabel = block.label,
                            success = false,
                            outputPreview = "",
                            durationMs = System.currentTimeMillis() - start,
                            error = failedError
                        )
                    )
                }
            }
        }

        runBlockList(blocks)

        val log = ExecutionLog(
            workflowId = workflow.id,
            workflowName = workflow.name,
            triggerSource = triggerSource,
            success = failedError == null,
            summary = failedError?.let { "Failed: $it" }
                ?: "Completed ${traces.size} block(s) • Output: ${execCtx.lastOutput.asString().take(60)}",
            traces = traces
        )
        if (depth == 0) repository.recordLog(log)
        log to execCtx.lastOutput
    }

    suspend fun runDebug(
        workflow: Workflow,
        initialInput: TypedValue = TypedValue.Empty,
        onStep: suspend (DebugStepSnapshot) -> Boolean
    ): ExecutionLog = withContext(Dispatchers.IO) {
        val execCtx = ExecutionContext(
            appContext = context.applicationContext,
            initialInput = initialInput,
            globalVars = repository.getGlobalVariablesMap().toMutableMap()
        )
        val traces = mutableListOf<BlockTrace>()
        var stepCounter = 0
        var stopped = false
        var failedError: String? = null

        fun snapshot(blockLabel: String, phase: Int, status: String, err: String? = null) =
            DebugStepSnapshot(
                stepNumber = stepCounter,
                blockLabel = blockLabel,
                blockPhase = phase,
                status = status,
                prevValue = execCtx.lastOutput.asString(),
                localVars = execCtx.localVars.toMap(),
                globalVars = execCtx.globalVars.toMap(),
                traces = traces.toList(),
                error = err
            )

        suspend fun stepBlockList(list: List<ActionBlock>) {
            for (block in list) {
                if (stopped || failedError != null) break
                stepCounter++
                val shouldContinue = onStep(snapshot(block.label, block.phase, "READY"))
                if (!shouldContinue) {
                    stopped = true
                    break
                }
                val start = System.currentTimeMillis()
                try {
                    when (block) {
                        is ActionBlock.StopWorkflow -> {
                            stopped = true
                            traces.add(BlockTrace(block.id, block.label, true, "Stopped", 0))
                        }
                        is ActionBlock.WaitDelay -> {
                            delay(block.durationMs.coerceIn(0L, 300_000L))
                            traces.add(BlockTrace(block.id, block.label, true, "Waited ${block.durationMs}ms", System.currentTimeMillis() - start))
                        }
                        is ActionBlock.IfBranch -> {
                            val left = ExpressionResolver.resolve(block.leftExpr, execCtx)
                            val right = ExpressionResolver.resolve(block.rightExpr, execCtx)
                            val matched = ExpressionResolver.compare(left, block.operator, right)
                            traces.add(BlockTrace(block.id, block.label, true, if (matched) "TRUE branch" else "FALSE branch", System.currentTimeMillis() - start))
                            stepBlockList(if (matched) block.thenBlocks else block.elseBlocks)
                        }
                        is ActionBlock.RepeatCount -> {
                            val count = ExpressionResolver.resolve(block.countExpr, execCtx).toIntOrNull()?.coerceIn(0, 50) ?: 1
                            traces.add(BlockTrace(block.id, block.label, true, "Loop x$count", System.currentTimeMillis() - start))
                            repeat(count) { idx ->
                                if (!stopped && failedError == null) {
                                    execCtx.localVars["repeat_index"] = (idx + 1).toString()
                                    stepBlockList(block.body)
                                }
                            }
                        }
                        is ActionBlock.RepeatEach -> {
                            val items = extractRepeatItems(block, execCtx).take(100)
                            traces.add(BlockTrace(block.id, block.label, true, "For-each ${items.size} item(s)", System.currentTimeMillis() - start))
                            val collected = mutableListOf<String>()
                            items.forEachIndexed { idx, item ->
                                if (!stopped && failedError == null) {
                                    execCtx.localVars["repeat_index"] = (idx + 1).toString()
                                    execCtx.localVars["repeat_item"] = item
                                    execCtx.lastOutput = TypedValue.Text(item)
                                    stepBlockList(block.body)
                                    collected.add(execCtx.lastOutput.asString())
                                }
                            }
                            if (collected.isNotEmpty()) {
                                val out = TypedValue.ListVal(collected)
                                execCtx.blockOutputs[block.id] = out
                                execCtx.lastOutput = out
                            }
                        }
                        is ActionBlock.RunWorkflow -> {
                            val target = repository.getWorkflow(block.workflowId)
                                ?: repository.workflows.value.firstOrNull { it.name.equals(block.workflowName, ignoreCase = true) }
                                ?: throw IllegalStateException("Sub-workflow not found: ${block.workflowName.ifBlank { block.workflowId }}")
                            val subInput = TypedValue.Text(ExpressionResolver.resolve(block.inputExpr, execCtx))
                            val (subLog, subOut) = runInternal(target, "Debug Sub-workflow (${workflow.name})", subInput, isExitRun = false, isUntrustedExternal = false, depth = 1)
                            if (!subLog.success) throw IllegalStateException("Sub-workflow '${target.name}' failed: ${subLog.summary}")
                            execCtx.blockOutputs[block.id] = subOut
                            if (subOut !is TypedValue.Empty) execCtx.lastOutput = subOut
                            traces.add(BlockTrace(block.id, block.label, true, subOut.asString().take(120), System.currentTimeMillis() - start))
                        }
                        else -> {
                            val out = executor.execute(block, execCtx)
                            execCtx.blockOutputs[block.id] = out
                            if (out !is TypedValue.Empty) {
                                execCtx.lastOutput = out
                            }
                            traces.add(
                                BlockTrace(
                                    blockId = block.id,
                                    blockLabel = block.label,
                                    success = true,
                                    outputPreview = out.asString().take(120),
                                    durationMs = System.currentTimeMillis() - start
                                )
                            )
                        }
                    }
                } catch (t: Throwable) {
                    failedError = t.message ?: t::class.java.simpleName
                    traces.add(
                        BlockTrace(
                            blockId = block.id,
                            blockLabel = block.label,
                            success = false,
                            outputPreview = "",
                            durationMs = System.currentTimeMillis() - start,
                            error = failedError
                        )
                    )
                }
            }
        }

        stepBlockList(workflow.actions)

        val finalStatus = when {
            failedError != null -> "FAILED"
            stopped -> "STOPPED"
            else -> "COMPLETED"
        }
        onStep(snapshot("Debug Session $finalStatus", 0, finalStatus, failedError))

        val log = ExecutionLog(
            workflowId = workflow.id,
            workflowName = workflow.name,
            triggerSource = "Step Debugger",
            success = failedError == null,
            summary = failedError?.let { "Debug Failed: $it" }
                ?: "Debug $finalStatus (${traces.size} step(s)) • Output: ${execCtx.lastOutput.asString().take(60)}",
            traces = traces
        )
        repository.recordLog(log)
        log
    }
}
