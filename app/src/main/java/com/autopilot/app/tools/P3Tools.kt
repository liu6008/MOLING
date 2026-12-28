package com.autopilot.app.tools

import android.content.Context
import com.autopilot.app.agent.AgentRuntime
import com.autopilot.app.data.AgentRecord
import com.autopilot.app.data.AgentRepo
import com.autopilot.app.data.ChatStore
import com.autopilot.app.data.Store
import com.autopilot.app.data.ToolResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * P3 工具：workflow.run
 * 手机端受控的多子代理工作流：JSON 步骤 + 依赖调度，最多 8 步 / 4 并发 / 280 秒。
 * 不执行任意 JavaScript，避免低内存设备上的死循环与不可控费用。
 */
object P3Tools {

    private const val MAX_STEPS = 8
    private const val MAX_PARALLEL = 4
    private const val MAX_TIMEOUT_SEC = 280
    private const val TERMINAL = "DONE,FAILED,STOPPED,PAUSED"

    fun registerAll() {
        registerWorkflowRun()
    }

    private data class StepDef(
        val id: String,
        val name: String,
        val task: String,
        val dependsOn: List<String>,
        val useResults: List<String>,
        val model: String?,
        val maxRounds: Int?,
        val tools: List<String>?
    )

    private data class StepRun(val agent: AgentRecord)

    private data class StepOutcome(
        val status: String,
        val agentId: String = "",
        val agentName: String = "",
        val sessionId: String = "",
        val reply: String = "",
        val error: String = "",
        val rounds: Int = 0,
        val maxRounds: Int = 0
    )

    private fun optInt(p: JSONObject, key: String): Int? {
        if (!p.has(key) || p.isNull(key)) return null
        val raw = p.opt(key)?.toString()?.trim() ?: return null
        return raw.toIntOrNull() ?: raw.toDoubleOrNull()?.toInt()
    }

    private fun stringList(v: Any?): List<String> = when (v) {
        is JSONArray -> (0 until v.length()).mapNotNull { i ->
            v.opt(i)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        }.distinct()
        is String -> v.split(",", "，").map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        else -> emptyList()
    }

