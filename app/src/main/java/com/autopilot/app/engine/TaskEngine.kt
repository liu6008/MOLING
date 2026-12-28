package com.autopilot.app.engine

import com.autopilot.app.data.RunRecord
import com.autopilot.app.data.Store
import com.autopilot.app.data.TaskDef
import com.autopilot.app.data.TaskStep
import com.autopilot.app.data.ToolResult
import com.autopilot.app.tools.ToolContext
import com.autopilot.app.tools.ToolRegistry
import com.autopilot.app.tools.optStr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

data class FloatState(
    var running: Boolean = false,
    var taskName: String = "",
    var stepName: String = "",
    var status: String = "ready",
    var progress: Float = 0f,
    var modelName: String = "",
    var promptName: String = "",
    var log: String = ""
)

object FloatHub {
    @Volatile var state = FloatState()
    @Volatile var listener: ((FloatState) -> Unit)? = null
    fun update(block: (FloatState) -> Unit) {
        block(state)
        listener?.invoke(state)
    }
    fun clear() {
        state = FloatState()
        listener?.invoke(state)
    }
}

object TaskEngine {
    @Volatile var running = false
    @Volatile private var paused = false
    @Volatile private var cancelRequested = false
    @Volatile private var job: Job? = null
    @Volatile var onTaskEnd: ((Boolean, String) -> Unit)? = null

    val isPaused get() = paused

    fun run(scope: CoroutineScope, task: TaskDef, modelId: String? = null, startVars: Map<String, String> = emptyMap()) {
        if (running) {
            FloatHub.update { it.stepName = "已有任务在运行，请先停止再运行新任务" }
            return
        }
        running = true; paused = false; cancelRequested = false
        FloatHub.update {
            it.running = true; it.taskName = task.name; it.status = "running"
            it.stepName = "准备中"; it.progress = 0f; it.log = ""
        }
        val vars = HashMap<String, String>(startVars)
        val logBuf = StringBuilder()
        val ctx = ToolContext(scope.context0, vars, { msg ->
            logBuf.append(msg).append("\n")
            FloatHub.update { it.log = msg }
        }, modelId)

        job = scope.launch(Dispatchers.IO) {
            val t0 = System.currentTimeMillis()
            var success = false
            var failMsg = ""
            try {
                success = runSteps(task.steps, ctx, task.name, progressBase = 0f, progressSpan = 1f)
                if (cancelRequested) { success = false; failMsg = "已手动停止" }
            } catch (e: Exception) {
                success = false
                failMsg = e.message ?: "未知错误"
            }
            val dur = System.currentTimeMillis() - t0
            running = false
            if (!success && failMsg.isNotEmpty()) {
                ctx.log("❌ 任务失败: $failMsg")
                FloatHub.update { it.status = "fail"; it.stepName = "失败: $failMsg" }
            } else if (success) {
                FloatHub.update { it.status = "success"; it.stepName = "任务完成" }
            }
            val rec = RunRecord(taskName = task.name, success = success, log = logBuf.toString(), durationMs = dur)
            Store.addHistory(rec)
            Store.recordStats(success)
            onTaskEnd?.invoke(success, failMsg)
        }
    }

    private suspend fun runSteps(
        steps: List<TaskStep>, ctx: ToolContext, taskName: String,
        progressBase: Float, progressSpan: Float, depth: Int = 0
    ): Boolean {
        if (depth > 20) { ctx.log("嵌套过深，终止"); return false }
        if (steps.isEmpty()) return true
        val n = steps.size
        for ((i, step) in steps.withIndex()) {
            if (cancelRequested) return false
            while (paused && !cancelRequested) delay(200)
            if (cancelRequested) return false

            val p0 = progressBase + progressSpan * i / n
            val p1 = progressBase + progressSpan * (i + 1) / n
            FloatHub.update {
                it.stepName = step.name.ifEmpty { step.type }; it.status = "running"
                it.progress = p0
            }
            ctx.log("▶ [${step.name.ifEmpty { step.type }}]")

            val ok = when (step.type) {
                "logic.if" -> runIf(step, ctx, p0, p1, depth)
                "logic.loop" -> runLoop(step, ctx, p0, p1, depth)
                else -> runToolStep(step, ctx, p0, p1)
            }
            if (!ok) return false
            FloatHub.update { it.progress = p1 }
        }
        return true
    }

    private suspend fun runIf(step: TaskStep, ctx: ToolContext, p0: Float, p1: Float, depth: Int): Boolean {
        val cond = ctx.substitute(step.params.optStr("condition", "false"))
        val thenSteps = step.children
        val elseSteps = step.elseChildren
        val result = evaluateCondition(cond)
        ctx.log(if (result) "✔ 条件成立: $cond" else "✘ 条件不成立: $cond")
        return if (result) {
            runSteps(thenSteps, ctx, "", p0, p1, depth + 1)
        } else {
            runSteps(elseSteps, ctx, "", p0, p1, depth + 1)
        }
    }

