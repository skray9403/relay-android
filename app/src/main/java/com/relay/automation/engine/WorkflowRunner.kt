package com.relay.automation.engine

import android.content.Context
import com.relay.automation.data.RelayRepository
import com.relay.automation.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

class WorkflowRunner(
    private val context: Context,
    private val repository: RelayRepository,
    private val promptBus: InteractivePromptBus
) {
    private val executor = ActionExecutors(context, repository, promptBus)

    suspend fun run(
        workflow: Workflow,
        triggerSource: String,
        initialInput: TypedValue = TypedValue.Empty,
        isExitRun: Boolean = false
    ): ExecutionLog = withContext(Dispatchers.IO) {
        val execCtx = ExecutionContext(
            appContext = context.applicationContext,
            initialInput = initialInput,
            globalVars = repository.getGlobalVariablesMap().toMutableMap()
        )

        if (!isExitRun && !ConstraintEvaluator.evaluateAll(workflow.constraints, workflow.constraintMode, execCtx)) {
            val skipped = ExecutionLog(
                workflowId = workflow.id,
                workflowName = workflow.name,
                triggerSource = triggerSource,
                success = true,
                summary = "Skipped: constraints not met"
            )
            repository.recordLog(skipped)
            return@withContext skipped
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
                                execCtx.localVars["repeat_index"] = (idx + 1).toString()
                                runBlockList(block.body)
                            }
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
        repository.recordLog(log)
        log
    }
}