    private fun parseSteps(raw: String): List<StepDef> {
        val text = raw.trim().trimStart('\uFEFF')
        if (text.isEmpty()) throw IllegalArgumentException("E_WORKFLOW_ARGS：steps 不能为空")
        val arr: JSONArray = try {
            if (text.startsWith("[")) {
                JSONArray(text)
            } else {
                val obj = JSONObject(text)
                obj.optJSONArray("steps") ?: throw IllegalArgumentException("E_WORKFLOW_ARGS：JSON 对象中缺少 steps 数组")
            }
        } catch (e: Exception) {
            if (e.message?.startsWith("E_WORKFLOW_") == true) throw IllegalArgumentException(e.message)
            throw IllegalArgumentException("E_WORKFLOW_JSON：steps 不是合法 JSON：${e.message}")
        }
        if (arr.length() !in 1..MAX_STEPS) {
            throw IllegalArgumentException("E_WORKFLOW_LIMIT：steps 数量需在 1~$MAX_STEPS 之间（收到 ${arr.length()}）")
        }
        val out = ArrayList<StepDef>()
        val ids = LinkedHashSet<String>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: throw IllegalArgumentException("E_WORKFLOW_ARGS：第 ${i + 1} 步不是 JSON 对象")
            val id = o.optString("id").trim()
            if (!id.matches(Regex("[A-Za-z0-9_-]{1,24}"))) {
                throw IllegalArgumentException("E_WORKFLOW_ARGS：第 ${i + 1} 步 id 非法（仅允许字母/数字/_/-，最长 24）：$id")
            }
            if (!ids.add(id)) throw IllegalArgumentException("E_WORKFLOW_ARGS：步骤 id 重复：$id")
            val task = o.optString("task").trim()
            if (task.isEmpty()) throw IllegalArgumentException("E_WORKFLOW_ARGS：步骤 $id 缺少 task")
            if (task.length > 6000) throw IllegalArgumentException("E_WORKFLOW_ARGS：步骤 $id 的 task 过长（上限 6000 字符）")
            val deps = stringList(o.opt("depends_on"))
            if (deps.contains(id)) throw IllegalArgumentException("E_WORKFLOW_DEP：步骤 $id 不能依赖自己")
            val uses = stringList(o.opt("use_results"))
            val stepRounds = (o.opt("max_rounds")?.toString()?.trim()?.toIntOrNull())?.coerceIn(1, 20)
            val tools = if (o.has("tools")) stringList(o.opt("tools")).takeIf { it.isNotEmpty() } else null
            out.add(StepDef(
                id = id,
                name = o.optString("name").trim(),
                task = task,
                dependsOn = deps,
                useResults = uses,
                model = o.optString("model").trim().takeIf { it.isNotEmpty() },
                maxRounds = stepRounds,
                tools = tools
            ))
        }
        // 依赖合法性
        for (s in out) {
            for (d in s.dependsOn) {
                if (!ids.contains(d)) throw IllegalArgumentException("E_WORKFLOW_DEP：步骤 ${s.id} 依赖了不存在的步骤 $d")
            }
            if (s.useResults.isNotEmpty()) {
                for (u in s.useResults) {
                    if (!s.dependsOn.contains(u)) {
                        throw IllegalArgumentException("E_WORKFLOW_DEP：步骤 ${s.id} 的 use_results 含有 $u，但它不在 depends_on 中")
                    }
                }
            }
        }
        // 环检测（Kahn）
        val indeg = out.associate { it.id to it.dependsOn.size }.toMutableMap()
        val dependents = out.associate { it.id to ArrayList<String>() }.toMutableMap()
        for (s in out) for (d in s.dependsOn) dependents[d]?.add(s.id)
        val q = ArrayDeque<String>()
        for (s in out) if ((indeg[s.id] ?: 0) == 0) q.add(s.id)
        var visited = 0
        while (q.isNotEmpty()) {
            val cur = q.removeFirst()
            visited++
            for (n in dependents[cur].orEmpty()) {
                val nv = (indeg[n] ?: 0) - 1
                indeg[n] = nv
                if (nv == 0) q.add(n)
            }
        }
        if (visited != out.size) {
            val cyc = out.filter { (indeg[it.id] ?: 0) > 0 }.joinToString("、") { it.id }
            throw IllegalArgumentException("E_WORKFLOW_CYCLE：步骤依赖存在循环：$cyc")
        }
        return out
    }

    private fun uniqueAgentName(ctx: Context, desiredRaw: String, fallback: String): String {
        val desired = desiredRaw.trim().ifBlank { fallback }.take(20)
        var candidate = desired
        var n = 2
        while (AgentRepo.findByName(ctx, candidate) != null) {
            val suffix = "_$n"
            candidate = desired.take(maxOf(1, 20 - suffix.length)) + suffix
            n++
            if (n > 99) break
        }
        return candidate
    }

    private fun buildStepPrompt(step: StepDef, outcomes: Map<String, StepOutcome>): String {
        val refs = if (step.useResults.isNotEmpty()) step.useResults else step.dependsOn
        if (refs.isEmpty()) return step.task
        val sb = StringBuilder(step.task)
        sb.append("\n\n【上游步骤结果】")
        var budget = 16000
        for (rid in refs) {
            val out = outcomes[rid] ?: continue
            val header = "\n\n### $rid" + (if (out.agentName.isNotBlank()) "（${out.agentName}）" else "") + "\n"
            sb.append(header)
            val reply = out.reply.trim()
            if (reply.isEmpty()) {
                sb.append("（该步骤没有返回文本结果）")
            } else {
                val take = minOf(5000, budget)
                if (take > 0) {
                    sb.append(reply.take(take))
                    if (reply.length > take) sb.append("\n…（上游结果过长已截断）")
                    budget -= take
                }
            }
            if (budget <= 0) break
        }
        sb.append("\n\n请基于以上上游结果完成本步骤，直接输出最终结果，不要复述任务说明。")
        return sb.toString()
    }

    private fun collectReply(ctx: Context, sessionId: String): String {
        val msgs = ChatStore.load(ctx, sessionId)?.messages ?: return ""
        val finalAssistant = msgs.lastOrNull {
            it.role == "assistant" && it.toolCalls.isEmpty() && it.content.isNotBlank()
        }
        if (finalAssistant != null) return finalAssistant.content
        return msgs.lastOrNull { it.role == "assistant" && it.content.isNotBlank() }?.content.orEmpty()
    }

    private fun registerWorkflowRun() {
        ToolRegistry.register(object : Tool {
            override val id = "workflow.run"
            override val name = "运行子代理工作流"
            override val category = "智能体"
            override val desc = "用 JSON 步骤编排多个子代理，按依赖关系并行执行并汇总结果（手机端受控模式：最多 8 步、4 并发、280 秒，不执行任意 JS）。" +
                "steps 为 JSON 数组或 {\"steps\":[...]}；每步字段：id（必填，字母/数字/_/-）、task（必填），可选 name、depends_on（上游 id 数组）、use_results（只取指定上游结果，须属于 depends_on）、model、max_rounds、tools。" +
                "未写 use_results 时自动注入全部 depends_on 的上游结果；某步失败会跳过其下游并在结果中标注。"
            override val params = listOf(
                ToolParam("steps", "工作流步骤 JSON", ParamType.TEXTAREA,
                    "[{\"id\":\"research\",\"task\":\"调研……\"},{\"id\":\"write\",\"task\":\"写总结\",\"depends_on\":[\"research\"]}]",
                    required = true),
                ToolParam("name", "工作流名称", ParamType.TEXT, "可选，用于步骤代理命名", required = false),
                ToolParam("max_parallel", "最大并行数", ParamType.NUMBER, "默认 2，范围 1~4", required = false),
                ToolParam("max_rounds", "每步最大回合", ParamType.NUMBER, "默认 6，范围 1~20", required = false),
                ToolParam("timeout_sec", "整体超时秒数", ParamType.NUMBER, "默认 240，范围 30~280", required = false),
                ToolParam("model", "统一模型 id", ParamType.TEXT, "留空继承默认模型；步骤内 model 可覆盖", required = false),
                ToolParam("tools", "统一工具白名单", ParamType.TEXTAREA, "逗号分隔；留空=除 agent.* 外全部", required = false)
            )

            override suspend fun run(ctx: ToolContext, p: JSONObject): ToolResult = withContext(Dispatchers.IO) {
                try {
                    AgentRuntime.init(ctx.app)
                    ToolRegistry.init()
                    if (ctx.agentId != null) {
                        return@withContext ToolResult.fail("E_NO_NESTED_SPAWN：子代理不能运行子代理工作流（系统最多两层）")
                    }
                    val steps = try {
                        parseSteps(p.optStr("steps"))
                    } catch (e: IllegalArgumentException) {
                        return@withContext ToolResult.fail(e.message ?: "E_WORKFLOW_ARGS：步骤定义无效")
                    }
                    val wfName = ctx.substitute(p.optStr("name")).trim().ifBlank { "工作流" }
                    val maxParallel = (optInt(p, "max_parallel") ?: 2).coerceIn(1, MAX_PARALLEL)
                    val defaultRounds = (optInt(p, "max_rounds") ?: 6).coerceIn(1, 20)
                    val timeoutSec = (optInt(p, "timeout_sec") ?: 240).coerceIn(30, MAX_TIMEOUT_SEC)
                    val globalModel = p.optStr("model").trim().takeIf { it.isNotEmpty() }
                    if (globalModel != null && Store.getModel(globalModel) == null) {
                        return@withContext ToolResult.fail("E_MODEL_NOT_FOUND：模型 $globalModel 不存在")
                    }
                    val defaultModel = globalModel ?: Store.defaultModelId() ?: Store.getModels().firstOrNull()?.id
                    if (defaultModel == null) {
                        return@withContext ToolResult.fail("E_NO_MODEL：未配置任何模型，请先到「模型」页添加")
                    }
                    val globalTools = stringList(p.opt("tools")).takeIf { it.isNotEmpty() }

                    val startedAt = System.currentTimeMillis()
                    val deadline = startedAt + timeoutSec * 1000L
                    val originSession = ctx.sessionId?.takeIf { it.isNotBlank() } ?: ChatStore.activeId(ctx.app)
                    val runTag = System.currentTimeMillis().toString(36).takeLast(4)

                    val stepMap = steps.associateBy { it.id }
                    val pendingIds = LinkedHashSet(steps.map { it.id })
                    val running = LinkedHashMap<String, StepRun>()
                    val outcomes = LinkedHashMap<String, StepOutcome>()
                    var timedOut = false
                    val terminalSet = TERMINAL.split(",").toSet()

                    while (pendingIds.isNotEmpty() || running.isNotEmpty()) {
                        try {
                        if (System.currentTimeMillis() >= deadline) {
                            timedOut = true
                            for ((sid, run) in running.toList()) {
                                try { AgentRuntime.stop(ctx.app, run.agent.id) } catch (_: Exception) {}
                                outcomes[sid] = StepOutcome(
                                    status = "TIMEOUT", agentId = run.agent.id, agentName = run.agent.name,
                                    sessionId = run.agent.sessionId, reply = collectReply(ctx.app, run.agent.sessionId),
                                    error = "工作流整体超时（${timeoutSec}s），已停止该子代理"
                                )
                            }
                            running.clear()
                            for (sid in pendingIds) {
                                outcomes[sid] = StepOutcome(status = "SKIPPED", error = "工作流整体超时，未执行")
                            }
                            pendingIds.clear()
                            break
                        }

                        // 启动所有已就绪且未超过并发上限的步骤
                        while (running.size < maxParallel) {
                            val ready = pendingIds.firstOrNull { id ->
                                stepMap[id]?.dependsOn?.all { it in outcomes } == true
                            } ?: break
                            pendingIds.remove(ready)
                            val step = stepMap[ready]!!
                            val failedDeps = step.dependsOn.filter { outcomes[it]?.status != "DONE" }
                            if (failedDeps.isNotEmpty()) {
                                outcomes[step.id] = StepOutcome(
                                    status = "SKIPPED", error = "上游步骤未成功：${failedDeps.joinToString("、")}"
                                )
                                continue
                            }
                            try {
                                val prompt = buildStepPrompt(step, outcomes)
                                val base = (if (step.name.isNotEmpty()) step.name else "$wfName-$ready").take(20)
                                val agentName = uniqueAgentName(ctx.app, base, "wf$runTag-$ready")
                                val a = AgentRuntime.createAgent(
                                    ctx.app,
                                    agentName,
                                    step.model ?: globalModel,
                                    prompt,
                                    step.maxRounds ?: defaultRounds,
                                    step.tools ?: globalTools,
                                    parent = null,
                                    runNow = true,
                                    ownerSessionId = originSession
                                )
                                try { AgentRepo.addLink(ctx.app, originSession, a.sessionId, "WORKFLOW") } catch (_: Exception) {}
                                running[step.id] = StepRun(a)
                            } catch (e: Exception) {
                                outcomes[step.id] = StepOutcome(
                                    status = "FAILED", error = "创建或启动子代理失败：${e.message ?: e.javaClass.simpleName}"
                                )
                            }
                        }

                        if (running.isEmpty()) {
                            if (pendingIds.isNotEmpty() && pendingIds.none { id ->
                                    stepMap[id]?.dependsOn?.all { it in outcomes } == true
                                }) {
                                for (sid in pendingIds) {
                                    outcomes[sid] = StepOutcome(status = "FAILED", error = "依赖无法满足（可能为循环依赖）")
                                }
                                pendingIds.clear()
                                break
                            }
                            continue
                        }
                        delay(500)
                        val it = running.entries.iterator()
                        while (it.hasNext()) {
                            val (sid, run) = it.next()
                            val fresh = AgentRepo.findById(ctx.app, run.agent.id) ?: run.agent
                            if (fresh.status in terminalSet) {
                                val reply = collectReply(ctx.app, fresh.sessionId)
                                outcomes[sid] = StepOutcome(
                                    status = fresh.status,
                                    agentId = fresh.id,
                                    agentName = fresh.name,
                                    sessionId = fresh.sessionId,
                                    reply = reply,
                                    error = if (fresh.status == "DONE") "" else "子代理结束状态：${fresh.status}",
                                    rounds = fresh.usedRounds,
                                    maxRounds = fresh.maxRounds
                                )
                                it.remove()
                            }
                        }
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            for ((_, run) in running) {
                                try { AgentRuntime.stop(ctx.app, run.agent.id) } catch (_: Exception) {}
                            }
                            running.clear()
                            throw e
                        }
                    }

                    val elapsed = System.currentTimeMillis() - startedAt
                    val doneCount = outcomes.values.count { it.status == "DONE" }
                    val failedCount = outcomes.values.count { it.status != "DONE" }
                    val wfStatus = when {
                        timedOut -> "TIMEOUT"
                        doneCount == steps.size -> "COMPLETED"
                        doneCount == 0 -> "FAILED"
                        else -> "PARTIAL"
                    }

                    val stepOutArr = JSONArray()
                    for (s in steps) {
                        val o = outcomes[s.id] ?: StepOutcome(status = "SKIPPED", error = "未执行")
                        val item = JSONObject()
                            .put("id", s.id).put("name", s.name.ifBlank { s.id })
                            .put("status", o.status)
                            .put("depends_on", JSONArray(s.dependsOn))
                            .put("agent_id", o.agentId)
                            .put("agent_name", o.agentName)
                            .put("session_id", o.sessionId)
                            .put("rounds", o.rounds).put("max_rounds", o.maxRounds)
                            .put("reply", o.reply.take(4000))
                            .put("truncated", o.reply.length > 4000)
                        if (o.error.isNotBlank()) item.put("error", o.error)
                        stepOutArr.put(item)
                    }

                    val leafIds = steps.filter { s -> steps.none { it.dependsOn.contains(s.id) } }.map { it.id }
                    var finalText = leafIds.mapNotNull { id ->
                        outcomes[id]?.takeIf { it.status == "DONE" }?.reply?.takeIf { it.isNotBlank() }
                    }.joinToString("\n\n---\n\n")
                    if (finalText.isBlank()) {
                        // 末端步骤失败时，至少回传已成功的最后一步结果，便于继续排查
                        finalText = steps.mapNotNull { s ->
                            outcomes[s.id]?.takeIf { it.status == "DONE" }?.reply?.takeIf { it.isNotBlank() }
                        }.lastOrNull().orEmpty()
                    }
                    finalText = finalText.take(12000)

                    val out = JSONObject()
                        .put("workflow", wfName)
                        .put("status", wfStatus)
                        .put("success", wfStatus == "COMPLETED")
                        .put("elapsed_ms", elapsed)
                        .put("total", steps.size)
                        .put("completed", doneCount)
                        .put("failed", failedCount)
                        .put("max_parallel", maxParallel)
                        .put("timeout_sec", timeoutSec)
                        .put("final_output", finalText)
                        .put("steps", stepOutArr)

                    ToolResult.ok(out.toString(), mapOf(
                        "workflow_status" to wfStatus,
                        "workflow_completed" to doneCount.toString(),
                        "workflow_failed" to failedCount.toString()
                    ))
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    ToolResult.fail("E_WORKFLOW_RUN：${e.message ?: e.javaClass.simpleName}")
                }
            }
        })
    }
}