    private suspend fun runLoop(step: TaskStep, ctx: ToolContext, p0: Float, p1: Float, depth: Int): Boolean {
        val body = step.children
        if (body.isEmpty()) return true
        val countStr = ctx.substitute(step.params.optStr("count", "1"))
        val count = countStr.trim().toIntOrNull() ?: 1
        val maxCount = count.coerceIn(0, 10000)
        ctx.log("↻ 循环 $maxCount 次")
        for (j in 0 until maxCount) {
            if (cancelRequested) return false
            while (paused && !cancelRequested) delay(200)
            ctx.log("↻ 第 ${j + 1} 次")
            val span = (p1 - p0) / maxCount
            if (!runSteps(body, ctx, "", p0 + span * j, p0 + span * (j + 1), depth + 1)) return false
        }
        return true
    }

    private suspend fun runToolStep(step: TaskStep, ctx: ToolContext, p0: Float, p1: Float): Boolean {
        val tool = ToolRegistry.get(step.type)
        if (tool == null) { ctx.log("未知工具: ${step.type}"); return false }
        val promptName = step.params.optStr("_promptName", "")
        FloatHub.update { it.promptName = promptName }

        ctx.getModel()?.let { m -> FloatHub.update { it.modelName = m.name } }

        val timeoutMs = (ctx.substitute(step.params.optStr("_timeout", "60")).toLongOrNull() ?: 60L) * 1000
        val result: ToolResult? = withTimeoutOrNull(timeoutMs) {
            try {
                tool.run(ctx, step.params)
            } catch (e: Exception) {
                ToolResult.fail(e.message ?: "工具异常")
            }
        }
        if (result == null) {
            ctx.log("❌ 步骤超时（${timeoutMs / 1000}s）")
            return false
        }
        ctx.log(if (result.success) "✔ ${result.output.take(500)}" else "✘ ${result.error.take(500)}")
        if (!result.success) return false

        ctx.setVar("last_output", result.output)
        ctx.setVar("last_step", step.name.ifEmpty { step.type })
        result.outVars.forEach { (k, v) -> ctx.setVar(k, v) }
        return true
    }

    fun evaluateCondition(cond: String): Boolean = evaluateCondition(cond.trim(), 0)

    private fun evaluateCondition(c: String, depth: Int): Boolean {
        if (depth > 32) return false
        if (c.equals("true", true)) return true
        if (c.equals("false", true)) return false

        if (c.contains(" or ", true)) {
            return c.split(Regex(" or ", RegexOption.IGNORE_CASE)).any { evaluateCondition(it, depth + 1) }
        }
        if (c.contains(" and ", true)) {
            return c.split(Regex(" and ", RegexOption.IGNORE_CASE)).all { evaluateCondition(it, depth + 1) }
        }
        if (c.startsWith("not ", true)) return !evaluateCondition(c.substring(4), depth + 1)

        val ops = listOf(">=", "<=", "!=", "==", ">", "<", " contains ")
        for (op in ops) {
            val idx = indexOfOp(c, op)
            if (idx >= 0) {
                val a = c.substring(0, idx).trim().trim('"', '\'')
                val b = c.substring(idx + op.length).trim().trim('"', '\'')
                return when (op.trim()) {
                    ">=" -> num(a) >= num(b)
                    "<=" -> num(a) <= num(b)
                    "!=" -> a != b
                    "==" -> a == b
                    ">" -> num(a) > num(b)
                    "<" -> num(a) < num(b)
                    "contains" -> a.contains(b, true)
                    else -> false
                }
            }
        }
        return c.equals("true", true)
    }

    private fun indexOfOp(s: String, op: String): Int {
        if (op == " contains ") return s.indexOf(op)
        return s.indexOf(op)
    }

    private fun num(s: String): Double = s.toDoubleOrNull() ?: 0.0

    fun pause() { if (running) { paused = true; FloatHub.update { it.status = "paused"; it.stepName = "已暂停" } } }
    fun resume() { if (running) { paused = false; FloatHub.update { it.status = "running" } } }
    fun stop() {
        cancelRequested = true
        if (running) { paused = false }
    }
    fun cancelJob() {
        cancelRequested = true
        paused = false
        job?.cancel()
        job = null
        running = false
        try {
            FloatHub.update {
                it.running = false
                it.status = "stopped"
                it.stepName = "已彻底终止"
            }
        } catch (_: Exception) {}
    }
}

val CoroutineScope.context0: android.content.Context
    get() = com.autopilot.app.App.instance
